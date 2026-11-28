package replay.recording

import io.circe.Json
import io.circe.literal.JsonStringContext
import java.time.Instant
import java.time.LocalDate
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec
import replay.TestSettings
import replay.adapter.RequestContext
import replay.model.CallName
import replay.model.HourId
import replay.model.RecordedCall
import replay.model.RecordedRun

class CurrentRecordingSpec extends AsyncWordSpec with Matchers {

  private def call(method: String, request: Json, response: Option[Json], error: Option[String]): RecordedCall =
    RecordedCall(
      dependency = "quota",
      method = method,
      createdAt = Instant.EPOCH,
      request = request,
      response = response,
      error = error
    )

  private val reserved = call("reserve", json"""{"units": 5}""", Some(json"""{"granted": 5}"""), None)
  private val busy = call("reserve", json"""{"units": 9}""", None, Some("quota busy"))
  private val released = call("release", json"""{"units": 5}""", Some(json"""{}"""), None)

  private val run = RecordedRun(
    runId = "r-1",
    hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10),
    tenantId = 7,
    subjectId = None,
    items = Vector.empty,
    calls = Vector(reserved, busy, released)
  )
  private val context = RequestContext(runId = "r-1", tenantId = 7, subjectId = None, attributes = Map.empty)

  private def recording(): CurrentRecording = {
    val current = new CurrentRecording(new CallMatcher(TestSettings.load()))
    current.begin(run = run, context = context)
    current
  }

  "CurrentRecording" should {
    "answer a call from the recording of the current run" in {
      recording().answerAs[Json](dependency = "quota", method = "reserve", request = json"""{"units": 5}""").map {
        answer =>
          answer shouldBe Right(json"""{"granted": 5}""")
      }
    }

    "give back the error that the legacy agent got" in {
      recording().answerAs[Json](dependency = "quota", method = "reserve", request = json"""{"units": 9}""").map {
        answer =>
          answer shouldBe Left(RecordedError("quota busy"))
      }
    }

    "fail a call that was never recorded, and name it" in {
      recoverToExceptionIf[UnrecordedCallException] {
        recording().answerAs[Json](dependency = "quota", method = "refund", request = json"""{"units": 5}""")
      }.map(error => error.getMessage shouldBe "no recorded call matches quota.refund")
    }

    "answer nothing once the run has ended" in {
      val current = recording()
      current.end()
      recoverToExceptionIf[RecordingClosedException] {
        current.answerAs[Json](dependency = "quota", method = "reserve", request = json"""{"units": 5}""")
      }.map(error => error.getMessage shouldBe "no recorded run is being replayed")
    }

    "keep a ledger of changed, missing and unrecorded calls in the order they were made" in {
      val current = recording()
      current.answer(name = CallName(dependency = "quota", method = "reserve"), request = json"""{"units": 6}""")
      current.answer(name = CallName(dependency = "quota", method = "refund"), request = json"""{}""")

      current.lastCall shouldBe Some(CallName(dependency = "quota", method = "refund"))
      current.end() shouldBe CallLedger(
        changed = Vector(ChangedCall(recorded = reserved, request = json"""{"units": 6}""")),
        missing = Vector(busy, released),
        unrecorded = Vector(CallName(dependency = "quota", method = "refund")),
        sequence =
          Vector(CallName(dependency = "quota", method = "reserve"), CallName(dependency = "quota", method = "refund"))
      )
    }
  }
}
