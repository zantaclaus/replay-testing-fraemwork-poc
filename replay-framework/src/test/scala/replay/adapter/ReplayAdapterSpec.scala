package replay.adapter

import com.typesafe.config.ConfigFactory
import java.time.LocalDate
import org.mockito.Mockito.CALLS_REAL_METHODS
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.fixture.FakePriceClient
import replay.fixture.PriceClient
import replay.model.HourId
import replay.model.RecordedRun

class ReplayAdapterSpec extends AnyWordSpec with Matchers {

  // An adapter that provides nothing: only the parts an agent may leave out are real, and only they are asked for.
  private val adapter = mock(classOf[ReplayAdapter], CALLS_REAL_METHODS)

  private val run = RecordedRun(
    runId = "r-1",
    hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 7),
    tenantId = 7,
    subjectId = None,
    items = Vector.empty,
    calls = Vector.empty
  )

  "ReplayAdapter" should {
    "have no comparison rules, no call order marks and no report allowlist unless the agent gives them" in {
      adapter.comparisonRules shouldBe Seq.empty
      adapter.callOrderMarks shouldBe Seq.empty
      adapter.reportAllowlist shouldBe Seq.empty
    }

    "fix no settings unless the agent does" in {
      adapter.fixedSettings shouldBe ConfigFactory.empty()
    }

    "keep every run in scope unless the agent says otherwise" in {
      adapter.outOfScope(run) shouldBe None
    }
  }

  "BoundaryFake" should {
    "pair a boundary with the fake that stands in for it" in {
      BoundaryFake.of(boundary = classOf[PriceClient], fake = classOf[FakePriceClient]) shouldBe
        BoundaryFake(boundary = classOf[PriceClient], fake = classOf[FakePriceClient])
    }

    "not compile for a fake that does not implement the boundary" in {
      "BoundaryFake.of(boundary = classOf[PriceClient], fake = classOf[String])" shouldNot typeCheck
    }
  }
}
