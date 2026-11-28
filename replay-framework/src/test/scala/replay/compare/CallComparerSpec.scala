package replay.compare

import io.circe.Json
import io.circe.literal.JsonStringContext
import java.time.Instant
import java.time.LocalDate
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.model.CallName
import replay.model.CallOrderMark
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.HourId
import replay.model.RecordedCall
import replay.model.RecordedRun
import replay.recording.CallLedger
import replay.recording.ChangedCall

class CallComparerSpec extends AnyWordSpec with Matchers {

  private val reserve = CallName(dependency = "quota", method = "reserve")
  private val release = CallName(dependency = "quota", method = "release")
  private val refund = CallName(dependency = "quota", method = "refund")
  private val notification = CallName(dependency = "notifier", method = "notify")
  private val reserveFirst = CallOrderMark(first = reserve, second = notification)

  private def recorded(name: CallName, request: Json): RecordedCall =
    RecordedCall(
      dependency = name.dependency,
      method = name.method,
      createdAt = Instant.EPOCH,
      request = request,
      response = None,
      error = None
    )

  private def run(calls: Vector[CallName]): RecordedRun =
    RecordedRun(
      runId = "r-1",
      hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10),
      tenantId = 7,
      subjectId = None,
      items = Vector.empty,
      calls = calls.map(name => recorded(name = name, request = json"""{}"""))
    )

  private def made(calls: Vector[CallName]): CallLedger = CallLedger.empty.copy(sequence = calls)

  private def comparer(marks: Vector[CallOrderMark]): CallComparer = {
    val adapter = mock(classOf[ReplayAdapter])
    doReturn(marks).when(adapter).callOrderMarks
    new CallComparer(replayAdapter = adapter, replaySettings = TestSettings.load(), jsonDiffer = new JsonDiffer)
  }

  private def wholeCall(name: CallName, kind: DifferenceKind): RawDifference =
    RawDifference(
      scope = DifferenceScope.Call,
      call = Some(name),
      segments = Vector.empty,
      kind = kind,
      recorded = None,
      replayed = None
    )

  "CallComparer" should {
    "find no difference when the new path made the recorded calls" in {
      comparer(Vector(reserveFirst)).compare(
        run = run(Vector(reserve, notification)),
        ledger = made(Vector(reserve, notification))
      ) shouldBe Vector.empty
    }

    "report every request value that changed, under the recorded call" in {
      val reserved =
        recorded(name = reserve, request = json"""{"units": 5, "account": {"id": "a-1", "tier": "gold"}}""")
      val ledger = made(Vector(reserve)).copy(changed =
        Vector(ChangedCall(
          recorded = reserved,
          request = json"""{"units": 6, "account": {"id": "a-1", "tier": "silver"}}"""
        ))
      )

      comparer(Vector.empty).compare(run = run(Vector(reserve)), ledger = ledger) shouldBe Vector(
        RawDifference(
          scope = DifferenceScope.Call,
          call = Some(reserve),
          segments = Vector("request", "units"),
          kind = DifferenceKind.Changed,
          recorded = Some(Json.fromInt(5)),
          replayed = Some(Json.fromInt(6))
        ),
        RawDifference(
          scope = DifferenceScope.Call,
          call = Some(reserve),
          segments = Vector("request", "account", "tier"),
          kind = DifferenceKind.Changed,
          recorded = Some(Json.fromString("gold")),
          replayed = Some(Json.fromString("silver"))
        )
      )
    }

    "report a recorded call the new path did not make, and a call it made without a recording" in {
      val ledger = made(Vector(reserve, refund)).copy(
        missing = Vector(recorded(name = release, request = json"""{"units": 5}""")),
        unrecorded = Vector(refund)
      )

      comparer(Vector.empty).compare(run = run(Vector(reserve, release)), ledger = ledger) shouldBe Vector(
        wholeCall(name = release, kind = DifferenceKind.MissingCall),
        wholeCall(name = refund, kind = DifferenceKind.UnrecordedCall)
      )
    }

    "report a marked pair of calls that the new path made in the other order" in {
      comparer(Vector(reserveFirst)).compare(
        run = run(Vector(reserve, notification)),
        ledger = made(Vector(notification, reserve))
      ) shouldBe Vector(
        wholeCall(
          name = CallName(dependency = "quota.reserve", method = "before notifier.notify"),
          kind = DifferenceKind.OrderChanged
        )
      )
    }

    "say nothing about the order of a pair that is not marked" in {
      comparer(Vector.empty).compare(
        run = run(Vector(reserve, notification)),
        ledger = made(Vector(notification, reserve))
      ) shouldBe Vector.empty
    }

    "leave out a value that was masked at the source, because it matches anything" in {
      val reserved = recorded(
        name = reserve,
        request = json"""{"units": 5, "account": "***", "owner": {"name": "***", "tier": "gold"}}"""
      )
      val ledger = made(Vector(reserve)).copy(changed =
        Vector(ChangedCall(
          recorded = reserved,
          request = json"""{"units": 6, "account": "a-1", "owner": {"name": {"first": "made-up"}, "tier": "gold"}}"""
        ))
      )

      comparer(Vector.empty).compare(run = run(Vector(reserve)), ledger = ledger) shouldBe Vector(
        RawDifference(
          scope = DifferenceScope.Call,
          call = Some(reserve),
          segments = Vector("request", "units"),
          kind = DifferenceKind.Changed,
          recorded = Some(Json.fromInt(5)),
          replayed = Some(Json.fromInt(6))
        )
      )
    }

    "say nothing about the order when one call of the pair was not made on one side" in {
      val marked = comparer(Vector(reserveFirst))

      marked.compare(run = run(Vector(reserve, notification)), ledger = made(Vector(notification))) shouldBe
        Vector.empty
      marked.compare(run = run(Vector(notification)), ledger = made(Vector(notification, reserve))) shouldBe
        Vector.empty
    }

    "list changed values first, then missing calls, unrecorded calls and order" in {
      val reserved = recorded(name = reserve, request = json"""{"units": 5}""")
      val ledger = CallLedger(
        changed = Vector(ChangedCall(recorded = reserved, request = json"""{"units": 6}""")),
        missing = Vector(recorded(name = release, request = json"""{}""")),
        unrecorded = Vector(refund),
        sequence = Vector(notification, reserve, refund)
      )

      comparer(Vector(reserveFirst)).compare(
        run = run(Vector(reserve, notification, release)),
        ledger = ledger
      ) shouldBe Vector(
        RawDifference(
          scope = DifferenceScope.Call,
          call = Some(reserve),
          segments = Vector("request", "units"),
          kind = DifferenceKind.Changed,
          recorded = Some(Json.fromInt(5)),
          replayed = Some(Json.fromInt(6))
        ),
        wholeCall(name = release, kind = DifferenceKind.MissingCall),
        wholeCall(name = refund, kind = DifferenceKind.UnrecordedCall),
        wholeCall(
          name = CallName(dependency = "quota.reserve", method = "before notifier.notify"),
          kind = DifferenceKind.OrderChanged
        )
      )
    }
  }
}
