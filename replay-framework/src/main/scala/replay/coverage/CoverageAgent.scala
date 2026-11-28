package replay.coverage

import com.google.inject.Inject
import com.google.inject.Singleton
import java.io.File
import java.nio.file.Path
import replay.adapter.ReplayAdapter
import replay.config.ReplaySettings
import replay.model.ReplayError

// The JaCoCo agent that every replay worker starts with. It records which lines of the adapter's scope were reached.
@Singleton
class CoverageAgent @Inject() (
    replaySettings: ReplaySettings,
    replayAdapter: ReplayAdapter,
    coverageScopeResolver: CoverageScopeResolver
) {

  private val AgentJar = ".*org\\.jacoco\\.agent-[^/\\\\]*-runtime\\.jar".r

  def enabled: Boolean = replaySettings.coverageEnabled

  // Before the session starts: the agent is there, and every scope entry matches a class.
  def check(): Either[ReplayError, Unit] =
    if (enabled) agentJar.flatMap(_ => coverageScopeResolver.resolve(replayAdapter.coverageScope)).map(_ => ())
    else Right(())

  def jvmArguments(destination: Path): Vector[String] =
    agentJar.toOption.filter(_ => enabled).toVector.map { jar =>
      val includes = coverageScopeResolver.agentIncludes(replayAdapter.coverageScope)
      s"-javaagent:$jar=destfile=$destination,includes=$includes,dumponexit=true"
    }

  // The agent jar is a runtime dependency of the framework, so it is on the classpath of every agent module.
  private def agentJar: Either[ReplayError, String] =
    System.getProperty("java.class.path").split(File.pathSeparator).find(AgentJar.matches(_)).toRight(
      ReplayError.Setup(
        "the JaCoCo agent jar is not on the classpath. Add it, or switch coverage off with -Preplay.coverage=false"
      )
    )
}
