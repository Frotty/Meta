package de.fatox.meta.input

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.LifecycleListener
import com.badlogic.gdx.controllers.Controller
import com.badlogic.gdx.controllers.ControllerListener
import com.badlogic.gdx.controllers.Controllers
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.IntIntMap
import com.badlogic.gdx.utils.IntSet
import com.badlogic.gdx.utils.ObjectMap
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.extensions.debug
import de.fatox.meta.api.extensions.forEachEntryReentrant
import de.fatox.meta.api.extensions.forEachIntReentrant
import de.fatox.meta.injection.MetaInject.Companion.inject

private val log = MetaLoggerFactory.logger {}

/**
 * Translates controller input into Meta UI actions and assigns each controller to one local player.
 *
 * Controllers are player one until [assignPlayer] says otherwise, preserving the original shared-menu behaviour.
 * Player one still emits ordinary canonical arrow/enter/escape keys. Later players emit private player-tagged keys
 * through the same [MetaInputProcessor], so only their own
 * [de.fatox.meta.ui.UiControlHelper] consumes the action.
 */
object MetaControllerListener : ControllerListener {
	/** Where translated controller events go. */
	var metaInput: MetaInputProcessor? = null
		set(value) {
			if (field === value) return
			field = value
			uiBindings = null
			uiProfiles = null
		}

	private var uiBindings: MetaUiInputBindings? = null
	private var uiProfiles: MetaUiInputProfiles? = null
	private val playerAssignments = ObjectMap<Controller, MetaPlayer>()
	private val axisStates = ObjectMap<Controller, AxisState>()
	// Retain the key chosen on press so rebinding a held button cannot redirect its release.
	private val heldButtons = ObjectMap<Controller, IntIntMap>()
	private val suppressedDownButtons = ObjectMap<Controller, IntSet>()
	private val captureTargets = Array<ButtonCapture>()
	private var registration: Registration? = null

	var deadzone = 0.39f

	private const val NO_KEY = -1

	internal fun install(input: MetaInput) {
		val app = Gdx.app
		if (registration?.app !== app) {
			if (registration != null) clearSession()
			Controllers.addListener(this)
			registration = Registration(app).also { app.addLifecycleListener(it) }
		}
		metaInput = input
	}

	// Controllers.removeListener initializes a manager if there isn't one. libGDX can already have
	// disposed the manager before Meta.dispose, so only unregister directly while the app is live.
	private class Registration(val app: Application) : LifecycleListener {
		override fun pause() = Unit
		override fun resume() = Unit
		override fun dispose() {
			if (registration === this) clearSession()
		}
	}

	internal fun endSession() {
		val current = registration
		clearSession()
		if (current != null && current.app === Gdx.app) {
			current.app.removeLifecycleListener(current)
			Controllers.removeListener(this)
		}
	}

	private fun clearSession() {
		registration = null
		metaInput = null
		// No synthetic releases here. Those can trigger actions on a screen that is being torn down.
		heldButtons.clear()
		suppressedDownButtons.clear()
		axisStates.clear()
		playerAssignments.clear()
		captureTargets.clear()
	}

	/** Assigns [controller] to [player]. Unassigned controllers belong to [MetaPlayer.ONE]. */
	fun assignPlayer(controller: Controller, player: MetaPlayer) {
		val previous = playerOf(controller)
		if (previous == player) return
		if (player == MetaPlayer.ONE) playerAssignments.remove(controller) else playerAssignments.put(controller, player)
		releaseControllerInput(controller)
	}

	/** Returns the explicit assignment, or [MetaPlayer.ONE] for an unassigned controller. */
	fun playerOf(controller: Controller): MetaPlayer = playerAssignments.get(controller) ?: MetaPlayer.ONE

	/** Restores [controller] to the backwards-compatible shared player-one cursor. */
	fun clearPlayerAssignment(controller: Controller) = assignPlayer(controller, MetaPlayer.ONE)

	/** Restores every controller assignment to player one, releasing translated input first. */
	fun clearPlayerAssignments() {
		val controllers = Array<Controller>(playerAssignments.size)
		playerAssignments.forEachEntryReentrant { controller, _ -> controllers.add(controller) }
		for (index in 0 until controllers.size) clearPlayerAssignment(controllers[index])
	}

	/** True while any global or player-scoped raw-button capture is registered. */
	val capturing: Boolean get() = captureTargets.notEmpty()

	/** Whether [player]'s controllers are captured, including by a legacy global capture. */
	fun isCapturing(player: MetaPlayer): Boolean {
		for (index in captureTargets.size - 1 downTo 0) {
			val capturePlayer = captureTargets[index].player
			if (capturePlayer == null || capturePlayer == player) return true
		}
		return false
	}

	/** Captures raw buttons from every controller. This preserves the original rebind-dialog behaviour. */
	fun captureButtons(target: (Controller, Int) -> Unit) = registerCapture(null, target)

	/** Captures raw buttons only from controllers assigned to [player]. Other players keep navigating. */
	fun captureButtons(player: MetaPlayer, target: (Controller, Int) -> Unit) = registerCapture(player, target)

	private fun registerCapture(player: MetaPlayer?, target: (Controller, Int) -> Unit) {
		removeCapture(player, target)
		captureTargets.add(ButtonCapture(player, target))
		suspendPlayerInput(player)
	}

	/** Drops every capture. Outstanding physical releases remain suppressed. */
	fun clearCaptures() {
		captureTargets.clear()
	}

	/** Releases the matching legacy global capture. */
	fun releaseCapture(target: (Controller, Int) -> Unit) {
		removeCapture(null, target)
	}

	/** Releases the matching capture for [player], leaving other players' captures intact. */
	fun releaseCapture(player: MetaPlayer, target: (Controller, Int) -> Unit) {
		removeCapture(player, target)
	}

	private fun removeCapture(player: MetaPlayer?, target: (Controller, Int) -> Unit) {
		for (index in captureTargets.size - 1 downTo 0) {
			val capture = captureTargets[index]
			if (capture.player == player && capture.target === target) captureTargets.removeIndex(index)
		}
	}

	private fun captureFor(controller: Controller): ButtonCapture? {
		val player = playerOf(controller)
		for (index in captureTargets.size - 1 downTo 0) {
			val capture = captureTargets[index]
			if (capture.player == null || capture.player == player) return capture
		}
		return null
	}

	override fun connected(controller: Controller) {
		log.debug { "Controller connected." }
	}

	override fun disconnected(controller: Controller) {
		log.debug { "Controller disconnected." }
		(metaInput as? MetaInput)?.devices?.controllerDisconnected(controller)
		val releasedKeys = IntSet()
		val held = heldButtons.remove(controller)
		if (held != null) {
			val suppressed = suppressedDownButtons.get(controller)
			held.forEachHeldButton { code, key ->
				if (key != NO_KEY && suppressed?.contains(code) != true) releasedKeys.add(key)
			}
		}
		axisStates.remove(controller)?.collectHeldKeys(releasedKeys)
		suppressedDownButtons.remove(controller)
		playerAssignments.remove(controller)
		emitReleasedKeys(releasedKeys)
	}

	override fun buttonDown(controller: Controller, buttonCode: Int): Boolean {
		(metaInput as? MetaInput)?.devices?.controllerUsed(controller)
		val held = heldOf(controller)
		captureFor(controller)?.let { capture ->
			held.put(buttonCode, NO_KEY)
			suppressedPressesOf(controller).add(buttonCode)
			capture.target(controller, buttonCode)
			return true
		}
		if (held.containsKey(buttonCode)) {
			return held.get(buttonCode, NO_KEY) != NO_KEY || suppressedDownButtons.get(controller)?.contains(buttonCode) == true
		}
		val key = keyFor(controller, buttonCode)
		val alreadyDown = key != NO_KEY && anyInputHolds(key)
		held.put(buttonCode, key)
		if (key == NO_KEY) return false
		if (!alreadyDown) emitKeyDown(key, playerOf(controller))
		return true
	}

	override fun buttonUp(controller: Controller, buttonCode: Int): Boolean {
		val held = heldButtons.get(controller)
		val tracked = held?.containsKey(buttonCode) == true
		val heldKey = held?.remove(buttonCode, NO_KEY) ?: NO_KEY
		if (suppressedDownButtons.get(controller)?.remove(buttonCode) == true) return true
		if (captureFor(controller) != null) return true
		val key = if (tracked) heldKey else keyFor(controller, buttonCode)
		if (key == NO_KEY) return false
		if (!anyInputHolds(key)) emitKeyUp(key, playerOf(controller))
		return true
	}

	override fun axisMoved(controller: Controller, axisCode: Int, value: Float): Boolean {
		if (captureFor(controller) != null) return false
		val player = playerOf(controller)
		val bindings = bindingsFor(player)
		if (!bindings.axisNavigationEnabled) return releaseAxisKeys(controller)
		val verticalChanged = checkVertical(controller, bindings)
		if (captureFor(controller) != null || playerOf(controller) != player) return verticalChanged
		if (!bindings.axisNavigationEnabled) return releaseAxisKeys(controller) || verticalChanged
		val horizontalChanged = checkHorizontal(controller, bindings)
		return verticalChanged || horizontalChanged
	}

	/** A disabled stick still owes releases for directions held when its bindings changed. */
	private fun releaseAxisKeys(controller: Controller): Boolean {
		val state = axisStates.remove(controller) ?: return false
		if (state.verticalKey == NO_KEY && state.horizontalKey == NO_KEY) return false
		val releasedKeys = IntSet()
		state.collectHeldKeys(releasedKeys)
		emitReleasedKeys(releasedKeys)
		return true
	}

	private fun checkVertical(controller: Controller, bindings: MetaUiInputBindings): Boolean {
		val value = controller.getAxis(bindings.verticalAxis)
		val action = when {
			value < -deadzone -> MetaUiAction.NAVIGATE_UP
			value > deadzone -> MetaUiAction.NAVIGATE_DOWN
			else -> null
		}
		return updateAxisKey(controller, vertical = true, action)
	}

	private fun checkHorizontal(controller: Controller, bindings: MetaUiInputBindings): Boolean {
		val value = controller.getAxis(bindings.horizontalAxis)
		val action = when {
			value < -deadzone -> MetaUiAction.NAVIGATE_LEFT
			value > deadzone -> MetaUiAction.NAVIGATE_RIGHT
			else -> null
		}
		return updateAxisKey(controller, vertical = false, action)
	}

	private fun updateAxisKey(controller: Controller, vertical: Boolean, action: MetaUiAction?): Boolean {
		val state = axisStateOf(controller)
		val oldKey = if (vertical) state.verticalKey else state.horizontalKey
		val player = playerOf(controller)
		val newKey = if (action == null) NO_KEY else MetaUiControllerKeys.keyFor(player, action, bindingsFor(player))
		if (oldKey == newKey) return false

		if (vertical) state.verticalKey = NO_KEY else state.horizontalKey = NO_KEY
		if (oldKey != NO_KEY && !anyInputHolds(oldKey)) emitKeyUp(oldKey, player)
		if (newKey != NO_KEY) {
			(metaInput as? MetaInput)?.devices?.controllerUsed(controller)
			// The release or device change can open a capture or reassign the controller.
			if (captureFor(controller) != null || axisStates.get(controller) !== state) return true
			val alreadyDown = anyInputHolds(newKey)
			if (vertical) state.verticalKey = newKey else state.horizontalKey = newKey
			if (!alreadyDown) emitKeyDown(newKey, player)
		}
		return true
	}

	/** Releases and suppresses everything held by [player], or by everyone when null. */
	private fun suspendPlayerInput(player: MetaPlayer?) {
		// Key-up dispatch can synchronously open or close another capture.
		val releasedKeys = IntSet()
		heldButtons.forEachEntryReentrant { controller, buttons ->
			if (player == null || playerOf(controller) == player) {
				suppressHeldButtons(controller, buttons, releasedKeys)
			}
		}
		axisStates.forEachEntryReentrant { controller, state ->
			if (player == null || playerOf(controller) == player) {
				state.collectHeldKeys(releasedKeys)
				state.horizontalKey = NO_KEY
				state.verticalKey = NO_KEY
			}
		}
		emitReleasedKeys(releasedKeys)
	}

	/** Releases the keys from the previous assignment; their later physical releases are swallowed. */
	private fun releaseControllerInput(controller: Controller) {
		val releasedKeys = IntSet()
		heldButtons.get(controller)?.let { suppressHeldButtons(controller, it, releasedKeys) }
		axisStates.remove(controller)?.collectHeldKeys(releasedKeys)
		emitReleasedKeys(releasedKeys)
	}

	private fun emitReleasedKeys(releasedKeys: IntSet) {
		releasedKeys.forEachIntReentrant { key -> if (!anyInputHolds(key)) emitKeyUp(key, playerForKey(key)) }
	}

	private fun suppressHeldButtons(controller: Controller, buttons: IntIntMap, releasedKeys: IntSet) {
		val suppressed = suppressedPressesOf(controller)
		buttons.forEachHeldButton { code, key ->
			// A captured press or an already-issued synthetic release owes no further key-up.
			if (suppressed.add(code) && key != NO_KEY) releasedKeys.add(key)
		}
	}

	/** Whether a button or stick on any controller still holds this player-tagged key. */
	private fun anyInputHolds(key: Int): Boolean {
		var held = false
		heldButtons.forEachEntryReentrant { controller, buttons ->
			val suppressed = suppressedDownButtons.get(controller)
			buttons.forEachHeldButton { code, pressedKey ->
				if (pressedKey == key && suppressed?.contains(code) != true) return true
			}
		}
		axisStates.forEachEntryReentrant { _, state ->
			if (state.horizontalKey == key || state.verticalKey == key) held = true
		}
		return held
	}

	private fun bindingsFor(player: MetaPlayer): MetaUiInputBindings {
		if (player == MetaPlayer.ONE) return uiBindings ?: inject<MetaUiInputBindings>().also { uiBindings = it }
		val profiles = uiProfiles ?: inject<MetaUiInputProfiles>().also { uiProfiles = it }
		return profiles[player]
	}

	private fun keyFor(controller: Controller, buttonCode: Int): Int {
		val player = playerOf(controller)
		val bindings = bindingsFor(player)
		val action = bindings.actionForButton(controller, buttonCode) ?: return NO_KEY
		return MetaUiControllerKeys.keyFor(player, action, bindings)
	}

	private fun suppressedPressesOf(controller: Controller): IntSet {
		suppressedDownButtons.get(controller)?.let { return it }
		return IntSet().also { suppressedDownButtons.put(controller, it) }
	}

	private fun heldOf(controller: Controller): IntIntMap {
		heldButtons.get(controller)?.let { return it }
		return IntIntMap().also { heldButtons.put(controller, it) }
	}

	private inline fun IntIntMap.forEachHeldButton(action: (code: Int, key: Int) -> Unit) {
		val entries = IntIntMap.Entries(this)
		while (entries.hasNext()) {
			val entry = entries.next()
			action(entry.key, entry.value)
		}
	}

	private fun axisStateOf(controller: Controller): AxisState {
		axisStates.get(controller)?.let { return it }
		return AxisState().also { axisStates.put(controller, it) }
	}

	private fun playerForKey(keycode: Int): MetaPlayer = MetaUiControllerKeys.playerFor(keycode) ?: MetaPlayer.ONE

	private fun emitKeyDown(keycode: Int, player: MetaPlayer) {
		if (keycode == NO_KEY) return
		metaInput?.keyDownFromController(player, keycode)
	}

	private fun emitKeyUp(keycode: Int, player: MetaPlayer) {
		if (keycode == NO_KEY) return
		metaInput?.keyUpFromController(player, keycode)
	}

	private class AxisState {
		var horizontalKey = NO_KEY
		var verticalKey = NO_KEY

		fun collectHeldKeys(keys: IntSet) {
			if (horizontalKey != NO_KEY) keys.add(horizontalKey)
			if (verticalKey != NO_KEY) keys.add(verticalKey)
		}
	}

	private class ButtonCapture(
		val player: MetaPlayer?,
		val target: (Controller, Int) -> Unit,
	)
}
