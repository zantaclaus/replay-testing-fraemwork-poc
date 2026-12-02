package replay.progress

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class StageSpec extends AnyWordSpec with Matchers {

  "Stage" should {
    "name the step of its worker and its words on the console, the pull first" in {
      Stage.all.map(stage => (stage, stage.step, stage.label, stage.noun)) shouldBe Vector(
        (Stage.Pull, "sync", "pulling", "pull"),
        (Stage.Replay, "replay", "replaying", "replay")
      )
    }
  }
}
