package replay.cli

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.time.Clock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.config.ReplayOptions
import replay.fixture.FixtureAdapter
import replay.model.ReplayError
import replay.progress.PanelFile
import replay.progress.PanelFrame
import replay.progress.ProgressLines
import replay.progress.ProgressPanel
import replay.store.DataLayout
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.duration.Duration

class ReplayWatchCommandSpec extends AnyWordSpec with Matchers {

  private val Now = 1796288389000L
  private val Running = Vector(
    "session 20261203-085112-0390 · 2026112712 to 2026112720 (8 hours)",
    "pulling     4 of 8 hours · 101,089 of 155,622 runs (64%) · 23.2 GB of rows"
  )
  private val Over = Running ++ Vector("", "ended       09:09:54 · the session ran for 18m 42s")
  private val frame = new PanelFrame()

  // A viewer on a data root of its own. The spec writes the screens that a session would write, and says when.
  private final class Fixture(options: Map[String, String]) {
    val dataRoot: Path = Files.createTempDirectory("replay-watch-command-spec")
    private val settings = TestSettings.load(Map("dataRoot" -> dataRoot.toString))
    private val lines = new ProgressLines()
    private val panelFile = new PanelFile(new DataLayout(replaySettings = settings, replayAdapter = new FixtureAdapter))
    val command = new ReplayWatchCommand(
      replayOptions = ReplayOptions(Map("agent" -> "fixture") ++ options),
      replaySettings = settings,
      clock = Clock.systemUTC(),
      panelFile = panelFile,
      panelFrame = frame,
      progressPanel = new ProgressPanel(replaySettings = settings, progressLines = lines),
      progressLines = lines
    )(ExecutionContext.global)

    // The screen of a session, written this many seconds before `Now`.
    def written(session: String, screen: Vector[String], secondsAgo: Long): Unit = {
      panelFile.write(session = session, screen = screen)
      Files.setLastModifiedTime(
        dataRoot.resolve("sessions").resolve(session).resolve("panel.txt"),
        FileTime.fromMillis(Now - secondsAgo * 1000)
      )
      ()
    }

    // The screen of a session that is written right now, by the clock of the machine.
    def writtenNow(session: String, screen: Vector[String]): Unit = panelFile.write(session = session, screen = screen)

    def look(before: Watching, named: Option[String]): Watching =
      command.look(before = before, named = named, atMs = Now)

    // The command from its start to its end, with everything it wrote to the terminal.
    def run(): (Either[ReplayError, Unit], String) = {
      val terminal = new ByteArrayOutputStream()
      val ended = Console.withOut(terminal)(Await.result(command.run().value, Duration.Inf))
      ended -> terminal.toString(StandardCharsets.UTF_8)
    }

    def waiting(text: String): Vector[String] = Vector(
      s"live panel  $text",
      s"            data root $dataRoot · Ctrl-C closes this view"
    )
  }

  "ReplayWatchCommand" should {
    "wait, and say so, while no session writes a panel" in {
      val fixture = new Fixture(Map.empty)

      fixture.look(before = Watching.nothing, named = None) shouldBe Watching(
        live = None,
        screen = fixture.waiting("no session writes a panel yet · waiting"),
        finished = false
      )
    }

    "show the screen of the session that wrote last, and say under it what Ctrl-C does" in {
      val fixture = new Fixture(Map.empty)
      fixture.written(session = "earlier", screen = Over, secondsAgo = 600)
      fixture.written(session = "running", screen = Running, secondsAgo = 1)

      fixture.look(before = Watching.nothing, named = None) shouldBe Watching(
        live = Some("running"),
        screen = Running ++ Vector("", "Ctrl-C closes this view, and the session goes on"),
        finished = false
      )
    }

    "say how old the screen is when its session writes no more" in {
      val fixture = new Fixture(Map.empty)
      fixture.written(session = "stopped", screen = Running, secondsAgo = 45)
      val before = Watching(live = Some("stopped"), screen = Running, finished = false)

      fixture.look(before = before, named = None) shouldBe Watching(
        live = Some("stopped"),
        screen = Running ++
          Vector("", "no new screen for 45 s · the session may have stopped · Ctrl-C closes this view"),
        finished = false
      )
    }

    "end with the last screen of the session that it has seen running" in {
      val fixture = new Fixture(Map.empty)
      fixture.written(session = "running", screen = Over, secondsAgo = 0)
      val before = Watching(live = Some("running"), screen = Running, finished = false)

      fixture.look(before = before, named = None) shouldBe
        Watching(live = Some("running"), screen = Over, finished = true)
    }

    "wait for the next session when the last one had ended before the viewer saw it run" in {
      val fixture = new Fixture(Map.empty)
      fixture.written(session = "earlier", screen = Over, secondsAgo = 600)

      fixture.look(before = Watching.nothing, named = None) shouldBe Watching(
        live = None,
        screen = fixture.waiting("session earlier has ended · waiting for the next session"),
        finished = false
      )
    }

    "go over to a session that starts while it shows a stopped one" in {
      val fixture = new Fixture(Map.empty)
      fixture.written(session = "stopped", screen = Running, secondsAgo = 300)
      fixture.written(session = "next", screen = Running, secondsAgo = 2)
      val before = Watching(live = Some("stopped"), screen = Running, finished = false)

      fixture.look(before = before, named = None).live shouldBe Some("next")
    }

    "show the session that is named, not the newest, and wait for it while it has no screen" in {
      val fixture = new Fixture(Map.empty)
      fixture.written(session = "named", screen = Running, secondsAgo = 3)
      fixture.written(session = "newest", screen = Running, secondsAgo = 1)

      fixture.look(before = Watching.nothing, named = Some("named")).live shouldBe Some("named")
      fixture.look(before = Watching.nothing, named = Some("later")) shouldBe Watching(
        live = None,
        screen = fixture.waiting("session later writes no panel yet · waiting"),
        finished = false
      )
    }

    "draw the last screen of a named session that has ended, and end at once" in {
      val fixture = new Fixture(Map("session" -> "earlier"))
      fixture.written(session = "earlier", screen = Over, secondsAgo = 600)

      fixture.run() shouldBe (Right(()) -> (frame.clear + frame.draw(Over)))
    }

    "draw the screen again while the session runs, and end when the session has ended" in {
      val fixture = new Fixture(Map.empty)
      fixture.writtenNow(session = "running", screen = Running)
      val session = new Thread(() => {
        Thread.sleep(1500)
        fixture.writtenNow(session = "running", screen = Over)
      })
      session.start()

      val (ended, drawn) = fixture.run()

      ended shouldBe Right(())
      drawn should startWith(
        frame.clear + frame.draw(Running ++ Vector("", "Ctrl-C closes this view, and the session goes on"))
      )
      drawn should endWith(frame.draw(Over))
    }

    "refuse to start when Gradle would not pass its screen on, and give the command that works" in {
      val fixture = new Fixture(
        Map("gradleProject" -> ":sample-agent", "gradleConsole" -> "Plain", "gradleLogLevel" -> "LIFECYCLE")
      )

      fixture.run() shouldBe (
        Left(
          ReplayError.Setup(
            "the live panel is drawn in place, and Gradle passes that on only in its quiet mode with the plain " +
              "console. Start it with: ./gradlew -q --console=plain :sample-agent:replayWatch -Preplay.agent=fixture"
          )
        ) -> ""
      )
    }

    "refuse a session id that is not a folder name" in {
      val fixture = new Fixture(Map("session" -> "../outside"))

      fixture.run() shouldBe (Left(ReplayError.Setup("'../outside' is not a session id")) -> "")
    }
  }
}
