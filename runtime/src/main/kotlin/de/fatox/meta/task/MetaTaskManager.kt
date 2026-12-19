package de.fatox.meta.task

import com.badlogic.gdx.utils.Array
import de.fatox.meta.reactive.BooleanSignal
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.batch
import de.fatox.meta.reactive.booleanSignal

class MetaTaskManager {
	private val taskHistoryStack = Array<MetaTask>()
	private var currentIndex = -1

	/** Reactive history availability for menus, toolbar buttons, and keyboard action state. */
	val canUndo: ReactiveValue<Boolean>
		field: BooleanSignal = booleanSignal(false)
	val canRedo: ReactiveValue<Boolean>
		field: BooleanSignal = booleanSignal(false)

	// Effects observing a task's model writes must see the matching history, even if a view throws.
	fun runTask(metaTask: MetaTask) = batch {
		metaTask.run()
		if (currentIndex < taskHistoryStack.size - 1) {
			taskHistoryStack.setSize(currentIndex + 1)
		}
		taskHistoryStack.add(metaTask)
		currentIndex = taskHistoryStack.size - 1
		updateAvailability()
	}

	fun undoLastTask() = batch {
		if (taskHistoryStack.size > 0 && currentIndex >= 0) {
			taskHistoryStack[currentIndex].undo()
			currentIndex--
			updateAvailability()
		}
	}

	fun redoNextTask() = batch {
		if (currentIndex < taskHistoryStack.size - 1) {
			val nextIndex = currentIndex + 1
			taskHistoryStack[nextIndex].run()
			currentIndex = nextIndex
			updateAvailability()
		}
	}

	fun reset() = batch {
		taskHistoryStack.clear()
		currentIndex = -1
		updateAvailability()
	}

	private fun updateAvailability() {
		canUndo.booleanValue = currentIndex >= 0
		canRedo.booleanValue = currentIndex < taskHistoryStack.size - 1
	}
}
