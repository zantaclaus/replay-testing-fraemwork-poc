package replay.recording

import io.circe.Json
import replay.model.CallName
import replay.model.RecordedCall

final case class ChangedCall(
    recorded: RecordedCall,
    request: Json
)

// What the new path did with the recorded calls of one run. It is the multiset comparison of R5.
final case class CallLedger(
    changed: Vector[ChangedCall],
    missing: Vector[RecordedCall],
    unrecorded: Vector[CallName],
    sequence: Vector[CallName]
)

object CallLedger {
  val empty: CallLedger =
    CallLedger(changed = Vector.empty, missing = Vector.empty, unrecorded = Vector.empty, sequence = Vector.empty)
}
