package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import java.time.Clock
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.model.ReplayError
import replay.progress.PanelFile
import replay.progress.PanelFrame
import replay.progress.PanelRead
import replay.progress.ProgressLines
import replay.progress.ProgressPanel
import scala.annotation.tailrec
import scala.concurrent.ExecutionContext
import scala.concurrent.Future

// What the viewer shows after one look at the panel files. `live` is the session it has seen running.
final case class Watching(
    live: Option[String],
    screen: Vector[String],
    finished: Boolean
)

object Watching {
  val nothing: Watching = Watching(live = None, screen = Vector.empty, finished = false)
}

// R16, the viewer of the live panel: it shows the screen that a session writes, in a second terminal, and draws it
// again in place. It only reads, so the session does not know that it is there. It writes to the terminal without the
// logging helper: a frame must arrive as it is, with no time in front and no line end.
// See docs/7-live-progress.md, section 7.12.
class ReplayWatchCommand @Inject() (
    replayOptions: ReplayOptions,
    replaySettings: ReplaySettings,
    clock: Clock,
    panelFile: PanelFile,
    panelFrame: PanelFrame,
    progressPanel: ProgressPanel,
    progressLines: ProgressLines
)(implicit executionContext: ExecutionContext)
    extends Command {

  private val SessionId = "[A-Za-z0-9-]+".r
  private val LookEveryMs = 1000L
  // A session writes its screen every few seconds. An older screen belongs to a session that stopped or sleeps.
  private val OldAfterMs = 10000L
  private val Label = "live panel"
  private val Close = "Ctrl-C closes this view"

  override def run(): EitherT[Future, ReplayError, Unit] =
    EitherT.fromEither[Future] {
      for {
        _ <- Either.cond(
          replayOptions.drawsInPlace,
          (),
          ReplayError.Setup(
            "the live panel is drawn in place, and Gradle passes that on only in its quiet mode with the plain " +
              s"console. Start it with: ${replayOptions.watchCommand}"
          )
        )
        named <- session()
      } yield {
        show(panelFrame.clear)
        watch(before = Watching.nothing, named = named)
      }
    }

  // A session id is only ever a folder name. Anything else could point outside the data root.
  private def session(): Either[ReplayError, Option[String]] = replayOptions.get("session") match {
    case Some(session) if SessionId.matches(session) => Right(Some(session))
    case Some(session) => Left(ReplayError.Setup(s"'$session' is not a session id"))
    case None => Right(None)
  }

  @tailrec
  private def watch(before: Watching, named: Option[String]): Unit = {
    val now = look(before = before, named = named, atMs = clock.millis())
    show(panelFrame.draw(now.screen))
    if (now.finished) ()
    else {
      Thread.sleep(LookEveryMs)
      watch(before = now, named = named)
    }
  }

  // One look: the screen of the named session, or of the session that wrote its screen last.
  // The viewer ends with a session it has seen running, and with a named one. Without a name, a session that had
  // ended before is an old one: the viewer was started to see the next.
  private[cli] def look(before: Watching, named: Option[String], atMs: Long): Watching =
    named.orElse(panelFile.newest()).flatMap(panelFile.read) match {
      case Some(read) if progressPanel.ended(read.screen) && (named ++ before.live).exists(_ == read.session) =>
        Watching(live = before.live, screen = read.screen, finished = true)
      case Some(read) if progressPanel.ended(read.screen) =>
        waiting(before = before, text = s"session ${read.session} has ended · waiting for the next session")
      case Some(read) =>
        Watching(
          live = Some(read.session),
          screen = read.screen ++ Vector("", foot(read = read, atMs = atMs)),
          finished = false
        )
      case None =>
        val whose = named.fold("no session writes a panel yet")(session => s"session $session writes no panel yet")
        waiting(before = before, text = s"$whose · waiting")
    }

  private def waiting(before: Watching, text: String): Watching =
    Watching(
      live = before.live,
      screen = Vector(
        progressLines.labelled(label = Label, parts = Vector(text)),
        progressLines.labelled(label = "", parts = Vector(s"data root ${replaySettings.dataRoot}", Close))
      ),
      finished = false
    )

  private def foot(read: PanelRead, atMs: Long): String = {
    val age = atMs - read.writtenAtMs
    if (age < OldAfterMs) s"$Close, and the session goes on"
    else s"no new screen for ${progressLines.duration(age)} · the session may have stopped · $Close"
  }

  private def show(frame: String): Unit = {
    Console.out.print(frame)
    Console.out.flush()
  }
}
