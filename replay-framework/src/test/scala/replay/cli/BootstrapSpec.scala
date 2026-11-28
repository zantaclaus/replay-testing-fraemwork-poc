package replay.cli

import com.google.inject.Binder
import java.nio.file.Files
import java.util.Locale
import org.mockito.ArgumentMatchers.any
import org.mockito.MockedConstruction
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mockConstruction
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLocale
import replay.model.ReplayError
import scala.util.Using

// Bootstrap.exit ends the JVM, so MainsSpec covers it from a JVM of its own.
class BootstrapSpec extends AnyWordSpec with Matchers {

  private val roots = Seq(
    s"--dataRoot=${Files.createTempDirectory("replay-bootstrap-spec")}",
    s"--reportRoot=${Files.createTempDirectory("replay-bootstrap-spec-reports")}"
  )

  // replayClean is the command with the fewest needs: on an empty data root it finds nothing to delete.
  private def clean(options: Seq[String]): Either[ReplayError, Unit] =
    Bootstrap.run(arguments = options ++ roots, command = classOf[ReplayCleanCommand])

  "Bootstrap" should {
    "run the command with the adapter and the settings that the options name" in {
      clean(Seq("--agent=fixture")) shouldBe Right(())
    }

    "make the log lines of the tool read the same on every machine" in {
      TestLocale.under(Locale.GERMANY) {
        clean(Seq("--agent=fixture")) shouldBe Right(())
        Locale.getDefault
      } shouldBe Locale.ROOT
    }

    "hand back the error of the command" in {
      Bootstrap.run(arguments = "--agent=fixture" +: roots, command = classOf[ReplayProbeCommand]) shouldBe Left(
        ReplayError.Setup("missing option -Preplay.hour=...")
      )
    }

    "refuse an argument that is not --name=value" in {
      clean(Seq("agent=fixture")) shouldBe Left(
        ReplayError.Setup("cannot read argument 'agent=fixture' (expected --name=value)")
      )
    }

    "refuse an option it does not know" in {
      clean(Seq("--agent=fixture", "--bogus=1")) shouldBe Left(ReplayError.Setup("unknown option -Preplay.bogus"))
    }

    "refuse an option that looks like a secret" in {
      clean(Seq("--agent=fixture", "--password=x")) shouldBe Left(
        ReplayError.Setup("option 'password' looks like a secret. The warehouse login comes from the environment only")
      )
    }

    "refuse to start without an agent" in {
      clean(Seq.empty) shouldBe Left(ReplayError.Setup("missing option -Preplay.agent=..."))
    }

    "refuse an agent that has no adapter" in {
      clean(Seq("--agent=nobody")) shouldBe Left(
        ReplayError.Setup("no adapter named 'nobody'. Registered adapters: fixture")
      )
    }

    "refuse a setting that is out of range" in {
      clean(Seq("--agent=fixture", "--batchSize=0")) shouldBe Left(
        ReplayError.Setup("replay.sync.batchSize must be at least 1")
      )
    }

    "refuse a source that is neither the stand-in nor the real warehouse" in {
      clean(Seq("--agent=fixture", "--source=parquet")) shouldBe Left(
        ReplayError.Setup("unknown source 'parquet'. Use 'synthetic' or 'jdbc'")
      )
    }

    "report wiring that Guice cannot build as a fatal error" in {
      Using.resource(
        mockConstruction(
          classOf[ReplayModule],
          (module: ReplayModule, _: MockedConstruction.Context) => {
            doThrow(new IllegalStateException("made-up wiring problem")).when(module).configure(any(classOf[Binder]))
            ()
          }
        )
      ) { _ =>
        clean(Seq("--agent=fixture")) match {
          case Left(error: ReplayError.Fatal) =>
            error.message should startWith("the framework cannot start: com.google.inject.CreationException")
            error.message should include("made-up wiring problem")
          case other => fail(s"expected a fatal error, got $other")
        }
      }
    }

    "report an exception of the command as a fatal error" in {
      Using.resource(
        mockConstruction(
          classOf[ReplayCleanCommand],
          (command: ReplayCleanCommand, _: MockedConstruction.Context) => {
            doThrow(new IllegalStateException("made-up failure")).when(command).run()
            ()
          }
        )
      ) { _ =>
        clean(Seq("--agent=fixture")) shouldBe Left(
          ReplayError.Fatal("java.lang.IllegalStateException: made-up failure")
        )
      }
    }
  }
}
