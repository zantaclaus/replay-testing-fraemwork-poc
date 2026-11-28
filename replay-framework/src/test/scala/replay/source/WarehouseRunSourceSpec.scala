package replay.source

import java.time.LocalDate
import org.mockito.ArgumentCaptor
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.{eq => equalTo}
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.{inOrder => callOrder}
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AsyncWordSpec
import replay.model.HourId
import replay.model.ReplayError
import replay.repository.WarehouseRepository
import scala.jdk.CollectionConverters._

class WarehouseRunSourceSpec extends AsyncWordSpec with Matchers {

  private val hour = HourId(date = LocalDate.of(2026, 11, 28), hour = 10)

  private final class Fixture {
    val repository: WarehouseRepository = mock(classOf[WarehouseRepository])
    val sink: RowSink = mock(classOf[RowSink])
    doReturn(Right(Vector("r-1", "r-2", "r-3"))).when(repository).runIds(hour)
    doReturn(Right(0L)).when(repository).taskRows(any(), any())(any())
    doReturn(Right(0L)).when(repository).callRows(any(), any())(any())
    doReturn(Right(())).when(sink).batchDone(any())
    val source = new WarehouseRunSource(repository)
  }

  "WarehouseRunSource" should {
    "count the runs of an hour" in {
      new Fixture().source.countRuns(hour).value.map(_ shouldBe Right(3L))
    }

    "fetch the runs of an hour batch by batch, task rows and call rows for the same run ids" in {
      val fixture = new Fixture
      fixture.source.fetchRuns(hour = hour, batchSize = 2, sink = fixture.sink).value.map { fetched =>
        val taskBatches = ArgumentCaptor.forClass(classOf[Vector[String]])
        val callBatches = ArgumentCaptor.forClass(classOf[Vector[String]])
        verify(fixture.repository, times(2)).taskRows(equalTo(hour), taskBatches.capture())(any())
        verify(fixture.repository, times(2)).callRows(equalTo(hour), callBatches.capture())(any())
        val order = callOrder(fixture.sink)
        order.verify(fixture.sink).batchDone(Vector("r-1", "r-2"))
        order.verify(fixture.sink).batchDone(Vector("r-3"))

        taskBatches.getAllValues.asScala.toVector shouldBe Vector(Vector("r-1", "r-2"), Vector("r-3"))
        callBatches.getAllValues.asScala.toVector shouldBe Vector(Vector("r-1", "r-2"), Vector("r-3"))
        fetched shouldBe Right(FetchSummary(runs = 3, queries = 5))
      }
    }

    "fetch named runs in one batch" in {
      val fixture = new Fixture
      fixture.source.fetchRunsById(hour = hour, runIds = Vector("r-9", "r-8"), sink = fixture.sink).value.map {
        fetched =>
          verify(fixture.repository, never()).runIds(any())
          verify(fixture.sink).batchDone(Vector("r-9", "r-8"))
          fetched shouldBe Right(FetchSummary(runs = 2, queries = 2))
      }
    }

    "stop at the first query that fails" in {
      val fixture = new Fixture
      doReturn(Left(ReplayError.Io("a warehouse query failed: timeout"))).when(fixture.repository).taskRows(
        any(),
        any()
      )(
        any()
      )
      fixture.source.fetchRuns(hour = hour, batchSize = 2, sink = fixture.sink).value.map { fetched =>
        verify(fixture.repository, times(1)).taskRows(any(), any())(any())
        verify(fixture.repository, never()).callRows(any(), any())(any())
        verify(fixture.sink, never()).batchDone(any())
        fetched shouldBe Left(ReplayError.Io("a warehouse query failed: timeout"))
      }
    }
  }
}
