package sample.agent.replay.synthetic

import io.circe.Json
import io.circe.syntax.EncoderOps
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.SplittableRandom
import replay.mock.Ballast
import replay.mock.SyntheticAgent
import replay.mock.SyntheticRun
import replay.model.CallRow
import replay.model.HourId
import replay.model.NoPrint
import replay.model.RowKind
import replay.model.TaskRow
import replay.model.Verdict
import sample.agent.model.HistoryEntry
import sample.agent.model.WorkItemState
import sample.agent.replay.SampleReplayAdapter
import scala.math.BigDecimal.RoundingMode

// Makes up what production would have recorded for the sample agent, including the awkward cases:
// rows that spill into the next hour, another spelling of the agent name, masked values, missing rows.
// About one run in a hundred carries a planted scenario. Each scenario has a known correct verdict.
final class SampleSyntheticAgent extends SyntheticAgent {
  import SampleSyntheticAgent._

  override def name: String = SampleReplayAdapter.Name

  override def run(runId: String, hour: HourId, random: SplittableRandom, payloadKb: Int): SyntheticRun = {
    val scenario = pickScenario(random)
    val tenantId = if (scenario == OutOfScopeTenant) SampleReplayAdapter.TestTenant else 1 + random.nextInt(40)
    val subjectId = NoPrint(random.nextLong(1000000000L))
    val startedAt = hour.start.toInstant(ZoneOffset.UTC).plusMillis(random.nextInt(3600 * 1000).toLong)
    // One run in a hundred is slow, so some rows and calls land in the next hour's partition.
    val tookMs = if (random.nextInt(100) == 0) 30000L + random.nextInt(90000) else 40L + random.nextInt(800)
    val finishedAt = startedAt.plusMillis(tookMs)

    val itemCount = math.max(ItemCounts(random.nextInt(ItemCounts.size)), if (scenario == UnknownStateId) 2 else 1)
    val inputs = (0 until itemCount).toVector.map { index =>
      newItem(
        random = random,
        tenantId = tenantId,
        workItemId = 1000000L + random.nextInt(900000000) + index,
        special = Some(scenario).filter(_ => index == 0)
      )
    }
    val ballast = inputs.map(_ =>
      Ballast.jsonArray(random = random, bytes = Ballast.sizeBytes(random = random, meanKb = payloadKb))
    )
    val legacy = LegacyAgent.run(
      items = inputs,
      world = new LegacyWorld(random),
      finishedAt = finishedAt.toString,
      maxRetries = SampleReplayAdapter.MaxRetries
    )

    val inputRows = inputs.indices.toVector.map { index =>
      val stateId = if (scenario == UnknownStateId && index == itemCount - 1) UnknownState else SelectingState
      taskRow(
        runId = runId,
        item = inputs(index),
        ballast = ballast(index),
        kind = RowKind.Input,
        stateId = stateId,
        subjectId = subjectId,
        at = startedAt.plusMillis(index.toLong)
      )
    }
    val outputRows = legacy.outputs.indices.toVector.map { index =>
      taskRow(
        runId = runId,
        item = legacy.outputs(index),
        ballast = ballast(index),
        kind = RowKind.Output,
        stateId = NextState,
        subjectId = subjectId,
        at = finishedAt
      )
    }
    val callRows = legacy.calls.indices.toVector.map { index =>
      val call = legacy.calls(index)
      val at = startedAt.plusMillis(tookMs * (index + 1) / (legacy.calls.size + 1))
      CallRow(
        runId = runId,
        // The dependency table spells the agent in upper case.
        agentName = "SAMPLE-AGENT",
        dependency = call.dependency,
        method = call.method,
        request = call.request.noSpaces,
        response = call.response.map(_.noSpaces),
        error = call.error,
        createdAt = at,
        partition = partitionOf(at)
      )
    }

    SyntheticRun(
      scenario = scenario,
      expectedVerdict = expectedVerdict(scenario = scenario, outputs = legacy.outputs),
      taskRows = inputRows ++ (if (scenario == MissingOutputRow) outputRows.dropRight(1) else outputRows),
      callRows = callRows
    )
  }

  private def pickScenario(random: SplittableRandom): String = {
    val draw = random.nextInt(10000)
    Planted.collectFirst { case (name, upTo) if draw < upTo => name }.getOrElse(Organic)
  }

  private def newItem(
      random: SplittableRandom,
      tenantId: Int,
      workItemId: Long,
      special: Option[String]
  ): WorkItemState = {
    val units = special match {
      case Some(NegativeUnits) => -1 - random.nextInt(5)
      case Some(StuckHandler) => 7777
      case Some(BulkOrder) => 501 + random.nextInt(400)
      case _ => 1 + random.nextInt(200)
    }
    WorkItemState(
      workItemId = workItemId,
      tenantId = tenantId,
      itemCode = f"IT-${random.nextInt(5000)}%04d",
      requestedUnits = units,
      status = WorkItemState.Pending,
      attempts = random.nextInt(2),
      allocation = None,
      history = Vector.fill(random.nextInt(3))(HistoryEntry(event = "queued", detail = s"step ${random.nextInt(9)}")),
      updatedAt = "2026-01-01T00:00:00Z",
      ballast = Json.Null
    )
  }

  // The ballast is spliced in as text: building it as a JSON tree first would cost more than everything else here.
  private def taskRow(
      runId: String,
      item: WorkItemState,
      ballast: String,
      kind: RowKind,
      stateId: Int,
      subjectId: NoPrint[Long],
      at: Instant
  ): TaskRow =
    TaskRow(
      runId = runId,
      workItemId = item.workItemId,
      agentName = "sample-agent",
      stateId = stateId,
      kind = kind,
      payload = item.asJson.noSpaces.stripSuffix("\"ballast\":null}") + "\"ballast\":" + ballast + "}",
      subjectId = subjectId,
      tenantId = item.tenantId,
      createdAt = at,
      partition = partitionOf(at)
    )

  private def partitionOf(at: Instant): HourId = HourId.of(LocalDateTime.ofInstant(at, ZoneOffset.UTC))

  private def expectedVerdict(scenario: String, outputs: Vector[WorkItemState]): Verdict = scenario match {
    case OutOfScopeTenant | MissingOutputRow | UnknownStateId | StuckHandler => Verdict.CouldntReplay
    case NegativeUnits | BulkOrder => Verdict.Mismatch
    case _ =>
      val roundsDifferently = outputs.flatMap(_.allocation).exists { allocation =>
        (allocation.unitPrice * allocation.units).setScale(2, RoundingMode.HALF_UP) != allocation.total
      }
      if (outputs.exists(_.status == WorkItemState.Rejected)) Verdict.Mismatch
      else if (roundsDifferently) Verdict.ExpectedDifference
      else Verdict.Match
  }
}

object SampleSyntheticAgent {
  val Organic = "organic"
  val OutOfScopeTenant = "out-of-scope tenant"
  val MissingOutputRow = "missing output row"
  val UnknownStateId = "unknown state id"
  val StuckHandler = "stuck handler"
  val NegativeUnits = "negative units"
  val BulkOrder = "bulk order"

  private val SelectingState = 20
  private val NextState = 21
  private val UnknownState = 99

  // Work items per run. The average is about 2.2, which gives a run of about 270 KB at 54 KB per state.
  private val ItemCounts = Vector(1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 5)

  // Cumulative odds out of 10000.
  private val Planted = Vector(
    OutOfScopeTenant -> 30,
    MissingOutputRow -> 60,
    UnknownStateId -> 70,
    StuckHandler -> 75,
    NegativeUnits -> 95,
    BulkOrder -> 135
  )
}
