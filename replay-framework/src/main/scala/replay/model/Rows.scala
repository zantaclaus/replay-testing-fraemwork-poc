package replay.model

import java.time.Instant
import java.util.Locale

sealed abstract class RowKind(val name: String)

object RowKind {
  case object Input extends RowKind("INPUT")
  case object Output extends RowKind("OUTPUT")

  // The locale of the machine must not decide how a name is read: with a Turkish locale "input" has another capital I.
  def parse(name: String): Either[String, RowKind] = name.toUpperCase(Locale.ROOT) match {
    case Input.name => Right(Input)
    case Output.name => Right(Output)
    case _ => Left(s"unknown row kind '$name'")
  }
}

// One row of the task-row table, in the shape the warehouse returns it.
final case class TaskRow(
    runId: String,
    workItemId: Long,
    agentName: String,
    stateId: Int,
    kind: RowKind,
    payload: String,
    subjectId: NoPrint[Long],
    tenantId: Int,
    createdAt: Instant,
    partition: HourId
)

// One row of the dependency-call table.
final case class CallRow(
    runId: String,
    agentName: String,
    dependency: String,
    method: String,
    request: String,
    response: Option[String],
    error: Option[String],
    createdAt: Instant,
    partition: HourId
)
