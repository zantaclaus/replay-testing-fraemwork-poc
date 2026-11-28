package replay.recording

import com.google.inject.Inject
import io.circe.Decoder
import io.circe.Json
import replay.adapter.RequestContext
import replay.model.CallName
import replay.model.RecordedCall
import replay.model.RecordedRun
import scala.collection.mutable
import scala.concurrent.Future

// The recorded run that is being replayed right now. Fakes answer every downstream call from it (R3).
// One instance belongs to one production injector, and a worker replays one run at a time.
class CurrentRecording @Inject() (callMatcher: CallMatcher) {

  private final class ActiveRun(val run: RecordedRun, val context: RequestContext) {
    val used: mutable.Set[Int] = mutable.Set.empty
    val changed: mutable.Buffer[ChangedCall] = mutable.Buffer.empty
    val unrecorded: mutable.Buffer[CallName] = mutable.Buffer.empty
    val sequence: mutable.Buffer[CallName] = mutable.Buffer.empty
  }

  private var active: Option[ActiveRun] = None

  def begin(run: RecordedRun, context: RequestContext): Unit = synchronized {
    active = Some(new ActiveRun(run = run, context = context))
  }

  def end(): CallLedger = synchronized {
    val ledger = active.fold(CallLedger.empty) { current =>
      CallLedger(
        changed = current.changed.toVector,
        missing = current.run.calls.zipWithIndex.filterNot { case (_, index) => current.used(index) }.map(_._1),
        unrecorded = current.unrecorded.toVector,
        sequence = current.sequence.toVector
      )
    }
    active = None
    ledger
  }

  def requestContext: Option[RequestContext] = synchronized(active.map(_.context))

  def lastCall: Option[CallName] = synchronized(active.flatMap(_.sequence.lastOption))

  // For a fake: the recorded answer, decoded. A call with no recording fails, and the run names it.
  def answerAs[A](dependency: String, method: String, request: Json)(implicit
      decoder: Decoder[A]
  ): Future[Either[RecordedError, A]] = {
    val name = CallName(dependency = dependency, method = method)
    answer(name = name, request = request) match {
      case Left(failure) => Future.failed(failure)
      case Right(call) =>
        call.error match {
          case Some(message) => Future.successful(Left(RecordedError(message)))
          case None =>
            call.response.getOrElse(Json.Null).as[A] match {
              case Right(value) => Future.successful(Right(value))
              case Left(problem) => Future.failed(new UnreadableAnswerException(call = name, detail = problem.message))
            }
        }
    }
  }

  def answer(name: CallName, request: Json): Either[RuntimeException, RecordedCall] = synchronized {
    active match {
      case None => Left(new RecordingClosedException)
      case Some(current) =>
        current.sequence += name
        callMatcher.find(
          recorded = current.run.calls,
          used = current.used.toSet,
          name = name,
          request = request
        ) match {
          case CallMatch.Exact(index) =>
            current.used += index
            Right(current.run.calls(index))
          case CallMatch.SameShape(index) =>
            current.used += index
            current.changed += ChangedCall(recorded = current.run.calls(index), request = request)
            Right(current.run.calls(index))
          case CallMatch.NoMatch =>
            current.unrecorded += name
            Left(new UnrecordedCallException(name))
        }
    }
  }
}
