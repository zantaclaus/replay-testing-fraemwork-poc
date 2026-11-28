package replay.cli

import java.nio.file.Files
import java.util.logging.Handler
import java.util.logging.LogRecord
import java.util.logging.Logger
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.{atLeast => atLeastTimes}
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import replay.TestSettings
import replay.mock.SyntheticRunSource
import replay.model.HourId
import replay.model.ReplayError
import scala.jdk.CollectionConverters._
import scala.util.Using

// Probes one made-up hour of the fixture agent on the stand-in warehouse, which answers at once in a spec.
class ReplayProbeCommandSpec extends AnyWordSpec with Matchers {

  // "size     60      0.0 s for 36 runs ...": the batch size, then the runs of the batch that was timed.
  private val SizeLine = """size\s+(\S+)\s+\S+ s for (\S+) runs.*""".r

  private val dataRoot = Files.createTempDirectory("replay-probe-command-spec")
  private val reportRoot = Files.createTempDirectory("replay-probe-command-spec-reports")
  private val hour = HourId.parse("2026112722").toOption.get
  private val runs = SyntheticRunSource.runsIn(
    hour = hour,
    replaySettings = TestSettings.load(Map("mock.runsPerHour" -> "60"))
  )
  private val roots = Seq(
    "--agent=fixture",
    s"--dataRoot=$dataRoot",
    s"--reportRoot=$reportRoot",
    "--mock.runsPerHour=60",
    "--mock.payloadKb=1"
  )

  private case class Probed(
      ended: Either[ReplayError, Unit],
      said: Vector[String]
  )

  // The probe keeps nothing: what it measured is only in what it logs.
  private def probe(options: Seq[String]): Probed = {
    val logger = Logger.getLogger(classOf[ReplayProbeCommand].getName)
    val handler = mock(classOf[Handler])
    logger.addHandler(handler)
    val ended =
      try Bootstrap.run(arguments = roots ++ options, command = classOf[ReplayProbeCommand])
      finally logger.removeHandler(handler)
    val records = ArgumentCaptor.forClass(classOf[LogRecord])
    verify(handler, atLeastTimes(0)).publish(records.capture())
    Probed(ended = ended, said = records.getAllValues.asScala.toVector.map(_.getMessage))
  }

  private def timed(said: Vector[String]): Vector[(Int, Int)] =
    said.collect { case SizeLine(size, batch) => size.filter(_.isDigit).toInt -> batch.filter(_.isDigit).toInt }

  "ReplayProbeCommand" should {
    "time the second batch of every size, and keep none of the rows it reads" in {
      val probed = probe(Seq(s"--hour=${hour.key}", "--batchSizes=5, 10"))

      probed.ended shouldBe Right(())
      probed.said.head shouldBe s"probe       hour ${hour.key} · one stream · batch 2 of every size is timed"
      timed(probed.said) shouldBe Vector(5 -> 5, 10 -> 10)
      Using.resource(Files.walk(dataRoot))(_.iterator().asScala.filter(Files.isRegularFile(_)).toVector) shouldBe
        Vector.empty
    }

    "time the batch that is there when the hour has fewer runs than two batches of a size" in {
      runs should (be > 60 and be < 120)

      val probed = probe(Seq(s"--hour=${hour.key}", "--batchSizes=60,1000"))

      probed.ended shouldBe Right(())
      timed(probed.said) shouldBe Vector(60 -> (runs - 60), 1000 -> runs)
      probed.said.last should startWith("advice      ")
    }

    "probe five sizes from 250 to 5,000 when none is given, and say when they cannot tell what a run costs" in {
      val probed = probe(Seq(s"--hour=${hour.key}"))

      probed.ended shouldBe Right(())
      timed(probed.said) shouldBe Vector(250, 500, 1000, 2000, 5000).map(_ -> runs)
      probed.said.last shouldBe "model       not enough different batch sizes to fit a model"
    }

    "hand back the error of the warehouse" in {
      val probed = probe(Seq(s"--hour=${hour.key}", "--batchSizes=5", "--mock.sourceModel.maxConcurrentQueries=0"))

      probed.ended shouldBe Left(
        ReplayError.Io("stand-in warehouse refused the query: 1 concurrent queries, the cap is 0")
      )
    }

    "refuse to start without an hour that it can read" in {
      probe(Seq.empty).ended shouldBe Left(ReplayError.Setup("missing option -Preplay.hour=..."))
      probe(Seq("--hour=22")).ended shouldBe Left(ReplayError.Setup("'22' is not an hour (expected yyyyMMddHH)"))
    }

    "refuse batch sizes that are not positive numbers" in {
      Seq("10,many", "0", "250,-500", ",").map { sizes =>
        probe(Seq(s"--hour=${hour.key}", s"--batchSizes=$sizes")).ended
      } shouldBe Seq.fill(4)(
        Left(ReplayError.Setup("batchSizes must be a list of positive numbers, for example 250,500,1000"))
      )
    }
  }
}
