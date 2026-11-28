package replay.model

// Exit codes are part of the tool's public interface (N7). Mismatches never change the exit code.
sealed abstract class ExitCode(val code: Int)

object ExitCode {
  case object Ok extends ExitCode(0)
  case object Setup extends ExitCode(10)
  case object Precheck extends ExitCode(11)
  case object Io extends ExitCode(12)
  case object ResumeRefused extends ExitCode(13)
  case object Fatal extends ExitCode(20)
  // No error carries this code. The JVM itself ends with it on Ctrl-C. It is listed here so that every exit code
  // of the tool is in one place.
  case object Interrupted extends ExitCode(130)
}

sealed abstract class ReplayError(val exitCode: ExitCode) {
  def message: String
}

object ReplayError {
  final case class Setup(message: String) extends ReplayError(ExitCode.Setup)
  final case class Precheck(message: String) extends ReplayError(ExitCode.Precheck)
  final case class Io(message: String) extends ReplayError(ExitCode.Io)
  final case class ResumeRefused(message: String) extends ReplayError(ExitCode.ResumeRefused)
  final case class Fatal(message: String) extends ReplayError(ExitCode.Fatal)

  // Not a failure: a caller that has what it needs stops a fetch with this.
  final case class Stopped(message: String) extends ReplayError(ExitCode.Ok)
}
