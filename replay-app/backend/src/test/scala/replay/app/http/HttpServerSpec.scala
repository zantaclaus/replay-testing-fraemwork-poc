package replay.app.http

import io.circe.Json
import io.circe.parser.parse
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.util.concurrent.Executors
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.config.AppConfig
import replay.app.db.ReplayRepository
import replay.app.image.FolderImageCatalog
import replay.app.image.HandlerLister
import replay.app.model.VerdictCounts
import replay.app.run.FakeChildJvm
import replay.app.run.FrameworkFiles
import replay.app.service.ReplayService
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.duration.DurationInt

// The API over real HTTP, on a free port. Nothing is replayed: a started replay stays in the queue.
class HttpServerSpec extends AnyWordSpec with Matchers {

  private val client = HttpClient.newHttpClient()

  private final class Server(val port: Int, val pages: Path, val config: AppConfig, val repository: ReplayRepository) {
    private def uri(path: String): URI = URI.create(s"http://127.0.0.1:$port$path")

    def get(path: String): HttpResponse[String] =
      client.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString())

    def post(path: String, body: String): HttpResponse[String] =
      client.send(
        HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
          .POST(HttpRequest.BodyPublishers.ofString(body)).build(),
        HttpResponse.BodyHandlers.ofString()
      )
  }

  private def json(response: HttpResponse[String]): Json =
    parse(response.body()).fold(problem => fail(s"not JSON: ${response.body()} ($problem)"), identity)

  private def message(response: HttpResponse[String]): Option[String] =
    json(response).hcursor.get[String]("message").toOption

  private def contentType(response: HttpResponse[String]): String =
    response.headers().firstValue("Content-Type").orElse("")

  private def withServer[A](work: Server => A): A =
    TestData.withFolder { home =>
      val database = TestData.database()
      val pool = Executors.newFixedThreadPool(2)
      try {
        val pages = home.resolve("pages")
        TestData.write(pages.resolve("index.html"), "<!doctype html><title>Replay App</title>")
        TestData.write(pages.resolve("assets").resolve("app.js"), "console.log('pages')")
        val config = TestData.config(home).copy(staticDir = Some(pages))
        TestData.imageFolder(
          root = config.imagesRoot,
          folder = "demo-1",
          repository = "demo/task-service",
          tag = "demo-1",
          jarContent = "a"
        )
        val catalog = new FolderImageCatalog(config.imagesRoot)
        val repository = new ReplayRepository(database)
        val service = new ReplayService(
          config = config,
          repository = repository,
          imageCatalog = catalog,
          handlerLister = new HandlerLister(
            imageCatalog = catalog,
            childJvm = new FakeChildJvm(),
            runtimeLib = config.runtimeLib,
            workDirectory = home
          ),
          enqueue = _ => (),
          frameworkFiles = new FrameworkFiles(config.dataRoot),
          clock = Clock.systemUTC()
        )
        val binding =
          new HttpServer(config = config, service = service, blocking = ExecutionContext.fromExecutor(pool)).start()
        try work(new Server(port = binding.port, pages = pages, config = config, repository = repository))
        finally {
          Await.result(binding.stop(), 10.seconds)
          ()
        }
      } finally {
        pool.shutdownNow()
        database.stop()
      }
    }

  private val Valid =
    """{"image": "demo/task-service:demo-1", "handler": "fixture", "from": "2026-12-01T00:00", "to": "2026-12-01T03:00"}"""

  "The API" should {
    "tell the pages the zone, the longest time range and the user" in withServer { server =>
      val response = server.get("/api/settings")

      response.statusCode() shouldBe 200
      json(response) shouldBe
        parse("""{"zone": "UTC", "maxHours": 336, "user": {"name": "Alex Tan"}}""").getOrElse(Json.Null)
    }

    "list the images and the task handlers of an image" in withServer { server =>
      val images = json(server.get("/api/images"))
      images.asArray.map(_.size) shouldBe Some(1)
      images.hcursor.downArray.get[String]("reference") shouldBe Right("demo/task-service:demo-1")

      val handlers = server.get("/api/handlers?image=demo/task-service:demo-1")
      handlers.statusCode() shouldBe 200
      json(handlers).hcursor.get[Vector[String]]("handlers") shouldBe Right(Vector("fixture"))
    }

    "start a replay, and then show it in the list and under its id" in withServer { server =>
      val started = server.post("/api/replays", Valid)

      started.statusCode() shouldBe 201
      val id = json(started).hcursor.get[String]("id").getOrElse(fail("the answer has no id"))
      json(started).hcursor.get[String]("state") shouldBe Right("queued")
      json(started).hcursor.get[Int]("hours") shouldBe Right(3)
      json(started).hcursor.get[String]("from") shouldBe Right("2026-12-01T00:00")
      json(started).hcursor.get[String]("startedBy") shouldBe Right("Alex Tan")

      val listed = json(server.get("/api/replays")).hcursor.downArray
      listed.get[String]("id") shouldBe Right(id)
      listed.get[String]("startedBy") shouldBe Right("Alex Tan")
      // A replay that waits has no hours so far.
      listed.get[Option[Json]]("hoursSoFar") shouldBe Right(None)
      val status = json(server.get(s"/api/replays/$id")).hcursor
      status.downField("replay").get[String]("id") shouldBe Right(id)
      // The replay is the next one, and the one worker of the App is free. Nothing runs in this spec.
      status.downField("queue").get[Int]("position") shouldBe Right(1)
      status.downField("queue").get[Int]("workers") shouldBe Right(1)
      status.downField("queue").get[Int]("busy") shouldBe Right(0)
      status.get[Option[Json]]("progress") shouldBe Right(None)
      status.get[Option[Boolean]]("failedPartWay") shouldBe Right(None)
    }

    "give the report of a replay once it is done" in withServer { server =>
      val id =
        json(server.post("/api/replays", Valid)).hcursor.get[String]("id").getOrElse(fail("the answer has no id"))

      val early = server.get(s"/api/replays/$id/report")
      early.statusCode() shouldBe 404
      message(early) shouldBe Some(s"The replay $id has no report yet.")

      // What a replay leaves when it ends well: its state in the database, and the report of the framework.
      server.repository.markDone(
        id = id,
        totals = VerdictCounts(runs = 40, matched = 38, expected = 0, mismatch = 2, couldnt = 0),
        at = Instant.parse("2026-12-10T16:50:00Z")
      )
      TestData.write(
        server.config.reportRoot(id).resolve("20261210-164814-2a25/report.json"),
        TestData.reportJson(runs = 40, mismatch = 2)
      )

      val response = server.get(s"/api/replays/$id/report")
      response.statusCode() shouldBe 200
      val report = json(response).hcursor
      // What the pages have no use for stays on the server: the session, the name of the adapter, a command line.
      report.keys.map(_.toSet) shouldBe Some(
        Set("totals", "groups", "rules", "hours", "coverage", "resources", "timings", "settings", "page")
      )
      report.downField("totals").get[Long]("runs") shouldBe Right(40L)
      report.downField("totals").get[Long]("match") shouldBe Right(38L)
      val group = report.downField("groups").downArray
      group.keys.map(_.toSet) shouldBe Some(
        Set("verdict", "reasonKind", "reason", "runs", "firstHour", "lastHour", "differences", "runIds")
      )
      group.get[String]("verdict") shouldBe Right("mismatch")
      group.get[Vector[String]]("runIds") shouldBe Right(Vector("r-2026120100-000005", "r-2026120100-000012"))
      group.downField("differences").downArray.get[String]("recorded") shouldBe Right("number")
      group.downField("differences").downArray.get[Option[String]]("ruleId") shouldBe Right(None)
      report.downField("rules").downArray.get[String]("id") shouldBe Right("ignore-priced-at")
      report.downField("hours").downArray.get[String]("hour") shouldBe Right("2026120100")
      report.downField("hours").downArray.downField("counts").get[Long]("mismatch") shouldBe Right(2L)
      report.downField("coverage").get[Int]("gapCount") shouldBe Right(3)
      report.downField("coverage").downField("files").downArray.get[Vector[Int]]("neverRun") shouldBe
        Right(Vector(84))
      report.downField("resources").downArray.get[Double]("peak") shouldBe Right(545.0)
      report.downField("resources").downArray.get[Double]("gapSeconds") shouldBe Right(15.0)
      report.downField("timings").get[Long]("replayMs") shouldBe Right(12186L)
      report.downField("settings").get[String]("runTimeLimitMs") shouldBe Right("2000")
      report.get[String]("page") shouldBe Right(s"/api/replays/$id/report.html")

      // The state of a replay carries no report: the page of a done replay asks for the report once.
      json(server.get(s"/api/replays/$id")).hcursor.keys.map(_.toSet) shouldBe
        Some(Set("replay", "queue", "progress", "failedPartWay"))
    }

    "answer every refusal as JSON with a message" in withServer { server =>
      val wrongHandler = server.post("/api/replays", Valid.replace("fixture", "nope"))
      wrongHandler.statusCode() shouldBe 400
      message(wrongHandler) shouldBe Some("The image demo/task-service:demo-1 has no task handler 'nope'.")

      val notJson = server.post("/api/replays", "not json")
      notJson.statusCode() shouldBe 400
      message(notJson).getOrElse("") should startWith("Invalid value for: body")

      val noReplay = server.get("/api/replays/000000000000")
      noReplay.statusCode() shouldBe 404
      message(noReplay) shouldBe Some("There is no replay '000000000000'.")

      val noReport = server.get("/api/replays/000000000000/report")
      noReport.statusCode() shouldBe 404
      message(noReport) shouldBe Some("There is no replay '000000000000'.")

      val noReportPage = server.get("/api/replays/000000000000/report.html")
      noReportPage.statusCode() shouldBe 404
      contentType(noReportPage) should startWith("application/json")

      val noImage = server.get("/api/handlers?image=x:y")
      noImage.statusCode() shouldBe 404
      message(noImage) shouldBe Some("There is no image 'x:y'.")

      val noParameter = server.get("/api/handlers")
      noParameter.statusCode() shouldBe 400
      message(noParameter).getOrElse("") should include("image")
    }

    "answer 404 as JSON for a path under /api that is no endpoint, and not with a page" in withServer { server =>
      val response = server.get("/api/nothing/here")

      response.statusCode() shouldBe 404
      message(response) shouldBe Some("There is nothing at /api/nothing/here.")
    }

    "describe itself" in withServer { server =>
      val response = server.get("/docs/docs.yaml")

      response.statusCode() shouldBe 200
      response.body() should include("openapi")
      response.body() should include("/api/replays/{id}")
    }
  }

  "The pages" should {
    "be served from the folder of the built pages" in withServer { server =>
      val index = server.get("/")
      index.statusCode() shouldBe 200
      contentType(index) should startWith("text/html")
      index.body() should include("<title>Replay App</title>")

      val script = server.get("/assets/app.js")
      script.statusCode() shouldBe 200
      script.body() shouldBe "console.log('pages')"
    }

    "get index.html for an address that the pages read themselves" in withServer { server =>
      Vector("/new", "/replays/3f2fb19c5314").foreach { path =>
        val response = server.get(path)
        response.statusCode() shouldBe 200
        response.body() should include("<title>Replay App</title>")
      }
    }

    "not reach a file outside their folder" in withServer { server =>
      TestData.write(server.pages.getParent.resolve("secret.txt"), "outside")

      val response = server.get("/..%2Fsecret.txt")

      response.body() should not include "outside"
    }
  }
}
