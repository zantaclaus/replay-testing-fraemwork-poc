package sample.agent.task

import com.google.inject.Inject
import com.google.inject.Singleton
import replay.engine.TaskInputMapper
import sample.agent.model.AllocationInput
import sample.agent.model.ItemRequest
import sample.agent.model.TaskState

@Singleton
class AllocationInputMapper @Inject() () extends TaskInputMapper[TaskState, AllocationInput] {

  override def toInput(state: TaskState): AllocationInput =
    AllocationInput(state.items.map { item =>
      ItemRequest(
        workItemId = item.workItemId,
        tenantId = item.tenantId,
        itemCode = item.itemCode,
        requestedUnits = item.requestedUnits
      )
    })
}
