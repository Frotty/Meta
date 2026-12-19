package de.fatox.meta.input

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.InputProcessor
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.IntMap
import com.badlogic.gdx.utils.IntSet
import com.badlogic.gdx.utils.SnapshotArray
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.extensions.forEachEntryReentrant

class MetaInput @JvmOverloads constructor(val devices: MetaInputDevices = MetaInputDevices()) : MetaInputProcessor {
	private val globalKeyListeners = IntMap<SnapshotArray<KeyListener>>()
	private val screenKeyListeners = IntMap<SnapshotArray<KeyListener>>()
	private val globalProcessors = SnapshotArray.with<InputProcessor>()
	private val screenProcessors = SnapshotArray.with<InputProcessor>()
	private val globalScrollListeners = SnapshotArray.with<ScrollListener>()
	private val screenScrollListeners = SnapshotArray.with<ScrollListener>()
	// The primary UI cursor gets first refusal while a popup temporarily owns the stage.
	internal var transientUiInput: ((keycode: Int, down: Boolean, controller: Boolean) -> Boolean)? = null

	// Exclusive input owners as a LIFO stack; the top receives all input. See MetaInputProcessor docs.
	private val exclusiveProcessors = Array<InputProcessor>()
	private val capturedKeyboardKeys = IntSet()
	override var exclusiveProcessor: InputProcessor?
		get() = if (exclusiveProcessors.isEmpty) null else exclusiveProcessors.peek()
		set(value) {
			if (value == null) {
				if (exclusiveProcessors.notEmpty()) exclusiveProcessors.pop()
			} else {
				pushExclusiveProcessor(value)
			}
		}

	override fun pushExclusiveProcessor(processor: InputProcessor) {
		exclusiveProcessors.removeValue(processor, true) // avoid duplicates; (re)push to the top
		exclusiveProcessors.add(processor)
	}

	override fun popExclusiveProcessor(processor: InputProcessor): Boolean =
		exclusiveProcessors.removeValue(processor, true)

	override fun clearExclusiveProcessors() {
		exclusiveProcessors.clear()
	}

	override var isLeftCtrlDown: Boolean = false
		private set
	override var isRightCtrlDown: Boolean = false
		private set
	override var isLeftShiftDown: Boolean = false
		private set
	override var isRightShiftDown: Boolean = false
		private set

	init {
		Gdx.input.inputProcessor = this
		MetaControllerListener.install(this)
	}

	override fun changeScreen() {
		screenKeyListeners.forEachEntryReentrant { _, listeners -> listeners.dispatchAll { it.cancelRepeat() } }
		screenKeyListeners.clear()
		screenProcessors.clear()
		screenScrollListeners.clear()
	}

	override fun addGlobalInputProcessor(inputProcessor: InputProcessor): InputProcessor =
		inputProcessor.also { globalProcessors.add(it) }

	override fun removeGlobalInputProcessor(inputProcessor: InputProcessor): Boolean =
		globalProcessors.removeValue(inputProcessor, true)

	override fun addScreenInputProcessor(inputProcessor: InputProcessor): InputProcessor =
		inputProcessor.also { screenProcessors.add(it) }

	override fun removeScreenInputProcessor(inputProcessor: InputProcessor): Boolean =
		screenProcessors.removeValue(inputProcessor, true)

	override fun addGlobalKeyListener(keycode: Int, millisRequired: Long, keyListener: KeyListener): KeyListener =
		addKeyListener(globalKeyListeners, keycode, millisRequired, keyListener)

	override fun removeGlobalKeyListener(keycode: Int, keyListener: KeyListener): Boolean =
		removeKeyListener(globalKeyListeners, keycode, keyListener)

	override fun addScreenKeyListener(keycode: Int, millisRequired: Long, keyListener: KeyListener): KeyListener =
		addKeyListener(screenKeyListeners, keycode, millisRequired, keyListener)

	private fun addKeyListener(
		listeners: IntMap<SnapshotArray<KeyListener>>,
		keycode: Int,
		millisRequired: Long,
		keyListener: KeyListener,
	): KeyListener {
		val registered = listeners[keycode] ?: SnapshotArray.with<KeyListener>().also { listeners.put(keycode, it) }
		keyListener.requiredLengthMillis = millisRequired
		registered.add(keyListener)
		return keyListener
	}

	override fun removeScreenKeyListener(keycode: Int, keyListener: KeyListener): Boolean =
		removeKeyListener(screenKeyListeners, keycode, keyListener)

	private fun removeKeyListener(
		listeners: IntMap<SnapshotArray<KeyListener>>,
		keycode: Int,
		keyListener: KeyListener,
	): Boolean {
		val registered = listeners[keycode] ?: return false
		if (!registered.removeValue(keyListener, true)) return false
		keyListener.cancelRepeat()
		if (registered.isEmpty) listeners.remove(keycode)
		return true
	}

	override fun addGlobalScrollListener(scrollListener: ScrollListener): ScrollListener =
		scrollListener.also { globalScrollListeners.add(it) }

	override fun removeGlobalScrollListener(scrollListener: ScrollListener): Boolean =
		globalScrollListeners.removeValue(scrollListener, true)

	override fun addScreenScrollListener(scrollListener: ScrollListener): ScrollListener =
		scrollListener.also { screenScrollListeners.add(it) }

	override fun removeScreenScrollListener(scrollListener: ScrollListener): Boolean =
		screenScrollListeners.removeValue(scrollListener, true)

	override fun keyDown(keycode: Int): Boolean {
		devices.keyboardUsed()
		capturedKeyboardKeys.remove(keycode)
		return dispatchKeyDown(keycode, null, physicalKeyboard = true)
	}

	override fun keyDownSynthetic(keycode: Int): Boolean = dispatchKeyDown(keycode, null)

	override fun keyDownFromController(player: MetaPlayer, keycode: Int): Boolean = dispatchKeyDown(keycode, player)

	private fun dispatchKeyDown(keycode: Int, controllerPlayer: MetaPlayer?, physicalKeyboard: Boolean = false): Boolean {
		when (keycode) {
			Input.Keys.CONTROL_LEFT -> isLeftCtrlDown = true
			Input.Keys.CONTROL_RIGHT -> isRightCtrlDown = true
			Input.Keys.SHIFT_LEFT -> isLeftShiftDown = true
			Input.Keys.SHIFT_RIGHT -> isRightShiftDown = true
		}

		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null && exclusiveProcessor.acceptsControllerDispatch(controllerPlayer)) {
			// A rebind dialog closes inside keyDown. Its release must not confirm or dismiss the screen beneath it.
			// A failed result subscriber can throw after the owner has already released its grab.
			var consumed = true
			try {
				consumed = exclusiveProcessor.keyDown(keycode)
			} finally {
				if (consumed && physicalKeyboard && this.exclusiveProcessor !== exclusiveProcessor) {
					capturedKeyboardKeys.add(keycode)
				}
			}
			return false
		}
		if ((controllerPlayer == null || controllerPlayer == MetaPlayer.ONE) &&
			transientUiInput?.invoke(keycode, true, controllerPlayer != null) == true
		) return true
		dispatchKeyListeners(screenKeyListeners, keycode, down = true)
		dispatchKeyListeners(globalKeyListeners, keycode, down = true)
		globalProcessors.dispatchAll { it.dispatchKey(keycode, true, controllerPlayer) }
		screenProcessors.dispatchAll { it.dispatchKey(keycode, true, controllerPlayer) }
		return false
	}

	override fun keyUp(keycode: Int): Boolean = dispatchKeyUp(keycode, null, physicalKeyboard = true)

	override fun keyUpSynthetic(keycode: Int): Boolean = dispatchKeyUp(keycode, null)

	override fun keyUpFromController(player: MetaPlayer, keycode: Int): Boolean = dispatchKeyUp(keycode, player)

	private fun dispatchKeyUp(keycode: Int, controllerPlayer: MetaPlayer?, physicalKeyboard: Boolean = false): Boolean {
		when (keycode) {
			Input.Keys.CONTROL_LEFT -> isLeftCtrlDown = false
			Input.Keys.CONTROL_RIGHT -> isRightCtrlDown = false
			Input.Keys.SHIFT_LEFT -> isLeftShiftDown = false
			Input.Keys.SHIFT_RIGHT -> isRightShiftDown = false
		}

		if (physicalKeyboard && capturedKeyboardKeys.remove(keycode)) return true
		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null && exclusiveProcessor.acceptsControllerDispatch(controllerPlayer)) {
			cancelKeyRepeats(keycode)
			exclusiveProcessor.keyUp(keycode)
			return false
		}
		if ((controllerPlayer == null || controllerPlayer == MetaPlayer.ONE) &&
			transientUiInput?.invoke(keycode, false, controllerPlayer != null) == true
		) {
			cancelKeyRepeats(keycode)
			return true
		}
		dispatchKeyListeners(screenKeyListeners, keycode, down = false)
		dispatchKeyListeners(globalKeyListeners, keycode, down = false)
		globalProcessors.dispatchAll { it.dispatchKey(keycode, false, controllerPlayer) }
		screenProcessors.dispatchAll { it.dispatchKey(keycode, false, controllerPlayer) }
		return false
	}

	private fun dispatchKeyListeners(listeners: IntMap<SnapshotArray<KeyListener>>, keycode: Int, down: Boolean) {
		val registered = listeners[keycode] ?: return
		fun isRegistered(listener: KeyListener) = listeners[keycode] === registered && registered.contains(listener, true)
		registered.dispatchAll { listener ->
			// Setup and teardown can occur inside an earlier callback from the same dispatch snapshot.
			if (!isRegistered(listener)) return@dispatchAll
			if (down) {
				try {
					listener.onDown()
				} finally {
					if (listener.task != null && !isRegistered(listener)) listener.cancelRepeat()
				}
			} else {
				listener.onUp()
			}
		}
	}

	internal fun cancelKeyRepeats(keycode: Int) {
		screenKeyListeners[keycode]?.dispatchAll { it.cancelRepeat() }
		globalKeyListeners[keycode]?.dispatchAll { it.cancelRepeat() }
	}

	override fun keyTyped(character: Char): Boolean {
		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null) {
			exclusiveProcessor.keyTyped(character)
			return false
		}
		globalProcessors.dispatchAll { it.keyTyped(character) }
		screenProcessors.dispatchAll { it.keyTyped(character) }
		return false
	}

	override fun touchDown(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
		devices.keyboardUsed()
		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null) {
			exclusiveProcessor.touchDown(screenX, screenY, pointer, button)
			return true
		}
		dispatchToProcessors { it.touchDown(screenX, screenY, pointer, button) }
		return true
	}

	override fun touchUp(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null) {
			exclusiveProcessor.touchUp(screenX, screenY, pointer, button)
			return false
		}
		return dispatchToProcessors { it.touchUp(screenX, screenY, pointer, button) }
	}

	override fun touchCancelled(screenX: Int, screenY: Int, pointer: Int, button: Int): Boolean {
		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null) {
			return exclusiveProcessor.touchCancelled(screenX, screenY, pointer, button)
		}
		return dispatchToProcessors { it.touchCancelled(screenX, screenY, pointer, button) }
	}

	override fun touchDragged(screenX: Int, screenY: Int, pointer: Int): Boolean {
		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null) {
			exclusiveProcessor.touchDragged(screenX, screenY, pointer)
			return false
		}
		dispatchToProcessors { it.touchDragged(screenX, screenY, pointer) }
		return true
	}

	override fun mouseMoved(screenX: Int, screenY: Int): Boolean {
		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null) {
			exclusiveProcessor.mouseMoved(screenX, screenY)
			return false
		}
		return dispatchToProcessors { it.mouseMoved(screenX, screenY) }
	}

	override fun scrolled(amountX: Float, amountY: Float): Boolean {
		if (amountX != 0f || amountY != 0f) devices.keyboardUsed()
		val exclusiveProcessor = exclusiveProcessor
		if (exclusiveProcessor != null) {
			exclusiveProcessor.scrolled(amountX, amountY)
			return true
		}
		globalScrollListeners.dispatchAll { it.onScroll() }
		screenScrollListeners.dispatchAll { it.onScroll() }
		dispatchToProcessors { it.scrolled(amountX, amountY) }
		return true
	}

	private inline fun dispatchToProcessors(dispatch: (InputProcessor) -> Boolean): Boolean =
		globalProcessors.dispatchUntilHandled(dispatch) || screenProcessors.dispatchUntilHandled(dispatch)

	private inline fun <T> SnapshotArray<T>.dispatchAll(dispatch: (T) -> Unit) {
		val snapshot = begin()
		val count = size
		try {
			for (i in 0 until count) dispatch(snapshot[i])
		} finally {
			end()
		}
	}

	private inline fun <T> SnapshotArray<T>.dispatchUntilHandled(dispatch: (T) -> Boolean): Boolean {
		val snapshot = begin()
		val count = size
		return try {
			for (i in 0 until count) if (dispatch(snapshot[i])) return true
			false
		} finally {
			end()
		}
	}
}
