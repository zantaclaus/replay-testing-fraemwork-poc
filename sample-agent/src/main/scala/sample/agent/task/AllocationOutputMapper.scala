package sample.agent.task

import com.google.inject.Inject
import com.google.inject.Singleton
import replay.engine.TaskOutputMapper
import sample.agent.model.AllocationOutput
import sample.agent.model.TaskState
import sample.agent.model.WorkItemState

@Singleton
class AllocationOutputMapper @Inject() () extends TaskOutputMapper[TaskState, AllocationOutput] {

  override def applyOutput(state: TaskState, output: AllocationOutput): TaskState = {
    val decisions = output.decisions.map(decision => decision.workItemId -> decision).toMap
    TaskState(state.items.map { item =>
      decisions.get(item.workItemId).fold(item) { decision =>
        item.copy(
          status = decision.status,
          attempts = if (decision.status == WorkItemState.Waiting) item.attempts + 1 else item.attempts,
          allocation = decision.allocation,
          history = item.history ++ decision.event,
          updatedAt = output.decidedAt
        )
      }
    })
  }
}
