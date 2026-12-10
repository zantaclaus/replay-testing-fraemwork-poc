package replay.app.run

import java.nio.file.Path
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.app.TestData
import replay.app.model.VerdictCounts

// The files in this spec have the shape that the framework writes. The end-to-end spec reads real ones.
class FrameworkFilesSpec extends AnyWordSpec with Matchers {

  private def manifest(dataRoot: Path, day: String, hour: String, runs: Long): Path =
    TestData.write(
      dataRoot.resolve("store").resolve("fixture").resolve(day).resolve(hour).resolve("manifest.json"),
      s"""{"schemaVersion": 1, "agent": "fixture", "hour": "$day$hour", "runs": $runs, "rawBytes": 10, "packBytes": 5,
         |"queries": 1, "syncMs": 12, "createdAt": "2026-12-10T16:48:05Z"}""".stripMargin
    )

  private def session(dataRoot: Path, name: String, reportRoot: String): Path =
    TestData.write(
      dataRoot.resolve("sessions").resolve(name).resolve("session.json"),
      s"""{"schemaVersion": 1, "session": "$name", "agent": "fixture", "hours": ["2026120100"], "fingerprint": "ff",
         |"options": {"agent": "fixture", "reportRoot": "$reportRoot"}, "startedAt": "2026-12-10T16:48:14"}""".stripMargin
    )

  "FrameworkFiles.pulledRuns" should {
    "tell the runs of the hours that are in the store" in TestData.withFolder { dataRoot =>
      manifest(dataRoot = dataRoot, day = "20261201", hour = "00", runs = 636)
      manifest(dataRoot = dataRoot, day = "20261201", hour = "02", runs = 508)
      // Half a file, as a reader could see it without the atomic move of the framework.
      TestData.write(dataRoot.resolve("store/fixture/20261201/03/manifest.json"), """{"schemaVersion": 1, "ag""")

      new FrameworkFiles(dataRoot).pulledRuns(
        handler = "fixture",
        hourKeys = Vector("2026120100", "2026120101", "2026120102", "2026120103")
      ) shouldBe Map("2026120100" -> 636L, "2026120102" -> 508L)
    }

    "tell nothing about the hours of another task handler" in TestData.withFolder { dataRoot =>
      manifest(dataRoot = dataRoot, day = "20261201", hour = "00", runs = 636)

      new FrameworkFiles(dataRoot).pulledRuns(handler = "other", hourKeys = Vector("2026120100")) shouldBe Map.empty
    }
  }

  "FrameworkFiles.sessionOf" should {
    "find the session that writes its report under a folder" in TestData.withFolder { dataRoot =>
      session(dataRoot = dataRoot, name = "20261210-164814-2a25", reportRoot = "/home/replays/aaa/report")
      session(dataRoot = dataRoot, name = "20261210-170105-97a2", reportRoot = "/home/replays/bbb/report")
      // The folder of a pull alone has no session.json and no date at its start.
      TestData.write(dataRoot.resolve("sessions/sync-20261210-164802-21fb/units/2026120100/sync.log"), "")
      val files = new FrameworkFiles(dataRoot)

      files.sessionOf(Path.of("/home/replays/aaa/report")) shouldBe Some("20261210-164814-2a25")
      files.sessionOf(Path.of("/home/replays/bbb/report")) shouldBe Some("20261210-170105-97a2")
      files.sessionOf(Path.of("/home/replays/ccc/report")) shouldBe None
    }

    "find nothing before the first session" in TestData.withFolder { dataRoot =>
      new FrameworkFiles(dataRoot).sessionOf(Path.of("/home/replays/aaa/report")) shouldBe None
    }
  }

  "FrameworkFiles.hours" should {
    "tell which hours ended, and how far the others are" in TestData.withFolder { dataRoot =>
      val units = dataRoot.resolve("sessions").resolve("20261210-164814-2a25").resolve("units")
      TestData.write(
        units.resolve("2026120100").resolve("unit.json"),
        """{"hour": "2026120100", "done": true, "failure": null, "runs": 636,
          |"verdicts": {"couldnt": 29, "mismatch": 29, "match": 578}, "groups": [], "ruleHits": {},
          |"proposedRuleHits": {}, "replayMs": 900, "slowestRunMicros": 10, "peakHeapMb": 30}""".stripMargin
      )
      TestData.write(
        units.resolve("2026120101").resolve("replay-progress.json"),
        """{"step": "replay", "hour": "2026120101", "pid": 1699, "at": 1796921296632, "phase": "replaying",
          |"runsTotal": 569, "runsDone": 120, "bytesDone": 0, "rows": 0, "bytes": 0}""".stripMargin
      )

      new FrameworkFiles(dataRoot).hours(
        session = "20261210-164814-2a25",
        hourKeys = Vector("2026120100", "2026120101", "2026120102")
      ) shouldBe Vector(
        HourProgress(
          hour = "2026120100",
          ended = true,
          runsReplayed = 636,
          counts = VerdictCounts(runs = 636, matched = 578, expected = 0, mismatch = 29, couldnt = 29)
        ),
        HourProgress(hour = "2026120101", ended = false, runsReplayed = 120, counts = VerdictCounts.empty),
        HourProgress(hour = "2026120102", ended = false, runsReplayed = 0, counts = VerdictCounts.empty)
      )
    }
  }

  "FrameworkFiles.replayStarted" should {
    val hourKeys = Vector("2026120100", "2026120101", "2026120102")

    "say no for a session that started no hour" in TestData.withFolder { dataRoot =>
      val session = dataRoot.resolve("sessions").resolve("20261210-164814-2a25")
      TestData.write(session.resolve("session.json"), """{"options": {}}""")
      // The log of the pull step of an hour is no sign of a replay.
      TestData.write(session.resolve("units").resolve("2026120100").resolve("sync.log"), "pulled")
      val files = new FrameworkFiles(dataRoot)

      files.replayStarted(session = "20261210-164814-2a25", hourKeys = hourKeys) shouldBe false
      files.replayStarted(session = "20261210-170105-97a2", hourKeys = hourKeys) shouldBe false
    }

    "say yes once a worker has written its progress, even with no run replayed yet" in TestData.withFolder {
      dataRoot =>
        val units = dataRoot.resolve("sessions").resolve("20261210-164814-2a25").resolve("units")
        TestData.write(
          units.resolve("2026120101").resolve("replay-progress.json"),
          """{"step": "replay", "hour": "2026120101", "pid": 1699, "at": 1796921296632, "phase": "starting",
            |"runsTotal": 569, "runsDone": 0, "bytesDone": 0, "rows": 0, "bytes": 0}""".stripMargin
        )

        new FrameworkFiles(dataRoot).replayStarted(session = "20261210-164814-2a25", hourKeys = hourKeys) shouldBe true
    }

    "say yes once an hour has ended" in TestData.withFolder { dataRoot =>
      val units = dataRoot.resolve("sessions").resolve("20261210-164814-2a25").resolve("units")
      TestData.write(units.resolve("2026120102").resolve("unit.json"), """{"runs": 600, "verdicts": {"match": 600}}""")
      val files = new FrameworkFiles(dataRoot)

      files.replayStarted(session = "20261210-164814-2a25", hourKeys = hourKeys) shouldBe true
      // Only the hours that are asked for count.
      files.replayStarted(session = "20261210-164814-2a25", hourKeys = Vector("2026120100")) shouldBe false
    }
  }

  "FrameworkFiles.report" should {
    "read the totals, the groups and the coverage of a report" in TestData.withFolder { home =>
      val reportRoot = home.resolve("report")
      TestData.write(
        reportRoot.resolve("20261210-164814-2a25").resolve("report.json"),
        """{"schemaVersion": 3, "session": "20261210-164814-2a25", "agent": "fixture",
          |"totals": {"runs": 2904, "verdicts": {"match": 2613, "mismatch": 151, "couldnt": 140}, "errorShare": 0.0},
          |"groups": [{"verdict": "mismatch", "reasonKind": "difference", "reason": "state /total changed",
          |  "runs": 151, "share": 0.052, "firstHour": "2026120100", "lastHour": "2026120105",
          |  "examples": [{"hour": "2026120100", "runId": "r-2026120100-000005"}], "differences": [], "reproduce": "x"}],
          |"coverage": {"verdict": "no verdict", "why": ["the window is 0 full days, at least 3 are needed"],
          |  "measured": true, "classes": 3, "lines": 16, "coveredLines": 13, "gapCount": 3, "gaps": [], "files": []}}""".stripMargin
      )
      TestData.write(reportRoot.resolve("20261210-164814-2a25").resolve("report.html"), "<html></html>")
      val files = new FrameworkFiles(home.resolve("data"))

      files.report(reportRoot) shouldBe Some(
        ReportSummary(
          session = "20261210-164814-2a25",
          totals = VerdictCounts(runs = 2904, matched = 2613, expected = 0, mismatch = 151, couldnt = 140),
          groups = Vector(
            ReportGroup(
              verdict = "mismatch",
              reasonKind = "difference",
              reason = "state /total changed",
              runs = 151,
              share = 0.052,
              firstHour = "2026120100",
              lastHour = "2026120105"
            )
          ),
          coverage = ReportCoverage(
            verdict = "no verdict",
            why = Vector("the window is 0 full days, at least 3 are needed"),
            measured = true,
            lines = 16,
            coveredLines = 13
          )
        )
      )
      files.reportPage(reportRoot) shouldBe Some(reportRoot.resolve("20261210-164814-2a25").resolve("report.html"))
    }

    "have nothing to tell before the report is written" in TestData.withFolder { home =>
      val files = new FrameworkFiles(home.resolve("data"))

      files.report(home.resolve("report")) shouldBe None
      files.reportPage(home.resolve("report")) shouldBe None
    }
  }
}
