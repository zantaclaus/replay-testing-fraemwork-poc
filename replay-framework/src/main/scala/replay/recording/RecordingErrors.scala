package replay.recording

import replay.model.CallName

// What a recorded call answered when the legacy agent got an error from the dependency.
final case class RecordedError(message: String)

final class UnrecordedCallException(val call: CallName)
    extends RuntimeException(s"no recorded call matches ${call.label}")

final class RecordingClosedException extends RuntimeException("no recorded run is being replayed")

final class UnreadableAnswerException(val call: CallName, detail: String)
    extends RuntimeException(s"the recorded answer of ${call.label} cannot be read: $detail")
