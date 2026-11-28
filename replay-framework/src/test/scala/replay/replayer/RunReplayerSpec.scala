package replay.replayer

import com.google.inject.Injector
import com.google.inject.Provider
import io.circe.Json
import io.circe.literal.JsonStringContext
import io.circe.syntax.EncoderOps
import java.time.Instant
import java.time.LocalDate
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.invocation.InvocationOnMock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.compare.CallComparer
import replay.compare.DifferenceRenderer
import replay.compare.JsonDiffer
import replay.compare.RuleEngine
import replay.compare.VerdictDecider
import replay.config.ReplaySettings
import replay.fixture.FixtureAdapter
import replay.fixture.OrderLine
import replay.fixture.OrderState
import replay.fixture.Quote
import replay.model.ComparisonRule
import replay.model.Difference
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.HourId
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.RecordedCall
import replay.model.RecordedRun
import replay.model.ReplayError
import replay.model.RuleKind
import replay.model.RuleStatus
import replay.model.RunResult
import replay.model.Verdict
import replay.model.WorkItemRecord
import replay.recording.CallMatcher
import replay.recording.CurrentRecording
import replay.wiring.EngineWiring
import replay.wiring.TaskRun
import scala.concurrent.Await
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.concurrent.Promise
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters._

class RunReplayerSpec extends AnyWordSpec with Matchers {

  private val at = Instant.parse("2026-11-28T10:15:00Z")

  private val pen = OrderLine(workItemId = 1001L, sku = "pen", units = 3, total = None, status = OrderLine.New)
  private val ink = OrderLine(workItemId = 1002L, sku = "ink", units = 2, total = None, status = OrderLine.New)

  private def priced(line: OrderLine, total: Int): OrderLine =
    line.copy(total = Some(total), status = OrderLine.Priced)

  private def item(input: OrderLine, output: OrderLine): WorkItemRecord =
    WorkItemRecord(
      workItemId = input.workItemId,
      stateId = FixtureAdapter.SelectingState,
      createdAt = at,
      input = Some(input.asJson),
      output = Some(output.asJson)
    )

  private def quote(sku: String, unitPrice: Int): RecordedCall =
    RecordedCall(
      dependency = FixtureAdapter.PriceDependency,
      method = FixtureAdapter.QuoteMethod,
      createdAt = at,
      request = Json.obj("sku" -> sku.asJson),
      response = Some(Quote(unitPrice).asJson),
      error = None
    )

  private def run(items: Vector[WorkItemRecord], calls: Vector[RecordedCall]): RecordedRun =
    RecordedRun(
      runId = "r-1",
      hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10),
      tenantId = 7,
      subjectId = None,
      items = items,
      calls = calls
    )

  // Three pens at 200 each: the legacy agent recorded a total of 600, and so does the new path.
  private val penItem = item(input = pen, output = priced(line = pen, total = 600))
  private val penQuote = quote(sku = "pen", unitPrice = 200)
  private val plain = run(items = Vector(penItem), calls = Vector(penQuote))

  // The legacy agent recorded 540 for the pens, and one unit more than it was given.
  private val discounted = run(
    items = Vector(item(input = pen, output = priced(line = pen, total = 540).copy(units = 4))),
    calls = Vector(penQuote)
  )
  private val changedUnits = Difference(
    scope = DifferenceScope.State,
    path = "/units",
    kind = DifferenceKind.Changed,
    recorded = Some("number"),
    replayed = Some("number"),
    ruleId = None
  )
  private val changedTotal = Difference(
    scope = DifferenceScope.State,
    path = "/total",
    kind = DifferenceKind.Changed,
    recorded = Some("540"),
    replayed = Some("600"),
    ruleId = None
  )

  private val matched = RunResult(
    runId = "r-1",
    verdict = Verdict.Match,
    reason = Reason.none,
    differences = Vector.empty,
    ruleHits = Vector.empty,
    proposedRuleHits = Vector.empty,
    outcome = Some("Proceed"),
    micros = 0L
  )

  private def mismatch(kind: ReasonKind, detail: String): RunResult =
    matched.copy(verdict = Verdict.Mismatch, reason = Reason(kind = kind, detail = detail))

  private def couldnt(kind: ReasonKind, detail: String): RunResult =
    matched.copy(verdict = Verdict.CouldntReplay, reason = Reason(kind = kind, detail = detail), outcome = None)

  private def totalRule(status: RuleStatus): ComparisonRule =
    ComparisonRule(
      id = "bulk-discount",
      pattern = "state:/total",
      kind = RuleKind.ExpectedDifference,
      reason = "the new path gives no discount",
      status = status
    )

  // The fixture agent in its production wiring. Only the adapter and the engine wiring can be told to act differently.
  private final class Fixture(settings: ReplaySettings) {
    val adapter: FixtureAdapter = spy(new FixtureAdapter)
    val engineWiring: EngineWiring = spy(new EngineWiring)
    val currentRecordingProvider: Provider[CurrentRecording] = mock(classOf[Provider[CurrentRecording]])
    doReturn(new CurrentRecording(new CallMatcher(settings)), new CurrentRecording(new CallMatcher(settings)))
      .when(currentRecordingProvider)
      .get()

    // The rules and the allowlist are read when the replayer is built, so the adapter must be told before.
    lazy val replayer: RunReplayer = {
      val jsonDiffer = new JsonDiffer
      new RunReplayer(
        replayAdapter = adapter,
        replaySettings = settings,
        productionWiring = new ProductionWiring(
          replayAdapter = adapter,
          replaySettings = settings,
          engineWiring = engineWiring,
          currentRecordingProvider = currentRecordingProvider
        ),
        engineWiring = engineWiring,
        jsonDiffer = jsonDiffer,
        callComparer = new CallComparer(replayAdapter = adapter, replaySettings = settings, jsonDiffer = jsonDiffer),
        ruleEngine = new RuleEngine(replayAdapter = adapter, replaySettings = settings),
        verdictDecider = new VerdictDecider,
        differenceRenderer = new DifferenceRenderer(adapter)
      )(ExecutionContext.global)
    }

    lazy val prepared: Either[ReplayError, Unit] = replayer.prepare()

    // The time a replay took is the only field that differs from one replay to the next.
    def replay(recorded: RecordedRun): RunResult = {
      prepared shouldBe Right(())
      replayer.replay(recorded).copy(micros = 0L)
    }
  }

  // Long enough that only the specs about the time limit can reach it.
  private val settings = TestSettings.load().copy(runTimeLimitMs = 60000L)

  private def fixture(): Fixture = new Fixture(settings)

  private def neverBack: Future[TaskRun[OrderState]] = Promise[TaskRun[OrderState]]().future

  "RunReplayer" should {
    "say Match when the new path gives the recorded state and makes the recorded calls" in {
      val replaying = fixture()
      replaying.prepared shouldBe Right(())
      val result = replaying.replayer.replay(plain)

      result.micros should be > 0L
      result.copy(micros = 0L) shouldBe matched
    }

    "give the new path the error that the legacy agent got from a dependency" in {
      val refused = run(
        items = Vector(item(input = pen, output = pen.copy(status = OrderLine.Rejected))),
        calls = Vector(penQuote.copy(response = None, error = Some("unknown sku")))
      )

      fixture().replay(refused) shouldBe matched
    }

    "say Mismatch when the new state differs, and show a value only where the allowlist names its path" in {
      fixture().replay(discounted) shouldBe mismatch(
        kind = ReasonKind.Difference,
        detail = "state /total changed + state /units changed"
      ).copy(differences = Vector(changedUnits, changedTotal))
    }

    "keep no more differences of one run than the settings allow" in {
      new Fixture(settings.copy(maxDifferencesPerRun = 1)).replay(discounted) shouldBe mismatch(
        kind = ReasonKind.Difference,
        detail = "state /total changed + state /units changed"
      ).copy(differences = Vector(changedUnits))
    }

    "say Expected difference when approved rules cover every difference, and count a rule once per run" in {
      val twoLines = run(
        items = Vector(
          item(input = pen, output = priced(line = pen, total = 540)),
          item(input = ink, output = priced(line = ink, total = 90))
        ),
        calls = Vector(penQuote, quote(sku = "ink", unitPrice = 50))
      )
      val replaying = fixture()
      doReturn(Seq(totalRule(RuleStatus.Approved))).when(replaying.adapter).comparisonRules

      replaying.replay(twoLines) shouldBe matched.copy(
        verdict = Verdict.ExpectedDifference,
        reason = Reason(kind = ReasonKind.ApprovedRules, detail = "bulk-discount"),
        differences = Vector(
          changedTotal.copy(ruleId = Some("bulk-discount")),
          changedTotal.copy(recorded = Some("90"), replayed = Some("100"), ruleId = Some("bulk-discount"))
        ),
        ruleHits = Vector("bulk-discount")
      )
    }

    "keep the verdict and only note the rule when a proposed rule covers a difference" in {
      val replaying = fixture()
      doReturn(Seq(totalRule(RuleStatus.Proposed))).when(replaying.adapter).comparisonRules

      replaying.replay(discounted) shouldBe mismatch(
        kind = ReasonKind.Difference,
        detail = "state /total changed + state /units changed"
      ).copy(differences = Vector(changedUnits, changedTotal), proposedRuleHits = Vector("bulk-discount"))
    }

    "say Mismatch when the new path makes a recorded call with another request value" in {
      val renamed = plain.copy(calls = Vector(quote(sku = "pen-old", unitPrice = 200)))

      fixture().replay(renamed) shouldBe mismatch(
        kind = ReasonKind.Difference,
        detail = "call price.quote:request/sku changed"
      ).copy(differences =
        Vector(
          Difference(
            scope = DifferenceScope.Call,
            path = "price.quote:request/sku",
            kind = DifferenceKind.Changed,
            recorded = Some("string(7)"),
            replayed = Some("string(3)"),
            ruleId = None
          )
        )
      )
    }

    "say Mismatch when the new path does not make a recorded call" in {
      val oneMore = plain.copy(calls = Vector(penQuote, quote(sku = "ink", unitPrice = 50)))

      fixture().replay(oneMore) shouldBe mismatch(
        kind = ReasonKind.Difference,
        detail = "call price.quote missing"
      ).copy(differences =
        Vector(
          Difference(
            scope = DifferenceScope.Call,
            path = "price.quote",
            kind = DifferenceKind.MissingCall,
            recorded = None,
            replayed = None,
            ruleId = None
          )
        )
      )
    }

    "say Mismatch when the new path gives no state for a recorded work item" in {
      val otherItem = plain.copy(items = Vector(penItem.copy(workItemId = 2002L)))

      fixture().replay(otherItem) shouldBe mismatch(
        kind = ReasonKind.Difference,
        detail = "state / missing"
      ).copy(differences =
        Vector(
          Difference(
            scope = DifferenceScope.State,
            path = "/",
            kind = DifferenceKind.MissingInReplay,
            recorded = Some("object(5 keys)"),
            replayed = None,
            ruleId = None
          )
        )
      )
    }

    "say Mismatch and name the call when the new path makes a call that has no recording" in {
      fixture().replay(plain.copy(calls = Vector.empty)) shouldBe
        mismatch(kind = ReasonKind.UnrecordedCall, detail = "call price.quote unrecorded").copy(outcome = None)
    }

    "say Mismatch with the error type and the last downstream call when the new path fails" in {
      val unreadable = plain.copy(calls = Vector(penQuote.copy(response = Some(json"""{"unitPrice": "cheap"}"""))))

      fixture().replay(unreadable) shouldBe mismatch(
        kind = ReasonKind.NewPathError,
        detail = "UnreadableAnswerException after price.quote"
      ).copy(outcome = None)
    }

    "say that the new path failed before any downstream call" in {
      val replaying = fixture()
      doReturn(Future.failed(new IllegalStateException("the price table is gone")))
        .when(replaying.engineWiring)
        .runTask[OrderState](injector = any(), path = any(), state = any())(any())

      replaying.replay(plain) shouldBe mismatch(
        kind = ReasonKind.NewPathError,
        detail = "IllegalStateException after no downstream call"
      ).copy(outcome = None)
    }

    "say Couldn't replay when the new path does not come back in time, and name its last downstream call" in {
      val replaying = new Fixture(settings.copy(runTimeLimitMs = 50L))
      // The real task runs to its end first, so its call is on the recording before the time limit starts.
      doAnswer { (invocation: InvocationOnMock) =>
        Await.ready(
          awaitable = invocation.callRealMethod().asInstanceOf[Future[TaskRun[OrderState]]],
          atMost = 10.seconds
        )
        neverBack
      }.when(replaying.engineWiring).runTask[OrderState](injector = any(), path = any(), state = any())(any())

      replaying.replay(plain) shouldBe couldnt(kind = ReasonKind.Timeout, detail = "after price.quote")
    }

    "replay the next run on a fresh object graph after a timeout" in {
      val limits = spy(settings)
      // Only the run that never comes back gets a short time limit, so the run after it cannot reach the limit too.
      doReturn(50L, 60000L).when(limits).runTimeLimitMs
      val replaying = new Fixture(limits)
      doReturn(neverBack)
        .doCallRealMethod()
        .when(replaying.engineWiring)
        .runTask[OrderState](injector = any(), path = any(), state = any())(any())

      replaying.replay(plain) shouldBe couldnt(kind = ReasonKind.Timeout, detail = "after no downstream call")
      replaying.replay(plain) shouldBe matched

      val injectors = ArgumentCaptor.forClass(classOf[Injector])
      verify(replaying.engineWiring, times(2))
        .runTask[OrderState](injector = injectors.capture(), path = any(), state = any())(any())
      val Seq(stuck, fresh) = injectors.getAllValues.asScala.toSeq
      stuck.getInstance(classOf[CurrentRecording]) should not be
        theSameInstanceAs(fresh.getInstance(classOf[CurrentRecording]))
    }

    "keep the reason when the object graph cannot be built again after a timeout" in {
      val limits = spy(settings)
      doReturn(50L, 60000L).when(limits).runTimeLimitMs
      val replaying = new Fixture(limits)
      doReturn(neverBack)
        .doCallRealMethod()
        .when(replaying.engineWiring)
        .runTask[OrderState](injector = any(), path = any(), state = any())(any())
      replaying.prepared shouldBe Right(())
      // From here on the production module of the agent cannot be built.
      doThrow(new IllegalStateException("the price table is gone")).when(replaying.adapter).productionModule

      replaying.replay(plain) shouldBe couldnt(kind = ReasonKind.Timeout, detail = "after no downstream call")
      replaying.replay(plain) shouldBe couldnt(
        kind = ReasonKind.UnitFailed,
        detail = "the production wiring of 'fixture' cannot be built: the price table is gone"
      )
    }

    "end a run that is interrupted, close its recording and leave the thread interrupted" in {
      val replaying = fixture()
      doReturn(neverBack)
        .doCallRealMethod()
        .when(replaying.engineWiring)
        .runTask[OrderState](injector = any(), path = any(), state = any())(any())
      replaying.prepared shouldBe Right(())

      Thread.currentThread().interrupt()
      val ended =
        try replaying.replayer.replay(plain).copy(micros = 0L) -> Thread.currentThread().isInterrupted
        finally {
          // Reads the flag and clears it, so that the thread is clean for the specs after this one.
          Thread.interrupted()
          ()
        }

      ended shouldBe ((couldnt(kind = ReasonKind.UnitFailed, detail = "interrupted after no downstream call"), true))
      // The recording of the interrupted run was closed: the next run starts its own.
      replaying.replay(plain) shouldBe matched
    }

    "say Couldn't replay with the adapter's text when the adapter puts the run out of scope" in {
      val replaying = fixture()
      doReturn(Some("tenant 7 has not moved to the new path")).when(replaying.adapter).outOfScope(plain)

      replaying.replay(plain) shouldBe
        couldnt(kind = ReasonKind.OutOfScope, detail = "tenant 7 has not moved to the new path")
    }

    "say Couldn't replay when a work item is at a state id the adapter does not know" in {
      val elsewhere = plain.copy(items = Vector(penItem.copy(stateId = 99)))

      fixture().replay(elsewhere) shouldBe couldnt(kind = ReasonKind.OutOfScope, detail = "unknown state id 99")
    }

    "say Couldn't replay and name the row when a task row is missing" in {
      val replaying = fixture()

      replaying.replay(plain.copy(items = Vector.empty)) shouldBe
        couldnt(kind = ReasonKind.MissingData, detail = "no task rows")
      replaying.replay(plain.copy(items = Vector(penItem.copy(input = None)))) shouldBe
        couldnt(kind = ReasonKind.MissingData, detail = "INPUT row missing")
      replaying.replay(plain.copy(items = Vector(penItem.copy(output = None)))) shouldBe
        couldnt(kind = ReasonKind.MissingData, detail = "OUTPUT row missing")
    }

    "say Couldn't replay when the recorded input state cannot be decoded" in {
      val unreadable = plain.copy(items = Vector(penItem.copy(input = Some(json"""{"workItemId": 1001}"""))))

      fixture().replay(unreadable) shouldBe
        couldnt(kind = ReasonKind.BadInput, detail = "input state cannot be read: Missing required field")
    }

    "refuse to prepare when a boundary has no fake, and then replay nothing" in {
      val replaying = fixture()
      doReturn(Seq.empty).when(replaying.adapter).boundaryFakes

      replaying.replayer.prepare() shouldBe Left(
        ReplayError.Setup(
          "boundary without a fake: replay.fixture.HttpPriceClient, replay.fixture.PriceClient. " +
            "Add a fake to the adapter"
        )
      )
      replaying.replayer.replay(plain).copy(micros = 0L) shouldBe
        couldnt(kind = ReasonKind.UnitFailed, detail = "the production wiring was not prepared")
    }
  }
}
