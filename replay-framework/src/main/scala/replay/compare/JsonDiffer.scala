package replay.compare

import com.google.inject.Inject
import com.google.inject.Singleton
import io.circe.Json
import io.circe.JsonObject
import replay.model.DifferenceKind
import scala.collection.mutable

final case class JsonDifference(
    path: Vector[String],
    kind: DifferenceKind,
    recorded: Option[Json],
    replayed: Option[Json]
)

// Whole-document JSON diff. Key order and number formatting never count as a difference.
@Singleton
class JsonDiffer @Inject() () {

  def diff(recorded: Json, replayed: Json): Vector[JsonDifference] = {
    val found = Vector.newBuilder[JsonDifference]
    walk(path = Vector.empty, recorded = recorded, replayed = replayed, found = found)
    found.result()
  }

  // Equal subtrees are skipped before any path is built, so a large unchanged state costs one comparison pass.
  private def walk(
      path: Vector[String],
      recorded: Json,
      replayed: Json,
      found: mutable.Builder[JsonDifference, Vector[JsonDifference]]
  ): Unit =
    if (recorded == replayed) ()
    else
      (recorded.asObject, replayed.asObject) match {
        case (Some(left), Some(right)) => walkObject(path = path, recorded = left, replayed = right, found = found)
        case _ =>
          (recorded.asArray, replayed.asArray) match {
            case (Some(left), Some(right)) => walkArray(path = path, recorded = left, replayed = right, found = found)
            case _ =>
              found += JsonDifference(
                path = path,
                kind = DifferenceKind.Changed,
                recorded = Some(recorded),
                replayed = Some(replayed)
              )
          }
      }

  private def walkObject(
      path: Vector[String],
      recorded: JsonObject,
      replayed: JsonObject,
      found: mutable.Builder[JsonDifference, Vector[JsonDifference]]
  ): Unit =
    (recorded.keys ++ replayed.keys).toVector.distinct.foreach { key =>
      walkPair(path = path :+ key, recorded = recorded(key), replayed = replayed(key), found = found)
    }

  private def walkArray(
      path: Vector[String],
      recorded: Vector[Json],
      replayed: Vector[Json],
      found: mutable.Builder[JsonDifference, Vector[JsonDifference]]
  ): Unit =
    (0 until math.max(recorded.size, replayed.size)).foreach { index =>
      walkPair(
        path = path :+ index.toString,
        recorded = recorded.lift(index),
        replayed = replayed.lift(index),
        found = found
      )
    }

  private def walkPair(
      path: Vector[String],
      recorded: Option[Json],
      replayed: Option[Json],
      found: mutable.Builder[JsonDifference, Vector[JsonDifference]]
  ): Unit =
    (recorded, replayed) match {
      case (Some(left), Some(right)) => walk(path = path, recorded = left, replayed = right, found = found)
      case (Some(left), None) =>
        found += JsonDifference(
          path = path,
          kind = DifferenceKind.MissingInReplay,
          recorded = Some(left),
          replayed = None
        )
      case (None, Some(right)) =>
        found += JsonDifference(
          path = path,
          kind = DifferenceKind.AddedInReplay,
          recorded = None,
          replayed = Some(right)
        )
      case (None, None) => ()
    }
}
