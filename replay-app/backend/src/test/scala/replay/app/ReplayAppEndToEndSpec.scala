package replay.app

import io.circe.DecodingFailure
import io.circe.Json
import io.circe.parser.parse
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.time.ZoneId
import org.scalatest.concurrent.Eventually
import org.scalatest.matchers.should.Matchers
import org.scalatest.time.Millis
import org.scalatest.time.Seconds
import org.scalatest.time.Span
import org.scalatest.wordspec.AnyWordSpec
import replay.app.config.AppConfig

// The whole App with nothing replaced: a real replay of a demo image, started and followed over HTTP.
// The framework runs in child JVMs, and the recorded runs are made up by its stand-in warehouse.
// Gradle builds the two folders that this needs, and names them in system properties (see build.gradle.kts).
class ReplayAppEndToEndSpec extends AnyWordSpec with Matchers with Eventually {

  implicit override val patienceConfig: PatienceConfig =
    PatienceConfig(timeout = Span(180, Seconds), interval = Span(500, Millis))

  private val client = HttpClient.newHttpClient()

  private def folderOf(property: String): Path = {
    val folder = Option(System.getProperty(property)).map(Paths.get(_))
    assume(
      folder.exists(Files.isDirectory(_)),
      s"-D$property must name a folder. Run this spec with ./gradlew :replay-app-backend:test"
    )
    folder.getOrElse(fail(s"-D$property is not set"))
  }

  private def get(port: Int, path: String): HttpResponse[String] =
    client.send(
      HttpRequest.newBuilder(URI.create(s"http://127.0.0.1:$port$path")).GET().build(),
      HttpResponse.BodyHandlers.ofString()
    )

  private def json(response: HttpResponse[String]): Json =
    parse(response.body()).fold(problem => fail(s"not JSON: ${response.body()} ($problem)"), identity)

  "The Replay App" should {
    "replay a task handler of a demo image from Start to the report" in TestData.withFolder { home =>
      val config = AppConfig(
        host = "127.0.0.1",
        port = 0,
        home = home,
        imagesRoot = folderOf("replayApp.imagesRoot"),
        runtimeLib = folderOf("replayApp.runtimeLib"),
        staticDir = None,
        userName = TestData.User,
        databaseUrl = s"jdbc:h2:file:${home.resolve("db").resolve("replay-app")}",
        productionZone = ZoneId.of("UTC"),
        heapMb = 512,
        // A small made-up warehouse: two hours of about 60 runs each.
        replayOptions = Map("source" -> "synthetic", "mock.runsPerHour" -> "60", "mock.payloadKb" -> "2")
      )
      val app = ReplayApp.start(config = config, environment = Map.empty).fold(problem => fail(problem), identity)
      try {
        // The three demo images, the newest first. The two builds of the task service have a digest each.
        val images = json(get(app.port, "/api/images")).asArray.getOrElse(Vector.empty)
        images.map(_.hcursor.get[String]("reference")) shouldBe Vector(
          Right("demo/task-service:demo-2"),
          Right("demo/notify-service:demo-1"),
          Right("demo/task-service:demo-1")
        )
        images.map(_.hcursor.get[String]("pushedAt")) shouldBe Vector(
          Right("2026-12-09T14:05:00Z"),
          Right("2026-12-05T11:20:00Z"),
          Right("2026-12-02T08:40:00Z")
        )
        images.map(_.hcursor.get[String]("digest")).distinct.size shouldBe 3

        // The App finds the task handler by itself: it is the adapter in the jar of the image.
        // The image of the notify service holds no adapter, so it has no task handler.
        def handlers(image: String): Either[DecodingFailure, Vector[String]] =
          json(get(app.port, s"/api/handlers?image=$image")).hcursor.get[Vector[String]]("handlers")
        handlers("demo/task-service:demo-1") shouldBe Right(Vector("fixture"))
        handlers("demo/task-service:demo-2") shouldBe Right(Vector("fixture"))
        handlers("demo/notify-service:demo-1") shouldBe Right(Vector.empty)

        val started = client.send(
          HttpRequest.newBuilder(URI.create(s"http://127.0.0.1:${app.port}/api/replays"))
            .header("Content-Type", "application/json")
            .POST(
              HttpRequest.BodyPublishers.ofString(
                """{"image": "demo/task-service:demo-1", "handler": "fixture",
                  |"from": "2026-12-01T00:00", "to": "2026-12-01T02:00"}""".stripMargin
              )
            ).build(),
          HttpResponse.BodyHandlers.ofString()
        )
        started.statusCode() shouldBe 201
        val id = json(started).hcursor.get[String]("id").getOrElse(fail("the answer has no id"))

        // The page of a replay asks the same endpoint, until the state is done or failed.
        val statesSeen = scala.collection.mutable.LinkedHashSet.empty[String]
        val done = eventually {
          val status = json(get(app.port, s"/api/replays/$id"))
          val state = status.hcursor.downField("replay").get[String]("state").getOrElse("")
          statesSeen += state
          withClue(status.hcursor.downField("replay").get[Option[String]]("failure")) {
            state shouldBe "done"
          }
          status
        }
        statesSeen.toVector.filterNot(Set("queued", "pulling", "replaying", "done")) shouldBe Vector.empty

        // Every recorded run has exactly one verdict, and the stand-in warehouse plants some that are not a Match.
        val totals = done.hcursor.downField("replay").downField("totals")
        val runs = totals.get[Long]("runs").getOrElse(0L)
        val verdicts =
          Vector("match", "expected", "mismatch", "couldnt").map(name => totals.get[Long](name).getOrElse(-1L))
        runs should be > 50L
        verdicts.sum shouldBe runs
        verdicts.head should be > 0L

        // The report is the one that the framework wrote, read by the App. Its groups cover exactly the runs
        // that are not a Match, and each group names runs and tells what differs or why a run was left out.
        val reportAnswer = get(app.port, s"/api/replays/$id/report")
        withClue(reportAnswer.body().take(300)) {
          reportAnswer.statusCode() shouldBe 200
        }
        val report = json(reportAnswer).hcursor
        report.downField("totals").get[Long]("runs") shouldBe Right(runs)
        val groups = report.get[Vector[Json]]("groups").getOrElse(Vector.empty)
        groups.map(_.hcursor.get[Long]("runs").getOrElse(0L)).sum shouldBe runs - verdicts.head
        groups.foreach(group => group.hcursor.get[Vector[String]]("runIds").getOrElse(Vector.empty) should not be empty)
        // One row for each hour of the time range, and together they hold every run.
        val hours = report.get[Vector[Json]]("hours").getOrElse(Vector.empty)
        hours.map(_.hcursor.get[String]("hour").getOrElse("")) shouldBe Vector("2026120100", "2026120101")
        hours.map(_.hcursor.downField("counts").get[Long]("runs").getOrElse(0L)).sum shouldBe runs
        // Both hours were pulled for this replay, so the time of their pulls is the pull time of the report.
        report.downField("timings").get[Long]("syncMs") shouldBe
          Right(hours.map(_.hcursor.get[Long]("syncMs").getOrElse(-1L)).sum)
        report.downField("coverage").get[Boolean]("measured") shouldBe Right(true)
        report.downField("coverage").get[Vector[Json]]("files").map(_.size) shouldBe Right(1)
        report.get[Vector[Json]]("resources").map(_.nonEmpty) shouldBe Right(true)
        report.downField("settings").get[String]("runTimeLimitMs").map(_.nonEmpty) shouldBe Right(true)

        // The same report is there as the page of the framework.
        val page = report.get[String]("page").getOrElse(fail("the report has no page"))
        val reportPage = get(app.port, page)
        reportPage.statusCode() shouldBe 200
        reportPage.headers().firstValue("Content-Type").orElse("") should startWith("text/html")
        reportPage.body() should include("Replay report")

        // The list shows the replay with its result and with the user who started it.
        val listed = json(get(app.port, "/api/replays")).hcursor.downArray
        listed.get[String]("id") shouldBe Right(id)
        listed.downField("totals").get[Long]("runs") shouldBe Right(runs)
        listed.get[Option[String]]("startedBy") shouldBe Right(Some(TestData.User))
        // A replay that is done has no hours so far any more.
        listed.get[Option[Json]]("hoursSoFar") shouldBe Right(None)

        // What the App wrote is all under its home folder: the pulled runs, the log of each step, and the report.
        Files.isDirectory(home.resolve("data").resolve("store").resolve("fixture")) shouldBe true
        Files.isRegularFile(home.resolve("replays").resolve(id).resolve("pull.log")) shouldBe true
        Files.isRegularFile(home.resolve("replays").resolve(id).resolve("replay.log")) shouldBe true
      } finally app.stop()
    }

    "refuse a home folder inside a git work tree" in TestData.withFolder { home =>
      Files.createDirectories(home.resolve(".git"))
      val config = TestData.config(home.resolve("inside").resolve("app-home"))

      val refused = ReplayApp.start(config = config, environment = Map.empty)

      refused.left.map(_.take(200)).swap.getOrElse("") should include("is inside the git work tree")
    }

    "refuse to start without the jars of the framework" in TestData.withFolder { home =>
      val config = TestData.config(home).copy(runtimeLib = home.resolve("missing"))

      ReplayApp.start(config = config, environment = Map.empty).swap.getOrElse("") should include(
        "holds no jars of the framework"
      )
    }
  }
}
