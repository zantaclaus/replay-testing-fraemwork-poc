package replay.compare

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.Json
import replay.adapter.ReplayAdapter
import replay.model.Difference
import replay.model.ReplayError

// S2: turns a raw difference into a printable one. A value is shown only when its path is on the adapter's allowlist.
@Singleton
class DifferenceRenderer @Inject() (replayAdapter: ReplayAdapter) {

  private val MaxValueLength = 160

  private val allowlist: Either[ReplayError, Vector[PathPattern]] = {
    val parsed = replayAdapter.reportAllowlist.toVector.map(PathPattern.parse)
    val refused = parsed.collect { case Left(problem) => problem }
    if (refused.isEmpty) Right(parsed.collect { case Right(pattern) => pattern })
    else Left(ReplayError.Setup(s"report allowlist refused: ${refused.mkString("; ")}"))
  }

  def validate: Either[ReplayError, Unit] = allowlist.map(_ => ())

  def render(judged: JudgedDifference): Difference = {
    val allowed = allowlist.getOrElse(Vector.empty).exists(_.covers(judged.difference))
    Difference(
      scope = judged.difference.scope,
      path = judged.difference.path,
      kind = judged.difference.kind,
      recorded = judged.difference.recorded.map(value => print(value = value, allowed = allowed)),
      replayed = judged.difference.replayed.map(value => print(value = value, allowed = allowed)),
      ruleId = judged.ruleId
    )
  }

  private def print(value: Json, allowed: Boolean): String =
    if (allowed) value.noSpaces.take(MaxValueLength)
    else
      value.fold(
        jsonNull = "null",
        jsonBoolean = _ => "boolean",
        jsonNumber = _ => "number",
        jsonString = text => s"string(${text.length})",
        jsonArray = items => s"array(${items.size})",
        jsonObject = fields => s"object(${fields.size} keys)"
      )
}
