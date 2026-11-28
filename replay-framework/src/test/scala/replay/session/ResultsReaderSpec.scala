package replay.session

import io.circe.syntax.EncoderOps
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.GZIPOutputStream
import org.mockito.Mockito.mock
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.adapter.ReplayAdapter
import replay.model.Difference
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.GroupSummary
import replay.model.HourId
import replay.model.Reason
import replay.model.ReasonKind
import replay.model.ReplayError
import replay.model.RunRef
import replay.model.RunResult
import replay.model.UnitSummary
import replay.model.Verdict
import replay.store.DataLayout
import scala.util.Using

class ResultsReaderSpec extends AnyWordSpec with Matchers {

  private val Session = "20261128-101500-00ff"

  private val layout = new DataLayout(
    replaySettings = TestSettings.load(Map("dataRoot" -> Files.createTempDirectory("replay-results-spec").toString)),
    replayAdapter = mock(classOf[ReplayAdapter])
  )
  private val reader = new ResultsReader(layout)

  private val matched = RunResult(
    runId = "r-1",
    verdict = Verdict.Match,
    reason = Reason.none,
    differences = Vector.empty,
    ruleHits = Vector("R-1"),
    proposedRuleHits = Vector.empty,
    outcome = Some("priced"),
    micros = 420
  )
  private val mismatched = RunResult(
    runId = "r-2",
    verdict = Verdict.Mismatch,
    reason = Reason(kind = ReasonKind.Difference, detail = "state /total changed"),
    differences = Vector(
      Difference(
        scope = DifferenceScope.State,
        path = "/total",
        kind = DifferenceKind.Changed,
        recorded = Some("10"),
        replayed = Some("12"),
        ruleId = None
      )
    ),
    ruleHits = Vector.empty,
    proposedRuleHits = Vector("R-2"),
    outcome = None,
    micros = 950
  )

  private def hour(key: String): HourId = HourId.parse(key).toOption.get

  // The folder of one hour of the session, as a replay worker leaves it.
  private def unit(key: String): Path =
    Files.createDirectories(layout.unitDirectory(session = Session, hour = hour(key)))

  private def writeResults(key: String, results: Vector[RunResult]): Path = {
    val file = unit(key).resolve("results.jsonl.gz")
    Using.resource(new GZIPOutputStream(Files.newOutputStream(file))) { output =>
      results.foreach(result => output.write(s"${result.asJson.noSpaces}\n".getBytes(StandardCharsets.UTF_8)))
    }
    file
  }

  "ResultsReader" should {
    "know whether an hour of a session has results" in {
      writeResults(key = "2026112810", results = Vector(matched))

      Vector("2026112810", "2026112811").map(key => reader.exists(session = Session, hour = hour(key))) shouldBe
        Vector(true, false)
    }

    "read the results of an hour back, one run per line" in {
      writeResults(key = "2026112812", results = Vector(matched, mismatched))

      reader.read(session = Session, hour = hour("2026112812")) shouldBe Right(Vector(matched, mismatched))
    }

    "say which hour of which session has no results" in {
      val file = layout.unitDirectory(session = Session, hour = hour("2026112813")).resolve("results.jsonl.gz")

      reader.read(session = Session, hour = hour("2026112813")) shouldBe Left(
        ReplayError.Io(
          s"cannot read the results of hour 2026112813 in session $Session: java.nio.file.NoSuchFileException: $file"
        )
      )
    }

    "refuse results with a line that is not a result, and say which line" in {
      val file = unit("2026112815").resolve("results.jsonl.gz")
      Using.resource(new GZIPOutputStream(Files.newOutputStream(file))) { output =>
        output.write(s"${matched.asJson.noSpaces}\n{\"runId\":\"r-2\"}\n".getBytes(StandardCharsets.UTF_8))
      }

      // A dropped line would look like a run that was never replayed.
      reader.read(session = Session, hour = hour("2026112815")) shouldBe Left(
        ReplayError.Io(s"cannot read the results of hour 2026112815 in session $Session: line 2 is not a result")
      )
    }

    "say that an hour came from the store unless the session has the log of its own sync" in {
      Files.writeString(unit("2026112816").resolve("sync.log"), "what the sync worker of this hour wrote")
      unit("2026112817")

      Vector("2026112816", "2026112817").map(key => reader.fromStore(session = Session, hour = hour(key))) shouldBe
        Vector(false, true)
    }

    "say which hour of which session has results that are not gzip" in {
      Files.writeString(unit("2026112814").resolve("results.jsonl.gz"), matched.asJson.noSpaces)

      reader.read(session = Session, hour = hour("2026112814")) shouldBe Left(
        ReplayError.Io(
          s"cannot read the results of hour 2026112814 in session $Session: " +
            "java.util.zip.ZipException: Not in GZIP format"
        )
      )
    }

    "give the summary that the replay worker of an hour left" in {
      val summary = UnitSummary(
        hour = "2026112815",
        done = true,
        failure = None,
        runs = 2,
        verdicts = Map("match" -> 1L, "mismatch" -> 1L),
        groups = Vector(
          GroupSummary(
            verdict = Verdict.Mismatch,
            reasonKind = ReasonKind.Difference,
            reason = "state /total changed",
            runs = 1,
            examples = Vector(RunRef(hour = "2026112815", runId = "r-2")),
            differences = mismatched.differences
          )
        ),
        ruleHits = Map("R-1" -> 1L),
        proposedRuleHits = Map("R-2" -> 1L),
        replayMs = 3000,
        slowestRunMicros = 950,
        peakHeapMb = 300
      )
      Files.writeString(unit("2026112815").resolve("unit.json"), summary.asJson.noSpaces)

      reader.summary(session = Session, hour = hour("2026112815")) shouldBe Some(summary)
    }

    "have no summary for an hour whose worker left none, or one that cannot be read" in {
      Files.writeString(unit("2026112816").resolve("unit.json"), """{"hour":"2026112816"}""")

      Vector("2026112816", "2026112817").map(key => reader.summary(session = Session, hour = hour(key))) shouldBe
        Vector(None, None)
    }
  }
}
