package replay.compare

import com.google.inject.Inject
import com.google.inject.Singleton
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.model.CallName
import replay.model.CallOrderMark
import replay.model.DifferenceKind
import replay.model.DifferenceScope
import replay.model.RecordedRun
import replay.recording.CallLedger

// Turns the call ledger of one run into differences: changed, missing and unrecorded calls, and order flips.
@Singleton
class CallComparer @Inject() (replayAdapter: ReplayAdapter, replaySettings: ReplaySettings, jsonDiffer: JsonDiffer) {

  def compare(run: RecordedRun, ledger: CallLedger): Vector[RawDifference] = {
    val changed = ledger.changed.flatMap { call =>
      jsonDiffer
        .diff(recorded = call.recorded.request, replayed = call.request)
        // A value that was masked at the source cannot be compared. It matches anything, as it does in CallMatcher.
        .filterNot(found => found.recorded.flatMap(_.asString).exists(replaySettings.maskTokens.contains))
        .map { found =>
          RawDifference(
            scope = DifferenceScope.Call,
            call = Some(call.recorded.name),
            segments = "request" +: found.path,
            kind = found.kind,
            recorded = found.recorded,
            replayed = found.replayed
          )
        }
    }
    val missing = ledger.missing.map(call => wholeCall(name = call.name, kind = DifferenceKind.MissingCall))
    val unrecorded = ledger.unrecorded.map(name => wholeCall(name = name, kind = DifferenceKind.UnrecordedCall))
    val flipped = replayAdapter.callOrderMarks.toVector.filter { mark =>
      isFlipped(mark = mark, recorded = run.calls.map(_.name), replayed = ledger.sequence)
    }.map(mark => wholeCall(name = orderName(mark), kind = DifferenceKind.OrderChanged))
    changed ++ missing ++ unrecorded ++ flipped
  }

  private def isFlipped(mark: CallOrderMark, recorded: Vector[CallName], replayed: Vector[CallName]): Boolean =
    (firstBefore(mark = mark, calls = recorded), firstBefore(mark = mark, calls = replayed)) match {
      case (Some(before), Some(after)) => before != after
      case _ => false
    }

  private def firstBefore(mark: CallOrderMark, calls: Vector[CallName]): Option[Boolean] = {
    val first = calls.indexOf(mark.first)
    val second = calls.indexOf(mark.second)
    if (first >= 0 && second >= 0) Some(first < second) else None
  }

  private def orderName(mark: CallOrderMark): CallName =
    CallName(dependency = mark.first.label, method = s"before ${mark.second.label}")

  private def wholeCall(name: CallName, kind: DifferenceKind): RawDifference =
    RawDifference(
      scope = DifferenceScope.Call,
      call = Some(name),
      segments = Vector.empty,
      kind = kind,
      recorded = None,
      replayed = None
    )
}
