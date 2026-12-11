package replay.app.npm

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class NodeVersionSpec extends AnyWordSpec with Matchers {

  "The version that Node printed" should {
    "be read from a line like v22.23.5" in {
      NodeVersion.printed("v22.23.5\n") shouldBe Some(NodeVersion(22, 23, 5))
      NodeVersion.printed("  v22.22.0  \r\n") shouldBe Some(NodeVersion(22, 22, 0))
      NodeVersion.printed("24.0.1") shouldBe Some(NodeVersion(24, 0, 1))
    }

    "be read without what follows the numbers" in {
      NodeVersion.printed("v25.0.0-nightly20261203a1b2c3d4e5") shouldBe Some(NodeVersion(25, 0, 0))
      NodeVersion.printed("v24.0.0-rc.2") shouldBe Some(NodeVersion(24, 0, 0))
    }

    "be found after lines that a tool printed first" in {
      NodeVersion.printed("Reading the version from .tool-versions\nv22.23.5\n") shouldBe Some(NodeVersion(22, 23, 5))
    }

    "be missing when no line is a version" in {
      NodeVersion.printed("") shouldBe None
      NodeVersion.printed("node: something went wrong") shouldBe None
      NodeVersion.printed("v22") shouldBe None
      NodeVersion.printed("v22.23") shouldBe None
      NodeVersion.printed("v22.23.5.1") shouldBe None
      NodeVersion.printed("v22.23.99999999999999999999") shouldBe None
    }
  }

  "The oldest version of a range" should {
    "be read from a range like >=22.22.0" in {
      NodeVersion.oldestOf(">=22.22.0") shouldBe Some(NodeVersion(22, 22, 0))
      NodeVersion.oldestOf(" >= 22.22.0 ") shouldBe Some(NodeVersion(22, 22, 0))
      NodeVersion.oldestOf(">=v20.19.4") shouldBe Some(NodeVersion(20, 19, 4))
    }

    "take 0 for a number that is left out" in {
      NodeVersion.oldestOf(">=22") shouldBe Some(NodeVersion(22, 0, 0))
      NodeVersion.oldestOf(">=22.5") shouldBe Some(NodeVersion(22, 5, 0))
    }

    "be missing for a range of another form" in {
      NodeVersion.oldestOf("") shouldBe None
      NodeVersion.oldestOf("22.22.0") shouldBe None
      NodeVersion.oldestOf("^22.22.0") shouldBe None
      NodeVersion.oldestOf(">22.22.0") shouldBe None
      NodeVersion.oldestOf(">=22.22.0 <25") shouldBe None
      NodeVersion.oldestOf("^22.22.0 || >=24.0.0") shouldBe None
      NodeVersion.oldestOf(">=22.x") shouldBe None
      NodeVersion.oldestOf(">=99999999999999999999") shouldBe None
    }
  }

  "A version" should {
    "be older than a version with a larger number, and the first numbers count most" in {
      NodeVersion(22, 21, 9).isOlderThan(NodeVersion(22, 22, 0)) shouldBe true
      NodeVersion(22, 22, 0).isOlderThan(NodeVersion(22, 22, 1)) shouldBe true
      NodeVersion(21, 99, 99).isOlderThan(NodeVersion(22, 0, 0)) shouldBe true
      // By number, not letter by letter: 9 is older than 22.
      NodeVersion(9, 99, 99).isOlderThan(NodeVersion(22, 22, 0)) shouldBe true
    }

    "not be older than itself or than an older version" in {
      NodeVersion(22, 22, 0).isOlderThan(NodeVersion(22, 22, 0)) shouldBe false
      NodeVersion(22, 22, 1).isOlderThan(NodeVersion(22, 22, 0)) shouldBe false
      NodeVersion(22, 23, 0).isOlderThan(NodeVersion(22, 22, 9)) shouldBe false
      NodeVersion(23, 0, 0).isOlderThan(NodeVersion(22, 99, 99)) shouldBe false
      NodeVersion(100, 0, 0).isOlderThan(NodeVersion(22, 22, 0)) shouldBe false
    }

    "be written as three numbers with dots" in {
      NodeVersion(22, 22, 0).toString shouldBe "22.22.0"
    }
  }
}
