package replay.model

import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestLocale

class RowsSpec extends AnyWordSpec with Matchers {

  "RowKind" should {
    "parse the two kinds the warehouse writes" in {
      RowKind.parse("INPUT") shouldBe Right(RowKind.Input)
      RowKind.parse("OUTPUT") shouldBe Right(RowKind.Output)
    }

    "parse a kind in lower or mixed case" in {
      RowKind.parse("input") shouldBe Right(RowKind.Input)
      RowKind.parse("Output") shouldBe Right(RowKind.Output)
    }

    "refuse a kind it does not know" in {
      RowKind.parse("DELETED") shouldBe Left("unknown row kind 'DELETED'")
      RowKind.parse("") shouldBe Left("unknown row kind ''")
    }
  }

  "RowKind.parse" should {
    "read a kind the same way on a machine that is set to Turkish" in {
      // In Turkish the capital of "i" is not "I", so "input" would not become "INPUT".
      TestLocale.under(Locale.forLanguageTag("tr-TR"))(RowKind.parse("input")) shouldBe Right(RowKind.Input)
    }

    "name a kind it does not know as the warehouse spelled it" in {
      RowKind.parse("Draft") shouldBe Left("unknown row kind 'Draft'")
    }
  }

  "TaskRow" should {
    "print without its subject id" in {
      val row = TaskRow(
        runId = "r-1",
        workItemId = 1001L,
        agentName = "agent-a",
        stateId = 10,
        kind = RowKind.Input,
        payload = """{"units":5}""",
        subjectId = NoPrint(424242L),
        tenantId = 7,
        createdAt = Instant.parse("2026-11-28T07:00:05Z"),
        partition = HourId(date = LocalDate.of(2026, 11, 28), hour = 7)
      )

      row.toString shouldBe
        """TaskRow(r-1,1001,agent-a,10,Input,{"units":5},<no-print>,7,2026-11-28T07:00:05Z,2026112807)"""
    }
  }
}
