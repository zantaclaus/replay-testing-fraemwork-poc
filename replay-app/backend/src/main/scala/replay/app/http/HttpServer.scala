package replay.app.http

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import replay.app.config.AppConfig
import replay.app.service.ReplayService
import replay.app.service.ServiceFailure
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.duration.DurationInt
import sttp.model.StatusCode
import sttp.tapir.files.FilesOptions
import sttp.tapir.files.staticFilesGetServerEndpoint
import sttp.tapir.emptyInput
import sttp.tapir.json.circe.jsonBody
import sttp.tapir.server.ServerEndpoint
import sttp.tapir.server.model.ValuedEndpointOutput
import sttp.tapir.server.netty.NettyFutureServer
import sttp.tapir.server.netty.NettyFutureServerBinding
import sttp.tapir.server.netty.NettyFutureServerOptions
import sttp.tapir.swagger.bundle.SwaggerInterpreter

// Serves the API under /api, the description of the API under /docs, and the built pages everywhere else.
// The work behind an endpoint blocks (database, files, a child JVM), so it runs on `blocking`, never on a thread
// of the server.
final class HttpServer(config: AppConfig, service: ReplayService, blocking: ExecutionContext) {

  import Endpoints.Failure
  import Views._

  private implicit val composing: ExecutionContext = ExecutionContext.global

  private val StartLimit = 30.seconds

  def start(): NettyFutureServerBinding =
    Await.result(
      NettyFutureServer(options).host(config.host).port(config.port).addEndpoints(endpoints).start(),
      StartLimit
    )

  private val api: List[ServerEndpoint[Any, Future]] = List(
    Endpoints.settings.serverLogic(_ => work(Right(settings(config)))),
    Endpoints.images.serverLogic(_ => work(Right(service.images().map(image)))),
    Endpoints.handlers.serverLogic { reference =>
      work(service.handlers(reference).map { case (found, names) => handlers(image = found, names = names) })
    },
    Endpoints.startReplay.serverLogic { request =>
      work(
        service
          .start(image = request.image, handler = request.handler, from = request.from, to = request.to)
          .map(started => replay(replay = started, hoursSoFar = None, zone = config.productionZone))
      )
    },
    Endpoints.replays.serverLogic { _ =>
      work(
        Right(
          service.list().map { row =>
            replay(replay = row.replay, hoursSoFar = row.hoursSoFar, zone = config.productionZone)
          }
        )
      )
    },
    Endpoints.replay.serverLogic { id =>
      work(service.status(id).map(found => status(status = found, zone = config.productionZone)))
    },
    Endpoints.report.serverLogic { id =>
      work(service.report(id).map(found => report(report = found, id = id)))
    },
    Endpoints.reportPage.serverLogic { id =>
      work(service.reportPage(id).map(page => Files.readString(page, StandardCharsets.UTF_8)))
    }
  )

  private val unknown: ServerEndpoint[Any, Future] =
    Endpoints.unknown.serverLogic { segments =>
      Future.successful(
        Left(StatusCode.NotFound -> ErrorView(s"There is nothing at /api/${segments.mkString("/")}.")): Either[
          Failure,
          Unit
        ]
      )
    }

  private val docs: List[ServerEndpoint[Any, Future]] =
    SwaggerInterpreter().fromEndpoints[Future](Endpoints.documented, "Replay App demo", "0.1.0")

  // The built pages. A path that is no file gets index.html: the pages read the path themselves.
  private val pages: List[ServerEndpoint[Any, Future]] =
    config.staticDir.filter(Files.isDirectory(_)).toList.map { folder =>
      staticFilesGetServerEndpoint[Future](emptyInput)(
        folder.toString,
        FilesOptions.default[Future].defaultFile(List("index.html"))
      )
    }

  private def endpoints: List[ServerEndpoint[Any, Future]] = api ++ List(unknown) ++ docs ++ pages

  // A request that no endpoint can read (a body that is not JSON, a missing parameter) is answered in the same
  // JSON shape as every other error.
  private def options: NettyFutureServerOptions =
    NettyFutureServerOptions.customiseInterceptors
      .defaultHandlers(message => ValuedEndpointOutput(jsonBody[ErrorView], ErrorView(message)))
      .options

  private def work[A](result: => Either[ServiceFailure, A]): Future[Either[Failure, A]] =
    Future(result.left.map(failure))(blocking).recover { case error =>
      Left(StatusCode.InternalServerError -> ErrorView(s"The App failed: $error"))
    }

  private def failure(failure: ServiceFailure): Failure = failure match {
    case ServiceFailure.NotFound(message) => StatusCode.NotFound -> ErrorView(message)
    case ServiceFailure.Invalid(message) => StatusCode.BadRequest -> ErrorView(message)
    case ServiceFailure.Broken(message) => StatusCode.InternalServerError -> ErrorView(message)
  }
}
