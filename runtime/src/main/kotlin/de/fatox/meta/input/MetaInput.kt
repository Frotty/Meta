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
import de.fatox.meta.api.extensions.getOrPut

class MetaInput private constructor(val devices: MetaInputDevices, install: (MetaInput) -> Unit) : MetaInputProcessor {
	@JvmOverloads
	constructor(devices: MetaInputDevices = MetaInputDevices()) : this(devices, { MetaControllerListener.install(it) })

	companion object {
		/** Hosts such as TeaVM poll their own gamepads and have no native controller manager. */
		fun withExternalControllers(devices: MetaInputDevices = MetaInputDevices()) = MetaInput(devices) {}
	}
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
		install(this)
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
		val registered = listeners.getOrPut(keycode) { SnapshotArray.with<KeyListener>() }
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
		return routeKey(keycode, down = true, physicalKeyboard = true)
	}

	override fun keyDownSynthetic(keycode: Int): Boolean = routeKey(keycode, down = true)

	override fun keyDownFromController(player: MetaPlayer, keycode: Int): Boolean =
		routeKey(keycode, down = true, controllerPlayer = player)

	override fun keyUp(keycode: Int): Boolean = routeKey(keycode, down = false, physicalKeyboard = true)

	override fun keyUpSynthetic(keycode: Int): Boolean = routeKey(keycode, down = false)

	override fun keyUpFromController(player: MetaPlayer, keycode: Int): Boolean =
		routeKey(keycode, down = false, controllerPlayer = player)

	private fun routeKey(
		keycode: Int,
		down: Boolean,
		controllerPlayer: MetaPlayer? = null,
		physicalKeyboard: Boolean = false,
	): Boolean {
		when (keycode) {
			Input.Keys.CONTROL_LEFT -> isLeftCtrlDown = down
			Input.Keys.CONTROL_RIGHT -> isRightCtrlDown = down
			Input.Keys.SHIFT_LEFT -> isLeftShiftDown = down
			Input.Keys.SHIFT_RIGHT -> isRightShiftDown = down
		}

		if (!down && physicalKeyboard && capturedKeyboardKeys.remove(keycode)) return true
		val owner = exclusiveProcessor
		if (owner != null && owner.acceptsControllerDispatch(controllerPlayer)) {
			if (down) {
				dispatchExclusiveKeyDown(owner, keycode, physicalKeyboard)
			} else {
				cancelKeyRepeats(keycode)
				owner.keyUp(keycode)
			}
			return false
		}
		if ((controllerPlayer == null || controllerPlayer == MetaPlayer.ONE) &&
			transientUiInput?.invoke(keycode, down, controllerPlayer != null) == true
		) {
			if (!down) cancelKeyRepeats(keycode)
			return true
		}
		dispatchKeyListeners(screenKeyListeners, keycode, down)
		dispatchKeyListeners(globalKeyListeners, keycode, down)
		globalProcessors.dispatchAll { it.dispatchKey(keycode, down, controllerPlayer) }
		screenProcessors.dispatchAll { it.dispatchKey(keycode, down, controllerPlayer) }
		return false
	}

	private fun dispatchExclusiveKeyDown(owner: InputProcessor, keycode: Int, physicalKeyboard: Boolean) {
		// A rebind dialog closes inside keyDown. Its release must not confirm or dismiss the screen beneath it.
		// A failed result subscriber can throw after the owner has already released its grab.
		var consumed = true
		try {
			consumed = owner.keyDown(keycode)
		} finally {
			if (consumed && physicalKeyboard && exclusiveProcessor !== owner) capturedKeyboardKeys.add(keycode)
		}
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
		dispatchUntilHandled {
			dispatch(it)
			false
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
