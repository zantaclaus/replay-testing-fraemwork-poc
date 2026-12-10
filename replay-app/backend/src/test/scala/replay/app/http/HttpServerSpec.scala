package replay.app.http

import io.circe.Json
import io.circe.parser.parse
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Clock
import java.util.concurrent.Executors
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.db.ReplayRepository
import replay.app.image.FolderImageCatalog
import replay.app.image.HandlerLister
import replay.app.run.FakeChildJvm
import replay.app.run.FrameworkFiles
import replay.app.service.ReplayService
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.duration.DurationInt

// The API over real HTTP, on a free port. Nothing is replayed: a started replay stays in the queue.
class HttpServerSpec extends AnyWordSpec with Matchers {

  private val client = HttpClient.newHttpClient()

  private final class Server(val port: Int, val pages: Path) {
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
        val service = new ReplayService(
          config = config,
          repository = new ReplayRepository(database),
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
        try work(new Server(port = binding.port, pages = pages))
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

      val noReport = server.get("/api/replays/000000000000/report.html")
      noReport.statusCode() shouldBe 404
      contentType(noReport) should startWith("application/json")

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
