package replay.cli

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.ReplayError

class ReplayCleanCommandSpec extends AnyWordSpec with Matchers {

  private val DayMillis = 24L * 60 * 60 * 1000
  private val Old = "20261101-000000-aaaa"
  private val First = "20261127-000000-bbbb"
  private val Second = "20261127-010000-cccc"
  private val OldPack = "pack 2026110110"
  private val NewPack = "pack 2026112722"
  private val Staging = "staging"

  private def sessionAndReport(id: String): Set[String] = Set(s"session $id", s"report $id")

  private val everything =
    sessionAndReport(Old) ++ sessionAndReport(First) ++ sessionAndReport(Second) ++ Set(OldPack, NewPack, Staging)

  // Made-up data: a session of eight days ago and two of yesterday, each with its report, a pack that nobody used
  // for eight days, a pack of yesterday, and a staging folder that is seconds old.
  private final class Fixture {
    private val dataRoot = Files.createTempDirectory("replay-clean-command-spec")
    private val reportRoot = Files.createTempDirectory("replay-clean-command-spec-reports")
    private val sessions = dataRoot.resolve("sessions")
    private val store = dataRoot.resolve("store").resolve("fixture")

    private val folders = Map(
      s"session $Old" -> folder(path = sessions.resolve(Old), file = "session.json", days = 8),
      s"report $Old" -> folder(path = reportRoot.resolve(Old), file = "report.json", days = 8),
      s"session $First" -> folder(path = sessions.resolve(First), file = "session.json", days = 1),
      s"report $First" -> folder(path = reportRoot.resolve(First), file = "report.json", days = 1),
      s"session $Second" -> folder(path = sessions.resolve(Second), file = "session.json", days = 1),
      s"report $Second" -> folder(path = reportRoot.resolve(Second), file = "report.json", days = 1),
      OldPack -> folder(path = store.resolve("20261101").resolve("10"), file = "manifest.json", days = 8),
      NewPack -> folder(path = store.resolve("20261127").resolve("22"), file = "manifest.json", days = 1),
      Staging -> folder(path = dataRoot.resolve("staging").resolve("sync-leftover"), file = "runs.idx", days = 0)
    )

    // The janitor reads the age of a session from its folder, and the age of a report and of a pack from this file.
    private def folder(path: Path, file: String, days: Int): Path = {
      Files.createDirectories(path)
      Files.writeString(path.resolve(file), "{}")
      val modified = FileTime.fromMillis(System.currentTimeMillis() - days * DayMillis)
      Seq(path.resolve(file), path).foreach(aged => Files.setLastModifiedTime(aged, modified))
      path
    }

    def clean(options: Seq[String]): Either[ReplayError, Unit] =
      Bootstrap.run(
        arguments = Seq("--agent=fixture", s"--dataRoot=$dataRoot", s"--reportRoot=$reportRoot") ++ options,
        command = classOf[ReplayCleanCommand]
      )

    def left: Set[String] = folders.collect { case (name, path) if Files.exists(path) => name }.toSet
  }

  "ReplayCleanCommand" should {
    "delete only what is old when no option asks for more" in {
      val fixture = new Fixture

      fixture.clean(Seq.empty) shouldBe Right(())

      fixture.left shouldBe sessionAndReport(First) ++ sessionAndReport(Second) ++ Set(NewPack, Staging)
    }

    "delete one session with its report" in {
      val fixture = new Fixture

      fixture.clean(Seq(s"--session=$First")) shouldBe Right(())

      fixture.left shouldBe everything -- sessionAndReport(First)
    }

    "delete nothing when the session is not there" in {
      val fixture = new Fixture

      fixture.clean(Seq("--session=20200101-000000-0000")) shouldBe Right(())

      fixture.left shouldBe everything
    }

    "delete every session with its report, and keep the store" in {
      val fixture = new Fixture

      fixture.clean(Seq("--sessions=true")) shouldBe Right(())

      fixture.left shouldBe Set(OldPack, NewPack, Staging)
    }

    "delete the store and what is half built, and keep the sessions" in {
      val fixture = new Fixture

      fixture.clean(Seq("--store=true")) shouldBe Right(())

      fixture.left shouldBe sessionAndReport(Old) ++ sessionAndReport(First) ++ sessionAndReport(Second)
    }

    "delete everything" in {
      val fixture = new Fixture

      fixture.clean(Seq("--all=true")) shouldBe Right(())

      fixture.left shouldBe Set.empty
    }

    "refuse a session id that is not a plain folder name, and delete nothing" in {
      val fixture = new Fixture

      // Both would point outside the folder of the sessions: at the data root itself, and at the store.
      fixture.clean(Seq("--session=..")) shouldBe Left(ReplayError.Setup("'..' is not a session id"))
      fixture.clean(Seq("--session=../store")) shouldBe Left(ReplayError.Setup("'../store' is not a session id"))
      fixture.clean(Seq(s"--session=$First/units")) shouldBe Left(
        ReplayError.Setup(s"'$First/units' is not a session id")
      )

      fixture.left shouldBe everything
    }
  }
}
