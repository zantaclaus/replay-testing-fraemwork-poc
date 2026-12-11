package replay.app.http

import sttp.model.StatusCode
import sttp.tapir._
import sttp.tapir.generic.auto._
import sttp.tapir.json.circe._

// The API of the App, as descriptions. HttpServer adds the logic, and the API page (/docs) is made from them.
object Endpoints {

  import Views._

  type Failure = (StatusCode, ErrorView)

  private val api: PublicEndpoint[Unit, Failure, Unit, Any] =
    endpoint.in("api").errorOut(statusCode.and(jsonBody[ErrorView]))

  val settings: PublicEndpoint[Unit, Failure, SettingsView, Any] =
    api.get
      .in("settings")
      .out(jsonBody[SettingsView])
      .summary("What the pages must know: the zone of a time range, how many hours a range can have, and the user")

  val images: PublicEndpoint[Unit, Failure, Vector[ImageView], Any] =
    api.get
      .in("images")
      .out(jsonBody[Vector[ImageView]])
      .summary("The images that a replay can use, the newest first")

  val handlers: PublicEndpoint[String, Failure, HandlersView, Any] =
    api.get
      .in("handlers")
      .in(query[String]("image").description("An image as repository:tag").example("demo/task-service:demo-1"))
      .out(jsonBody[HandlersView])
      .summary("The task handlers of an image: the adapters that the App finds in it")

  val startReplay: PublicEndpoint[StartReplayRequest, Failure, ReplayView, Any] =
    api.post
      .in("replays")
      .in(
        jsonBody[StartReplayRequest].example(
          StartReplayRequest(
            image = "demo/task-service:demo-1",
            handler = "fixture",
            from = "2026-12-01T00:00",
            to = "2026-12-02T00:00"
          )
        )
      )
      .out(statusCode(StatusCode.Created))
      .out(jsonBody[ReplayView])
      .summary("Start a replay of one task handler. It waits in the queue until its turn")

  val replays: PublicEndpoint[Unit, Failure, Vector[ReplayView], Any] =
    api.get
      .in("replays")
      .out(jsonBody[Vector[ReplayView]])
      .summary("The replays, the newest first. A replay that runs has its hours so far")

  val replay: PublicEndpoint[String, Failure, ReplayStatusView, Any] =
    api.get
      .in("replays" / path[String]("id"))
      .out(jsonBody[ReplayStatusView])
      .summary("The state of one replay: its place in the queue or its progress. A replay that is done has a report")

  val report: PublicEndpoint[String, Failure, ReportView, Any] =
    api.get
      .in("replays" / path[String]("id") / "report")
      .out(jsonBody[ReportView])
      .summary(
        "The report of a replay that is done: the verdicts, the groups of runs that are not a Match, the rules, " +
          "the hours, the coverage and the resources"
      )

  val reportPage: PublicEndpoint[String, Failure, String, Any] =
    api.get
      .in("replays" / path[String]("id") / "report.html")
      .out(htmlBodyUtf8)
      .summary("The report of a replay that is done, as the page that the framework wrote")

  // Every other path under /api. Without it, the pages would answer there.
  val unknown: PublicEndpoint[List[String], Failure, Unit, Any] =
    api.in(paths)

  val documented: List[AnyEndpoint] =
    List(settings, images, handlers, startReplay, replays, replay, report, reportPage)
}
