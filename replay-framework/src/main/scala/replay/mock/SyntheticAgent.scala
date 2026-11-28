package replay.mock

import java.util.ServiceLoader
import java.util.SplittableRandom
import replay.model.CallRow
import replay.model.HourId
import replay.model.ReplayError
import replay.model.TaskRow
import replay.model.Verdict
import scala.jdk.CollectionConverters._

// What production would have recorded for one run. The generator also says which scenario it planted
// and which verdict a correct replay must give, so a spec can check the framework against the generator.
final case class SyntheticRun(
    scenario: String,
    expectedVerdict: Verdict,
    taskRows: Vector[TaskRow],
    callRows: Vector[CallRow]
)

// Plays the legacy agent for the stand-in warehouse: it invents an input, and records what the legacy agent
// would have written and called. Register it in META-INF/services/replay.mock.SyntheticAgent.
trait SyntheticAgent {
  def name: String

  def run(runId: String, hour: HourId, random: SplittableRandom, payloadKb: Int): SyntheticRun
}

object SyntheticAgent {

  def find(name: String): Either[ReplayError, SyntheticAgent] =
    ServiceLoader
      .load(classOf[SyntheticAgent])
      .asScala
      .find(_.name == name)
      .toRight(ReplayError.Setup(s"no synthetic agent named '$name' is registered for the stand-in warehouse"))
}
