package replay.cli

import cats.data.EitherT
import com.google.inject.Inject
import java.nio.file.Files
import java.time.LocalDateTime
import replay.adapter.ReplayAdapter
import replay.config.ReplayOptions
import replay.config.ReplaySettings
import replay.logging.Logging
import replay.logging.SessionLog
import replay.model.HourId
import replay.model.ReplayError
import replay.model.Verdict
import replay.precheck.Prechecks
import replay.precheck.WindowPlan
import replay.report.Report
import replay.session.ClasspathFingerprint
import replay.session.ResourceSampler
import replay.session.ResultsReader
import replay.session.Scheduler
import replay.session.SessionReporter
import replay.session.SessionState
import replay.session.SessionStore
import replay.session.WorkerLauncher
import replay.store.Cleaned
import replay.store.DataLayout
import replay.store.Janitor
import replay.store.PackReader
import replay.store.PackWriter
import scala.concurrent.ExecutionContext
import scala.concurrent.Future
import scala.jdk.CollectionConverters._
import scala.util.Try

// The full pipeline: pre-checks, sync what is missing, replay every hour, report.
class ReplayCommand @Inject() (
    replayOptions: ReplayOptions,
    replaySettings: ReplaySettings,
    replayAdapter: ReplayAdapter,
    dataLayout: DataLayout,
    prechecks: Prechecks,
    packReader: PackReader,
    sessionStore: SessionStore,
    classpathFingerprint: ClasspathFingerprint,
    scheduler: Scheduler,
    workerLauncher: WorkerLauncher,
    sessionReporter: SessionReporter,
    resourceSampler: ResourceSampler,
    resultsReader: ResultsReader,
    windowOptions: WindowOptions,
    janitor: Janitor,
    sessionLog: SessionLog
)(implicit executionContext: ExecutionContext)
    extends Command
    with Logging {

  private val BytesPerGb = 1024.0 * 1024 * 1024

  override def run(): EitherT[Future, ReplayError, Unit] = {
    val started = System.currentTimeMillis()
    // R16: every line of the command is kept, and goes into the file of the session once it has a folder.
    sessionLog.keep()
    val ran = for {
      _ <- EitherT.fromEither[Future](prechecks.environment())
      _ = if (replayOptions.flag("dryRun")) () else logCleaned(janitor.sweep())
      state <- EitherT.fromEither[Future](session())
      hours <- EitherT.fromEither[Future](parseHours(state.hours))
      _ = log.info(
        s"replay      session ${state.session} · agent ${replayAdapter.name} · ${hours.head.key} to ${hours.last.next.key} (${hours.size} hours)"
      )
      toSync = hours.filterNot(hour => packReader.exists(dataLayout.packDirectory(hour)))
      plan <- prechecks.window(toSync = toSync, keep = hours.toSet)
      _ = logPlan(hours = hours, toSync = toSync, plan = plan)
      _ <-
        if (replayOptions.flag("dryRun"))
          EitherT.rightT[Future, ReplayError](log.info("dry run     nothing was pulled or replayed"))
        else execute(state = state, hours = hours, plan = plan, started = started)
    } yield ()
    EitherT(ran.value.andThen { case _ => sessionLog.close() })
  }

  private def execute(
      state: SessionState,
      hours: Vector[HourId],
      plan: WindowPlan,
      started: Long
  ): EitherT[Future, ReplayError, Unit] =
    for {
      _ <- EitherT.fromEither[Future](sessionStore.save(state))
      _ = sessionLog.writeTo(state.session)
      _ = logCleaned(janitor.makeRoom(bytes = plan.bytesToEvict, keep = hours.toSet))
      _ = janitor.claimStaging(state.session)
      _ = cleanUpOnInterrupt(state.session)
      _ = replayOptions.get("rerun").flatMap(HourId.parse(_).toOption).foreach { hour =>
        PackWriter.deleteTree(dataLayout.unitDirectory(session = state.session, hour = hour))
      }
      chosen <- EitherT.fromEither[Future](selectRuns(state = state, hours = hours))
      outcomes <- EitherT.right[ReplayError](Future {
        resourceSampler.start(state.session)
        val finished = scheduler.run(
          session = state.session,
          hours = chosen,
          expectedRuns = plan.runsToSync,
          replayOptions = replayOptions
        )
        resourceSampler.stop(state.session)
        janitor.releaseStaging(state.session)
        finished
      })
      written <- EitherT.fromEither[Future](
        sessionReporter.write(
          state = state,
          hours = chosen,
          outcomes = outcomes,
          wallMs = System.currentTimeMillis() - started
        )
      )
    } yield logResult(report = written._1, directory = written._2.toString)

  // The middle loop: with -Preplay.runsOf=<session>, only the runs that had one of the wanted verdicts there are
  // replayed. Each hour gets the list of its run ids, and an hour without any is left out.
  private def selectRuns(state: SessionState, hours: Vector[HourId]): Either[ReplayError, Vector[HourId]] =
    state.options.get("runsOf") match {
      case None => Right(hours)
      case Some(earlier) =>
        for {
          verdicts <- wantedVerdicts()
          saved <- sessionStore.load(earlier)
          chosen <- hours.foldLeft[Either[ReplayError, Vector[HourId]]](Right(Vector.empty)) { (kept, hour) =>
            kept.flatMap { done =>
              if (resultsReader.exists(session = saved.session, hour = hour))
                for {
                  results <- resultsReader.read(session = saved.session, hour = hour)
                  runIds = results.filter(result => verdicts.contains(result.verdict)).map(_.runId)
                  _ <- writeWanted(session = state.session, hour = hour, runIds = runIds)
                } yield if (runIds.isEmpty) done else done :+ hour
              else Right(done :+ hour)
            }
          }
        } yield {
          log.info(
            s"runs of     session ${saved.session} with verdict ${verdicts.map(_.name).mkString(", ")}: ${chosen.size} hours"
          )
          chosen
        }
    }

  private def wantedVerdicts(): Either[ReplayError, Vector[Verdict]] =
    replayOptions.get("verdicts").getOrElse(ReplayCommand.NotMatch).split(",").toVector.map(_.trim)
      .foldLeft[Either[String, Vector[Verdict]]](Right(Vector.empty)) { (parsed, name) =>
        parsed.flatMap(verdicts => Verdict.parse(name).map(verdicts :+ _))
      }
      .left
      .map(problem => ReplayError.Setup(s"$problem (use match, expected, mismatch or couldnt)"))

  private def writeWanted(session: String, hour: HourId, runIds: Vector[String]): Either[ReplayError, Unit] =
    Try {
      val directory = dataLayout.unitDirectory(session = session, hour = hour)
      Files.createDirectories(directory)
      Files.write(directory.resolve(DataLayout.WantedFile), runIds.asJava)
      ()
    }.toEither.left.map(error => ReplayError.Io(s"cannot write the run list of hour ${hour.key}: $error"))

  // A new session, or the state of the session to resume. Resume is refused when the code under test changed (R11).
  private def session(): Either[ReplayError, SessionState] = {
    val current = classpathFingerprint.compute()
    replayOptions.get("resume") match {
      case Some(id) =>
        sessionStore.load(id).left.map[ReplayError](error => ReplayError.ResumeRefused(error.message)).flatMap {
          saved =>
            if (saved.fingerprint == current) Right(saved)
            else
              Left(
                ReplayError.ResumeRefused(
                  s"the code changed since session ${saved.session} started (fingerprint ${saved.fingerprint.take(12)} then, " +
                    s"${current.take(12)} now). Start a new session: the store is reused, so only the replay runs again"
                )
              )
        }
      case None =>
        // "latest" must be looked up now: once this session is saved, it is the latest one itself.
        for {
          earlier <- replayOptions.get("runsOf").fold[Either[ReplayError, Option[SessionState]]](Right(None)) { id =>
            sessionStore.load(id).map(Some(_))
          }
          hours <- earlier.fold(windowOptions.hours())(saved => parseHours(saved.hours))
        } yield SessionState(
          schemaVersion = SessionState.SchemaVersion,
          session = sessionStore.newId(),
          agent = replayAdapter.name,
          hours = hours.map(_.key),
          fingerprint = current,
          options = replayOptions.fromEngineer ++ earlier.map(saved => "runsOf" -> saved.session),
          startedAt = LocalDateTime.now(replaySettings.productionZone).toString
        )
    }
  }

  private def parseHours(keys: Vector[String]): Either[ReplayError, Vector[HourId]] =
    keys.foldLeft[Either[String, Vector[HourId]]](Right(Vector.empty)) { (parsed, key) =>
      parsed.flatMap(hours => HourId.parse(key).map(hours :+ _))
    }.left.map(ReplayError.Fatal(_))

  // R15: an interrupt stops the workers and removes whatever was half built.
  private def cleanUpOnInterrupt(session: String): Unit =
    Runtime.getRuntime.addShutdownHook(new Thread(() => {
      workerLauncher.stopAll()
      janitor.releaseStaging(session)
    }))

  private def logCleaned(cleaned: Cleaned): Unit =
    if (cleaned == Cleaned.nothing) ()
    else
      log.info(
        f"cleaned     ${cleaned.sessions}%d old sessions · ${cleaned.packs}%d packs · ${cleaned.stagingFolders}%d leftover staging folders · ${cleaned.bytes / BytesPerGb}%.2f GB freed"
      )

  private def logPlan(hours: Vector[HourId], toSync: Vector[HourId], plan: WindowPlan): Unit = {
    log.info(
      f"pre-checks  zone ${replaySettings.productionZone.getId} · data root ${replaySettings.dataRoot} · wiring and rules OK"
    )
    log.info(
      f"store       ${hours.size - toSync.size}%d hours already local · ${toSync.size}%d hours to pull " +
        f"(${plan.runsToSync.values.sum}%,d runs, about ${plan.estimatedGrowthBytes / BytesPerGb}%.1f GB) · " +
        f"${plan.freeBytes / BytesPerGb}%.0f GB free · ${replaySettings.maxConcurrentQueries}%d queries · ${replaySettings.workers}%d replay workers"
    )
    if (plan.bytesToEvict > 0)
      log.info(
        f"store       packs of older hours outside this window make room for ${plan.bytesToEvict / BytesPerGb}%.2f GB, to stay under the cap"
      )
  }

  private def logResult(report: Report, directory: String): Unit = {
    val shares = Verdict.all.map { verdict =>
      val count = report.totals.verdicts.getOrElse(verdict.name, 0L)
      f"${verdict.title} $count%,d (${count * 100.0 / math.max(1L, report.totals.runs)}%.2f%%)"
    }
    log.info(f"result      ${report.totals.runs}%,d recorded runs · ${shares.mkString(" · ")}")
    log.info(s"groups      ${report.groups.size} reasons for runs that are not a Match")
    val measured =
      if (report.coverage.measured)
        s" · ${report.coverage.coveredLines} of ${report.coverage.lines} lines reached · ${report.coverage.gapCount} gaps"
      else ""
    log.info(s"coverage    ${report.coverage.verdict}${if (report.coverage.why.isEmpty) ""
      else report.coverage.why.mkString(" (", "; ", ")")}$measured")
    log.info(
      report.resources.series.map(series => f"${series.title} ${series.peak}%,.0f ${series.unit}").mkString(
        "peak        ",
        " · ",
        ""
      )
    )
    log.info(
      f"time        ${report.timings.wallMs / 1000.0}%.1f s wall · sync ${report.timings.syncMs / 1000.0}%.1f s · replay ${report.timings.replayMs / 1000.0}%.1f s (summed over workers)"
    )
    log.info(s"report      $directory/report.html")
  }
}

object ReplayCommand {
  private val NotMatch = "expected,mismatch,couldnt"
}
