package replay.model

import io.circe.literal.JsonStringContext
import java.time.Instant
import java.time.LocalDate
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class RecordedRunSpec extends AnyWordSpec with Matchers {

  "CallName" should {
    "label a call as dependency.method" in {
      CallName(dependency = "quota", method = "reserve").label shouldBe "quota.reserve"
    }
  }

  "RecordedCall" should {
    "be named by its dependency and its method" in {
      val call = RecordedCall(
        dependency = "quota",
        method = "reserve",
        createdAt = Instant.parse("2026-11-28T07:00:05Z"),
        request = json"""{"units": 5}""",
        response = Some(json"""{"granted": 5}"""),
        error = None
      )

      call.name shouldBe CallName(dependency = "quota", method = "reserve")
    }
  }

  "RecordedRun" should {
    "print without its subject id" in {
      val run = RecordedRun(
        runId = "r-1",
        hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 7),
        tenantId = 7,
        subjectId = Some(NoPrint(424242L)),
        items = Vector.empty,
        calls = Vector.empty
      )

      run.toString shouldBe "RecordedRun(r-1,2026112807,7,Some(<no-print>),Vector(),Vector())"
    }
  }
}
