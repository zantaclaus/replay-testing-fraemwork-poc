package replay.session

import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.model.HourId
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.ReplayError
import replay.model.RunResult
import replay.model.Verdict

class SessionComparerSpec extends AnyWordSpec with Matchers {

  private val Base = "20261127-090000-aaaa"
  private val Head = "20261127-150000-bbbb"

  private val totalChanged = Reason(kind = ReasonKind.Difference, detail = "state /total changed")
  private val statusChanged = Reason(kind = ReasonKind.Difference, detail = "state /status changed")
  private val tooSlow = Reason(kind = ReasonKind.Timeout, detail = "the run took longer than 2000 ms")

  private def state(session: String, hours: Vector[String]): SessionState = SessionState(
    schemaVersion = SessionState.SchemaVersion,
    session = session,
    agent = "agent-a",
    hours = hours,
    fingerprint = "5f2a9c",
    options = Map.empty,
    startedAt = "2026-11-27T09:00:00"
  )

  private def matched(runId: String): RunResult =
    result(runId = runId, verdict = Verdict.Match, reason = Reason.none)

  private def result(runId: String, verdict: Verdict, reason: Reason): RunResult = RunResult(
    runId = runId,
    verdict = verdict,
    reason = reason,
    differences = Vector.empty,
    ruleHits = Vector.empty,
    proposedRuleHits = Vector.empty,
    outcome = None,
    micros = 500
  )

  // The session replayed this hour and left these results. An hour that is not given has no results.
  private def replayed(resultsReader: ResultsReader, session: String, key: String, results: Vector[RunResult]): Unit = {
    val hour = HourId.parse(key).toOption.get
    doReturn(true).when(resultsReader).exists(session = session, hour = hour)
    doReturn(Right(results)).when(resultsReader).read(session = session, hour = hour)
    ()
  }

  "SessionComparer" should {
    "count the runs that are the same, fixed, broken and moved, with an example of each change" in {
      val resultsReader = mock(classOf[ResultsReader])
      replayed(
        resultsReader = resultsReader,
        session = Base,
        key = "2026112710",
        results = Vector(
          matched("r-1"),
          result(runId = "r-2", verdict = Verdict.Mismatch, reason = totalChanged),
          matched("r-3"),
          result(runId = "r-4", verdict = Verdict.Mismatch, reason = totalChanged),
          result(runId = "r-5", verdict = Verdict.CouldntReplay, reason = tooSlow),
          matched("r-6")
        )
      )
      replayed(
        resultsReader = resultsReader,
        session = Head,
        key = "2026112710",
        results = Vector(
          matched("r-7"),
          result(runId = "r-5", verdict = Verdict.Mismatch, reason = totalChanged),
          result(runId = "r-4", verdict = Verdict.Mismatch, reason = statusChanged),
          result(runId = "r-3", verdict = Verdict.Mismatch, reason = statusChanged),
          matched("r-2"),
          matched("r-1")
        )
      )
      // Only the base session replayed hour 11, and only the head session hour 12.
      replayed(
        resultsReader = resultsReader,
        session = Base,
        key = "2026112711",
        results = Vector(matched("r-8"), matched("r-9"))
      )
      replayed(resultsReader = resultsReader, session = Head, key = "2026112712", results = Vector(matched("r-10")))

      new SessionComparer(resultsReader).compare(
        base = state(session = Base, hours = Vector("2026112710", "2026112711")),
        head = state(session = Head, hours = Vector("2026112712", "2026112710"))
      ) shouldBe Right(
        SessionComparison(
          base = Base,
          head = Head,
          inBoth = 5,
          same = 1,
          fixed = 1,
          broken = 1,
          moved = 2,
          onlyInBase = 3,
          onlyInHead = 2,
          examples = Vector(
            RunChange(
              kind = "fixed",
              hour = "2026112710",
              runId = "r-2",
              before = "Mismatch: state /total changed",
              after = "Match"
            ),
            RunChange(
              kind = "broken",
              hour = "2026112710",
              runId = "r-3",
              before = "Match",
              after = "Mismatch: state /status changed"
            ),
            RunChange(
              kind = "moved",
              hour = "2026112710",
              runId = "r-4",
              before = "Mismatch: state /total changed",
              after = "Mismatch: state /status changed"
            ),
            RunChange(
              kind = "moved",
              hour = "2026112710",
              runId = "r-5",
              before = "Couldn't replay: the run took longer than 2000 ms",
              after = "Mismatch: state /total changed"
            )
          )
        )
      )
    }

    "count every change, and keep the first 20 examples of each kind" in {
      val resultsReader = mock(classOf[ResultsReader])
      def runIds(prefix: String, count: Int): Vector[String] =
        (1 to count).toVector.map(number => f"$prefix-$number%02d")
      def mismatched(runId: String): RunResult =
        result(runId = runId, verdict = Verdict.Mismatch, reason = totalChanged)
      def fixed(key: String)(runId: String): RunChange = RunChange(
        kind = "fixed",
        hour = key,
        runId = runId,
        before = "Mismatch: state /total changed",
        after = "Match"
      )
      replayed(
        resultsReader = resultsReader,
        session = Base,
        key = "2026112710",
        results = runIds(prefix = "a", count = 15).map(mismatched)
      )
      replayed(
        resultsReader = resultsReader,
        session = Head,
        key = "2026112710",
        results = runIds(prefix = "a", count = 15).map(matched)
      )
      replayed(
        resultsReader = resultsReader,
        session = Base,
        key = "2026112711",
        results = runIds(prefix = "b", count = 10).map(mismatched) :+ matched("c-01")
      )
      replayed(
        resultsReader = resultsReader,
        session = Head,
        key = "2026112711",
        results = runIds(prefix = "b", count = 10).map(matched) :+ mismatched("c-01")
      )

      new SessionComparer(resultsReader).compare(
        base = state(session = Base, hours = Vector("2026112710", "2026112711")),
        head = state(session = Head, hours = Vector("2026112710", "2026112711"))
      ) shouldBe Right(
        SessionComparison(
          base = Base,
          head = Head,
          inBoth = 26,
          same = 0,
          fixed = 25,
          broken = 1,
          moved = 0,
          onlyInBase = 0,
          onlyInHead = 0,
          examples = runIds(prefix = "a", count = 15).map(fixed("2026112710")) ++
            runIds(prefix = "b", count = 5).map(fixed("2026112711")) :+
            RunChange(
              kind = "broken",
              hour = "2026112711",
              runId = "c-01",
              before = "Match",
              after = "Mismatch: state /total changed"
            )
        )
      )
    }

    "find nothing in two sessions without results" in {
      new SessionComparer(mock(classOf[ResultsReader])).compare(
        base = state(session = Base, hours = Vector("2026112710")),
        head = state(session = Head, hours = Vector.empty)
      ) shouldBe Right(
        SessionComparison(
          base = Base,
          head = Head,
          inBoth = 0,
          same = 0,
          fixed = 0,
          broken = 0,
          moved = 0,
          onlyInBase = 0,
          onlyInHead = 0,
          examples = Vector.empty
        )
      )
    }

    "fail when a session names an hour that is not an hour" in {
      new SessionComparer(mock(classOf[ResultsReader])).compare(
        base = state(session = Base, hours = Vector("yesterday")),
        head = state(session = Head, hours = Vector("2026112710"))
      ) shouldBe Left(ReplayError.Fatal("'yesterday' is not an hour (expected yyyyMMddHH)"))
    }

    "fail when the results of an hour cannot be read" in {
      val resultsReader = mock(classOf[ResultsReader])
      val unreadable = ReplayError.Io(s"cannot read the results of hour 2026112710 in session $Head: not gzip")
      val hour = HourId.parse("2026112710").toOption.get
      replayed(resultsReader = resultsReader, session = Base, key = "2026112710", results = Vector(matched("r-1")))
      doReturn(true).when(resultsReader).exists(session = Head, hour = hour)
      doReturn(Left(unreadable)).when(resultsReader).read(session = Head, hour = hour)

      new SessionComparer(resultsReader).compare(
        base = state(session = Base, hours = Vector("2026112710")),
        head = state(session = Head, hours = Vector("2026112710"))
      ) shouldBe Left(unreadable)
    }
  }
}
