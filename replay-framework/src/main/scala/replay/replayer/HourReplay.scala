package replay.replayer

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.syntax.EncoderOps
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPOutputStream
import replay.config.ReplaySettings
import replay.logging.Logging
import replay.model.GroupSummary
import replay.model.HourId
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.RecordedRun
import replay.model.ReplayError
import replay.model.RunRef
import replay.model.RunResult
import replay.model.UnitProgress
import replay.model.UnitSummary
import replay.model.Verdict
import replay.progress.WorkerProgress
import replay.store.BadRecord
import replay.store.DataLayout
import replay.store.PackReader
import scala.collection.mutable
import scala.util.Try
import scala.util.Using

// The replay step of one hour: pack -> one verdict per recorded run. It never talks to the warehouse.
@Singleton
class HourReplay @Inject() (
    replaySettings: ReplaySettings,
    packReader: PackReader,
    runReplayer: RunReplayer,
    workerProgress: WorkerProgress
) extends Logging {

  private val HeapSampleEvery = 256

  def run(hour: HourId, pack: Path, output: Path, wanted: Option[Set[String]]): Either[ReplayError, UnitSummary] = {
    val started = System.currentTimeMillis()
    val tally = new HourReplay.Tally(hour = hour, maxExamples = replaySettings.maxRunIdsPerGroup)
    for {
      _ <- runReplayer.prepare()
      _ <- Try(Files.createDirectories(output)).toEither.left.map(error =>
        ReplayError.Io(s"cannot create $output: $error")
      )
      _ = workerProgress.expectRuns(wanted.fold(packReader.manifest(pack).fold(_ => 0L, _.runs))(_.size.toLong))
      _ = workerProgress.enter(UnitProgress.Replaying)
      _ <- Using(resultsWriter(output.resolve(DataLayout.ResultsFile))) { results =>
        packReader.read(pack = pack, wanted = entry => wanted.forall(_.contains(entry.runId))) { record =>
          val result = record.fold(unreadable, replayOne)
          results.write(result.asJson.noSpaces)
          results.newLine()
          tally.add(result)
          workerProgress.runReplayed()
          if (tally.runs % HeapSampleEvery == 0) tally.sampleHeap()
        }
      }.toEither.left
        .map[ReplayError](error => ReplayError.Io(s"cannot write results of hour ${hour.key}: $error"))
        .flatten
      _ = workerProgress.enter(UnitProgress.Finishing)
      summary = tally.summary(replayMs = System.currentTimeMillis() - started)
      _ <- Try(Files.writeString(output.resolve(DataLayout.UnitFile), summary.asJson.noSpaces)).toEither.left
        .map(error => ReplayError.Io(s"cannot write the summary of hour ${hour.key}: $error"))
    } yield summary
  }

  private def unreadable(record: BadRecord): RunResult =
    couldnt(runId = record.runId, reason = Reason(kind = ReasonKind.BadInput, detail = "unreadable recorded run"))

  // R12: a run that makes the replayer itself fail is reported and does not stop the hour.
  // Only the kind of the failure is kept: its message could hold recorded data.
  private def replayOne(run: RecordedRun): RunResult =
    Try(runReplayer.replay(run)).fold(
      error =>
        couldnt(
          runId = run.runId,
          reason = Reason(kind = ReasonKind.UnitFailed, detail = s"the replay failed: ${error.getClass.getSimpleName}")
        ),
      identity
    )

  private def couldnt(runId: String, reason: Reason): RunResult =
    RunResult(
      runId = runId,
      verdict = Verdict.CouldntReplay,
      reason = reason,
      differences = Vector.empty,
      ruleHits = Vector.empty,
      proposedRuleHits = Vector.empty,
      outcome = None,
      micros = 0L
    )

  private def resultsWriter(file: Path): BufferedWriter =
    new BufferedWriter(new OutputStreamWriter(
      new GZIPOutputStream(Files.newOutputStream(file)),
      StandardCharsets.UTF_8
    ))
}

object HourReplay {

  // Counts while the hour is replayed. It keeps counters and a bounded sample per group, never the results.
  private final class Tally(hour: HourId, maxExamples: Int) {
    private final class Group(val first: RunResult) {
      var count: Long = 0L
      val examples: mutable.Buffer[RunRef] = mutable.Buffer.empty
    }

    private val verdicts = mutable.Map.empty[String, Long].withDefaultValue(0L)
    private val groups = mutable.LinkedHashMap.empty[String, Group]
    private val ruleHits = mutable.Map.empty[String, Long].withDefaultValue(0L)
    private val proposedHits = mutable.Map.empty[String, Long].withDefaultValue(0L)
    private var slowest = 0L
    private var peakHeap = 0L
    var runs: Long = 0L

    def add(result: RunResult): Unit = {
      runs += 1
      verdicts(result.verdict.name) += 1
      result.ruleHits.foreach(id => ruleHits(id) += 1)
      result.proposedRuleHits.foreach(id => proposedHits(id) += 1)
      slowest = math.max(slowest, result.micros)
      if (result.verdict != Verdict.Match) {
        val key = s"${result.verdict.name}|${result.reason.kind.name}|${result.reason.detail}"
        val group = groups.getOrElseUpdate(key, new Group(result))
        group.count += 1
        if (group.examples.size < maxExamples) group.examples += RunRef(hour = hour.key, runId = result.runId)
      }
    }

    def sampleHeap(): Unit =
      peakHeap = math.max(peakHeap, ManagementFactory.getMemoryMXBean.getHeapMemoryUsage.getUsed)

    def summary(replayMs: Long): UnitSummary = {
      sampleHeap()
      UnitSummary(
        hour = hour.key,
        done = true,
        failure = None,
        runs = runs,
        verdicts = verdicts.toMap,
        groups = groups.values.toVector.map { group =>
          GroupSummary(
            verdict = group.first.verdict,
            reasonKind = group.first.reason.kind,
            reason = group.first.reason.detail,
            runs = group.count,
            examples = group.examples.toVector,
            differences = group.first.differences
          )
        },
        ruleHits = ruleHits.toMap,
        proposedRuleHits = proposedHits.toMap,
        replayMs = replayMs,
        slowestRunMicros = slowest,
        peakHeapMb = peakHeap / (1024 * 1024)
      )
    }
  }
}
