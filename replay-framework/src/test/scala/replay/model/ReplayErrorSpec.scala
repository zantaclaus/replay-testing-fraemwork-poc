package replay.model

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class ReplayErrorSpec extends AnyWordSpec with Matchers {

  "ReplayError" should {
    "exit with the documented code of its kind" in {
      val failures = Vector[ReplayError](
        ReplayError.Setup("unknown option -Preplay.bogus"),
        ReplayError.Precheck("hour 2026112807 has no data"),
        ReplayError.Io("the disk is full"),
        ReplayError.ResumeRefused("the code fingerprint changed"),
        ReplayError.Fatal("the framework cannot start")
      )

      failures.map(_.exitCode.code) shouldBe Vector(10, 11, 12, 13, 20)
    }

    "exit with 0 for a stop that is not a failure" in {
      val stopped: ReplayError = ReplayError.Stopped("the probe has seen enough")

      stopped.exitCode shouldBe ExitCode.Ok
    }
  }

  "ExitCode" should {
    "keep the numbers of the public interface" in {
      val codes = Vector[ExitCode](
        ExitCode.Ok,
        ExitCode.Setup,
        ExitCode.Precheck,
        ExitCode.Io,
        ExitCode.ResumeRefused,
        ExitCode.Fatal,
        ExitCode.Interrupted
      )

      codes.map(_.code) shouldBe Vector(0, 10, 11, 12, 13, 20, 130)
    }
  }
}
