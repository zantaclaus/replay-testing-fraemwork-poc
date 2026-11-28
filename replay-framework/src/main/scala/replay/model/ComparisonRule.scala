package replay.model

sealed abstract class RuleKind(val name: String)

object RuleKind {
  case object Ignore extends RuleKind("ignore")
  case object ExpectedDifference extends RuleKind("expected difference")
  case object PresenceOnly extends RuleKind("presence only")
  case object MaskedValue extends RuleKind("masked value")
}

sealed abstract class RuleStatus(val name: String)

object RuleStatus {
  case object Approved extends RuleStatus("approved")
  case object Proposed extends RuleStatus("proposed")
}

// `pattern` examples: "state:/allocation/total", "state:/history/*/at", "call:quota.reserve:request/traceId".
final case class ComparisonRule(
    id: String,
    pattern: String,
    kind: RuleKind,
    reason: String,
    status: RuleStatus
)

final case class CallOrderMark(
    first: CallName,
    second: CallName
)
