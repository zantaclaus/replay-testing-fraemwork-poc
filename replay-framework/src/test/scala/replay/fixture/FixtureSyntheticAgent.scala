package replay.fixture

import io.circe.Json
import io.circe.syntax.EncoderOps
import java.time.Instant
import java.time.ZoneOffset
import java.util.SplittableRandom
import replay.mock.SyntheticAgent
import replay.mock.SyntheticRun
import replay.model.CallRow
import replay.model.HourId
import replay.model.NoPrint
import replay.model.RowKind
import replay.model.TaskRow
import replay.model.Verdict

// Makes up what production would have recorded for the fixture agent. About one run in ten carries a planted
// scenario with a known correct verdict, so a spec can check the framework against the generator.
final class FixtureSyntheticAgent extends SyntheticAgent {
  import FixtureSyntheticAgent._

  override def name: String = FixtureAdapter.Name

  override def run(runId: String, hour: HourId, random: SplittableRandom, payloadKb: Int): SyntheticRun = {
    val scenario = pickScenario(random)
    val startedAt = hour.start.toInstant(ZoneOffset.UTC).plusMillis(random.nextInt(LatestStartMillis).toLong)
    val tenantId = 1 + random.nextInt(5)
    val firstId = 1000L + random.nextInt(900000) * 10L
    val lines = (0 until 1 + random.nextInt(2)).toVector.map { index =>
      OrderLine(
        workItemId = firstId + index,
        sku = s"sku-${random.nextInt(50)}",
        units =
          if (scenario == Bulk && index == 0) BulkUnits + random.nextInt(3) else 1 + random.nextInt(BulkUnits - 1),
        total = None,
        status = OrderLine.New
      )
    }
    val quotes = lines.map(_ => Quote(unitPrice = 100 + random.nextInt(900)))
    val outputs = lines.zip(quotes).map { case (line, quote) =>
      line.copy(total = Some(legacyTotal(units = line.units, unitPrice = quote.unitPrice)), status = OrderLine.Priced)
    }

    val inputRows = lines.indices.toVector.map { index =>
      taskRow(
        runId = runId,
        line = lines(index),
        kind = RowKind.Input,
        stateId = FixtureAdapter.SelectingState,
        tenantId = tenantId,
        at = startedAt.plusMillis(index.toLong),
        hour = hour
      )
    }
    val outputRows = outputs.map { line =>
      taskRow(
        runId = runId,
        line = line,
        kind = RowKind.Output,
        stateId = FixtureAdapter.NextState,
        tenantId = tenantId,
        at = startedAt.plusMillis(TookMillis),
        hour = hour
      )
    }
    val callRows = lines.indices.toVector.map { index =>
      CallRow(
        runId = runId,
        agentName = FixtureAdapter.AgentName,
        dependency = FixtureAdapter.PriceDependency,
        method = FixtureAdapter.QuoteMethod,
        request = Json.obj("sku" -> lines(index).sku.asJson).noSpaces,
        response = Some(quotes(index).asJson.noSpaces),
        error = None,
        createdAt = startedAt.plusMillis(10L + index),
        partition = hour
      )
    }

    SyntheticRun(
      scenario = scenario,
      expectedVerdict = ExpectedVerdicts(scenario),
      taskRows = inputRows ++ (if (scenario == LostOutput) outputRows.dropRight(1) else outputRows),
      callRows = callRows
    )
  }

  private def pickScenario(random: SplittableRandom): String = random.nextInt(20) match {
    case 0 => Bulk
    case 1 => LostOutput
    case _ => Plain
  }

  // The legacy agent gave a discount on bulk lines. The new path of the fixture agent does not: a planted mismatch.
  private def legacyTotal(units: Int, unitPrice: Int): Int =
    if (units >= BulkUnits) unitPrice * units * 9 / 10 else unitPrice * units

  private def taskRow(
      runId: String,
      line: OrderLine,
      kind: RowKind,
      stateId: Int,
      tenantId: Int,
      at: Instant,
      hour: HourId
  ): TaskRow =
    TaskRow(
      runId = runId,
      workItemId = line.workItemId,
      agentName = FixtureAdapter.AgentName,
      stateId = stateId,
      kind = kind,
      payload = line.asJson.noSpaces,
      subjectId = NoPrint(0L),
      tenantId = tenantId,
      createdAt = at,
      partition = hour
    )
}

object FixtureSyntheticAgent {
  val Plain = "plain"
  val Bulk = "bulk line"
  val LostOutput = "lost output row"

  val ExpectedVerdicts: Map[String, Verdict] =
    Map(Plain -> Verdict.Match, Bulk -> Verdict.Mismatch, LostOutput -> Verdict.CouldntReplay)

  private val BulkUnits = 10
  private val TookMillis = 50L
  // Every row of a run stays inside the hour of the run.
  private val LatestStartMillis = 3500 * 1000
}
