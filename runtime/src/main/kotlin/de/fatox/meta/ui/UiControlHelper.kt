package de.fatox.meta.ui

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.InputAdapter
import com.badlogic.gdx.InputProcessor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.ui.SelectBox
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.scenes.scene2d.utils.Disableable
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.ObjectMap
import com.badlogic.gdx.utils.Timer
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.ui.UIRenderer
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.input.ControllerKeyProcessor
import de.fatox.meta.input.MetaInput
import de.fatox.meta.input.MetaPlayer
import de.fatox.meta.input.MetaUiAction
import de.fatox.meta.input.MetaUiControllerKeys
import de.fatox.meta.input.MetaUiInputBindings
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.effect
import de.fatox.meta.reactive.signal
import de.fatox.meta.ui.components.MetaSlider
import de.fatox.meta.ui.components.MetaTooltip
import de.fatox.meta.ui.components.scrollIntoView
import de.fatox.meta.ui.windows.MetaDialog
import kotlin.math.sqrt

/**
 * A helper class for keyboard/controller-based navigation over Scene2d UI widgets
 * (Buttons, SelectBoxes, etc.). It sets the currently "selected" widget and can simulate
 * click events on ENTER.
 *
 * This version:
 *  - Removes any highlight rectangle logic (left to your UIRenderer).
 *  - Uses side-based *Euclidean* distance between edges, so that moving in a direction
 *    only considers widgets in that direction, and picks the one with the smallest
 *    true distance from edge-to-edge center.
 */
class UiControlHelper @JvmOverloads constructor(
	/**
	 * Which local player this cursor belongs to. Defaults to [MetaPlayer.ONE], which is what the registered singleton
	 * is and what every existing consumer keeps getting.
	 *
	 * A second cursor is a second instance with its own bindings, scoped with [focusFirstIn] so the two never contend
	 * for an actor:
	 *
	 * ```
	 * val profiles: MetaUiInputProfiles = inject()
	 * val two = MetaPlayer(1)
	 * profiles[two].setKeyboardKeys(MetaUiAction.NAVIGATE_UP, Input.Keys.W)   // ... and the rest
	 * val p2 = UiControlHelper(two, profiles[two])
	 * p2.focusFirstIn(rightCharacterGrid)
	 * ```
	 *
	 * Two things are player one's alone, both because sharing them would be worse than not having them: canonical-key
	 * synthesis (see [synthesizeCanonicalKeyDown]) and the renderer's single focused actor (see [setFocusedActor]).
	 */
	val player: MetaPlayer = MetaPlayer.ONE,
	/**
	 * The bindings this cursor reads. `null` means the registered `MetaUiInputBindings` singleton, which is what
	 * player one wants and what the no-argument constructor gives.
	 *
	 * Passed rather than resolved from a registry on purpose: a helper needs *a* binding set, and where it came from
	 * is not its concern. It also keeps this class from acquiring a new injected dependency, which would have broken
	 * every consumer that stands up a partial graph - Meta's own `UiControlHelperTest` among them.
	 * [de.fatox.meta.input.MetaUiInputProfiles] is the convenient place to keep one per player.
	 */
	private val bindingsOverride: MetaUiInputBindings? = null,
) {
	private val metaInput: MetaInputProcessor by lazyInject()
	private val metaUIRenderer: UIRenderer by lazyInject()

	/** Resolved only when no override was given, so a per-player helper needs nothing in the graph. */
	private val injectedBindings: MetaUiInputBindings by lazyInject()

	private val uiBindings: MetaUiInputBindings get() = bindingsOverride ?: injectedBindings

	private val isPrimary: Boolean get() = player == MetaPlayer.ONE

	/** The actor this cursor most recently focused, tracked only when [isPrimary] is false. */
	private var nonPrimaryFocus: Actor? = null
	private val focusedActorSignal = signal<Actor?>(null) { a, b -> a === b }

	/** The widget currently focused by keyboard/controller navigation, as a reactive value (read it in an effect). */
	val focusedActor: ReactiveValue<Actor?> get() = focusedActorSignal
	private val adjustingSlider: MetaSlider?
		get() = (focusedActorSignal.peek() as? MetaSlider)?.takeIf { it.isAdjusting }

	private val clickPosition = Vector2()
	private val emptySelection = Actor()
	private var selectedActorBacking: Actor = emptySelection
	private var focusedRoot: Group? = null
	private var modalRoot: Group? = null
	private var beforeModal: ModalFocus? = null
	private var dialogCursorOwners = 0
	private var cursorCaughtBeforeDialogs = false
	private var transientControls: TransientControls? = null
	private var transientBackKey = -1
	private var transientBackFromController = false
	private var transientBackTarget: TransientControls? = null
	private var nativeConfirmKey = -1

	private class ModalFocus(var actor: Actor, var root: Group?)

	private class TransientControls(
		val root: Group,
		val modalOwner: Group?,
		val previous: TransientControls?,
		val previousRoot: Group?,
		val previouslySelected: Actor,
		val previouslyActivated: Boolean,
		val useHelperFocus: Boolean,
		val onBack: () -> Unit,
	) {
		var closed = false
	}

	/** True while a popup or detached chooser owns this player's navigation. */
	val hasTransientControls: Boolean
		get() = transientControls?.root?.stage != null
	/**
	 * Whether *any* helper is mid-redispatch of a canonical key.
	 *
	 * Shared rather than per-instance, and that is the whole point. `MetaInput.keyDown` broadcasts to every global
	 * processor, so a redispatch from one cursor reaches all of them: with a per-instance flag, player one confirming
	 * with SPACE synthesized ENTER, player two's helper saw a key its own profile owns, and both players confirmed
	 * from one press. Restricting *who* synthesizes does not help - the synthetic event has to be invisible to every
	 * cursor.
	 *
	 * It stays visible to `KeyListener`s, which is who synthesis is for: a screen-level listener registered on a
	 * canonical keycode still hears a rebound alias.
	 *
	 * Saved and restored rather than set and cleared, so a nested redispatch cannot end the outer one early. GL
	 * thread only, like every other reactive write here.
	 */
	private var synthesizingCanonicalAction: Boolean
		get() = synthesizingDepth > 0
		set(value) {
			synthesizingDepth = if (value) synthesizingDepth + 1 else (synthesizingDepth - 1).coerceAtLeast(0)
		}

	// Whether we are actively controlling UI focus
	var activated: Boolean = true
		set(value) {
			val resuming = value && !field
			field = value
			if (value && canFocus(selectedActor)) {
				setFocusedActor(selectedActor)
				if (resuming) selectedActor.scrollIntoView(tmpVec)
			} else {
				setFocusedActor(null)
			}
		}

	var canMove: Boolean = true

	// The actor that is currently selected/focused
	var selectedActor: Actor
		get() = selectedActorBacking
		set(value) {
			if (!isInsideModal(value)) {
				if (value.enclosingDialog() == null && canFocus(value)) beforeModal?.actor = value
				return
			}
			selectActor(value, focus = true)
		}

	@Deprecated("Read focusedActor (a ReactiveValue) inside an effect instead.")
	fun addFocusListener(listener: (Actor?) -> Unit): () -> Unit {
		// Bridge the old listener API onto the signal: fires immediately with the current value and on each change.
		val handle = effect { listener(focusedActorSignal.value) }
		return handle::dispose
	}

	/**
	 * Only player one drives the renderer's focused actor, which is a single slot: two cursors writing it would
	 * trample each other, and the loser would lose its focus ring rather than merely sharing it.
	 *
	 * A second cursor still restyles what it moves over - it calls [MetaFocus.assign] itself, tracking its own
	 * previous actor - so a `MetaTextButton` under player two's cursor still looks focused. What it does not get is
	 * `DefaultFocusRenderer`'s overlay box, which has nowhere to record whose it is. A cell that draws its own focus
	 * from [focusedActor] is unaffected either way, and that is the recommended shape for a second cursor.
	 *
	 * The gap this leaves: with both cursors on the *same* actor, whichever leaves first restyles it unfocused while
	 * the other is still there. Scoping each cursor to its own group with [focusFirstIn] makes that unreachable.
	 */
	private fun setFocusedActor(actor: Actor?, fromPointer: Boolean = false) {
		if (focusedActorSignal.peek() === actor) return
		// Focus presentation is optional on a renderer. Leaving a slider must still end adjustment.
		adjustingSlider?.endAdjustment()
		if (isPrimary) {
			metaUIRenderer.setFocusedActor(actor)
			if (!fromPointer) MetaTooltip.focusChanged(actor)
		} else {
			nonPrimaryFocus = MetaFocus.assign(nonPrimaryFocus, actor)
		}
		focusedActorSignal.value = actor // notifies any effect observing focusedActor (incl. legacy bridges)
	}

	private fun selectActor(actor: Actor, focus: Boolean, fromPointer: Boolean = false) {
		selectedActorBacking = actor
		if (!activated || !focus) return
		if (canFocus(actor)) {
			setFocusedActor(actor, fromPointer)
			if (!fromPointer) actor.scrollIntoView(tmpVec)
		} else {
			setFocusedActor(null)
		}
	}

	fun focusFirstIn(root: Group, preferred: Actor? = null): Actor? {
		if (!isInsideModal(root)) {
			if (root.enclosingDialog() == null) {
				beforeModal?.let { saved ->
					saved.root = root
					saved.actor = preferred?.takeIf { isNavigable(it) && it.isDescendantOf(root) && it.enclosingDialog() == null }
						?: firstNavigable(root, backgroundOnly = true) ?: emptySelection
				}
			}
			return null
		}
		val first = preferred?.takeIf { isNavigable(it) && it.isDescendantOf(root) } ?: firstNavigable(root)
		focusedRoot = root
		if (first != null) selectedActor = first
		return first
	}

	/** Transfer focus to a newly revealed row without scoping subsequent navigation to just that row. */
	internal fun focusRevealedRow(row: Group) {
		if (!isInsideModal(row)) return
		val control = firstNavigable(row)
		if (control != null) selectedActor = control
		else if (!canFocus(selectedActor)) selectedActor = emptySelection
	}

	// A covered dialog can detach before the one above it. Only the first dialog knows
	// whether gameplay had captured the pointer and only the last one may restore it.
	internal fun acquireDialogCursor() {
		if (dialogCursorOwners == 0) cursorCaughtBeforeDialogs = Gdx.input.isCursorCatched
		dialogCursorOwners++
	}

	internal fun releaseDialogCursor() {
		if (--dialogCursorOwners == 0) Gdx.input.isCursorCatched = cursorCaughtBeforeDialogs
	}

	/** The top backdrop dialog owns navigation even if code behind it requests focus. */
	internal fun setModalFocus(root: Group?, fallback: Group) {
		if (modalRoot === root) return
		if (modalRoot == null && root != null) {
			val previous = selectedActor.takeUnless { it.isDescendantOf(root) } ?: emptySelection
			val previousRoot = focusedRoot?.takeUnless { it.isDescendantOf(root) }
			beforeModal = ModalFocus(previous, previousRoot)
		}
		modalRoot = root
		for (index in MetaUiAction.entries.indices) cancelRepeat(MetaUiAction.entries[index])
		if (root != null) {
			if (!isInsideModal(selectedActor)) selectActor(emptySelection, focus = true)
			return
		}
		val saved = beforeModal ?: return
		beforeModal = null
		focusedRoot = saved.root?.takeIf { it.stage === fallback.stage && it.ascendantsVisible() }
		val previous = saved.actor.takeIf { it.stage === fallback.stage && canFocus(it) }
		if (previous != null && focusedRoot?.let { !previous.isDescendantOf(it) } == true) focusedRoot = null
		selectedActor = previous ?: firstNavigable(focusedRoot ?: fallback, backgroundOnly = true) ?: emptySelection
	}

	private fun isInsideModal(actor: Actor): Boolean {
		val dialog = modalRoot ?: return true
		if (actor === emptySelection || actor.isDescendantOf(dialog)) return true
		val popup = transientControls ?: return false
		return !popup.closed && popup.modalOwner === dialog && actor.isDescendantOf(popup.root)
	}

	private fun ensureModalSelection() {
		val root = modalRoot ?: return
		if (!canFocus(selectedActor) || !isInsideModal(selectedActor)) {
			val popup = transientControls?.takeIf { !it.closed && it.modalOwner === root && it.root.stage != null }
			if (focusFirstIn(popup?.root ?: root) == null) selectedActor = emptySelection
		}
	}

	/** Keeps a stage-attached popup isolated and restores its opener when the popup closes. */
	internal fun focusTransientControls(
		root: Group,
		preferred: Actor? = null,
		useHelperFocus: Boolean = true,
		onBack: () -> Unit,
	): () -> Unit {
		val scope = TransientControls(root, modalRoot, transientControls, focusedRoot, selectedActor, activated, useHelperFocus, onBack)
		transientControls = scope
		if (useHelperFocus) {
			if (focusFirstIn(root, preferred) == null) selectedActor = emptySelection
			if (!activated) activated = true
		} else if (activated) {
			activated = false
		}
		return { closeTransientControls(scope) }
	}

	private fun closeTransientControls(scope: TransientControls) {
		scope.closed = true
		if (transientControls !== scope) return
		var previousScope = scope.previous
		var restoreFrom = scope
		while (previousScope?.closed == true) {
			restoreFrom = previousScope
			previousScope = previousScope.previous
		}
		transientControls = previousScope
		val ownsFocusScope = focusedRoot === scope.root
		if (ownsFocusScope) focusedRoot = restoreFrom.previousRoot
		if (selectedActor.isDescendantOf(scope.root) || ownsFocusScope && selectedActor === emptySelection) {
			val previousActor = restoreFrom.previouslySelected
			if (canFocus(previousActor)) selectedActor = previousActor
			else focusedRoot?.let { focusFirstIn(it) }
		}
		if ((ownsFocusScope || !scope.useHelperFocus) && activated != restoreFrom.previouslyActivated) {
			activated = restoreFrom.previouslyActivated
		}
	}

	private val transientInputHandler: (Int, Boolean, Boolean) -> Boolean = handler@{ keycode, down, controller ->
		// The physical alias already passed through here. Its canonical key is for listeners and native
		// widgets, even if the user's keyboard profile assigns that key to a different action.
		if (!controller && synthesizingCanonicalAction) return@handler false
		if (down) {
			if (keycode == transientBackKey && controller == transientBackFromController) return@handler true
			val controls = transientControls
			if (controls != null && controls.modalOwner !== modalRoot) return@handler false
			val slider = adjustingSlider?.takeIf { canFocus(it) }
			val stage = controls?.root?.stage ?: slider?.stage ?: selectedActor.stage ?: focusedRoot?.stage
				?: return@handler false
			val editing = stage.keyboardFocus is TextField
			if (editing && !controller) return@handler false
			if (!editing && controls == null && slider == null) return@handler false
			val action = if (controller) MetaUiControllerKeys.controllerActionFor(player, keycode, uiBindings)
				else uiBindings.actionForKey(keycode)
			// A native list commits on keyDown. Its release must not re-open the control now behind it.
			if (action == MetaUiAction.CONFIRM && controls?.useHelperFocus == false) {
				if (nativeConfirmKey == -1) nativeConfirmKey = keycode
				return@handler false
			}
			if (action != MetaUiAction.BACK) return@handler false
			if (transientBackKey != -1) return@handler true
			transientBackKey = keycode
			transientBackFromController = controller
			if (editing) {
				stage.keyboardFocus = null
			} else if (slider != null) {
				// Consume the matching release too, so one Back cannot also close the popup or screen.
				slider.handleMetaUiAction(MetaUiAction.BACK)
			} else {
				transientBackTarget = controls
			}
		} else {
			if (keycode == nativeConfirmKey) {
				nativeConfirmKey = -1
				// Consuming the alias release also prevents the usual synthesized keyUp. Cancel any hold
				// listeners started by its canonical keyDown without activating the screen underneath.
				val canonical = uiBindings.canonicalKeyFor(MetaUiAction.CONFIRM)
				if (keycode != canonical) (metaInput as? MetaInput)?.cancelKeyRepeats(canonical)
				return@handler true
			}
			if (keycode != transientBackKey || controller != transientBackFromController) return@handler false
			transientBackKey = -1
			val target = transientBackTarget
			transientBackTarget = null
			if (target != null && target === transientControls) target.onBack()
		}
		true
	}

	/** Keeps controller/keyboard focus anchored to the control most recently used by the pointer. */
	fun focusFromPointer(target: Actor?) {
		if (isPrimary) MetaTooltip.pointerMoved(target)
		var current = target
		while (current != null) {
			if (isNavigable(current)) {
				// Moving a partially visible control on touchDown can lose the click or change a slider value.
				if (isInsideModal(current)) selectActor(current, focus = true, fromPointer = true)
				return
			}
			current = current.parent
		}
	}

	fun clearFocusIfInside(root: Group) {
		val focused = focusedActorSignal.peek()
		if (focused != null && focused.isDescendantOf(root)) setFocusedActor(null)
		if (selectedActor.isDescendantOf(root)) selectActor(emptySelection, focus = false)
		val scopedRoot = focusedRoot
		if (scopedRoot != null && scopedRoot.isDescendantOf(root)) focusedRoot = null
	}

	// We gather potential navigation targets from the parent's hierarchy
	private var targets = Array<Actor>()
	private val repeatTasks = ObjectMap<MetaUiAction, Timer.Task>()

	/**
	 * Held so [dispose] can remove exactly what was registered.
	 *
	 * It was an anonymous argument while this class was only ever the app-lifetime singleton, and that was fine. It
	 * stopped being fine the moment a second cursor became a second instance: a recreated screen would leave its old
	 * helper registered with `MetaInput`, still holding its `focusedRoot`, and that player's keys would reach the dead
	 * helper as well as the live one.
	 */
	private val inputProcessor: InputProcessor = object : InputAdapter(), ControllerKeyProcessor {
		override fun controllerKey(player: MetaPlayer, keycode: Int, down: Boolean) {
			if (player != this@UiControlHelper.player) return
			val action = MetaUiControllerKeys.controllerActionFor(player, keycode, uiBindings) ?: return
			dispatchAction(action, keycode, down)
		}

		override fun keyDown(keycode: Int): Boolean = keyboardKey(keycode, down = true)
		override fun keyUp(keycode: Int): Boolean = keyboardKey(keycode, down = false)

		private fun keyboardKey(keycode: Int, down: Boolean): Boolean {
			if (synthesizingCanonicalAction) return false
			// Older input adapters can also deliver player-tagged controller keys through keyDown/keyUp.
			val action = MetaUiControllerKeys.actionFor(player, keycode)
				?: uiBindings.actionForKey(keycode)
				?: return false
			dispatchAction(action, keycode, down)
			return false
		}

		private fun dispatchAction(action: MetaUiAction, keycode: Int, down: Boolean) {
			if (hasTextEditingFocus()) cancelRepeat(action)
			else if (down) handleActionDown(action, keycode)
			else handleActionUp(action, keycode)
		}
	}

	private var disposed = false

	init {
		metaInput.addGlobalInputProcessor(inputProcessor)
		if (isPrimary) (metaInput as? MetaInput)?.transientUiInput = transientInputHandler
	}

	/**
	 * Unregisters this cursor and drops what it was holding: the input processor, any pending navigation repeat, the
	 * focused actor and the scoped root.
	 *
	 * Never needed for the registered singleton, which lives as long as the app. Required for any helper a screen
	 * constructs - a second player's - because without it the screen's replacement adds another processor beside the
	 * old one and that player's keys drive both.
	 *
	 * Idempotent.
	 */
	fun dispose() {
		if (disposed) return
		disposed = true
		metaInput.removeGlobalInputProcessor(inputProcessor)
		val source = metaInput as? MetaInput
		if (source?.transientUiInput === transientInputHandler) source.transientUiInput = null
		// By action rather than by iterating `repeatTasks`: libGDX's map iterators are cached and the build gate
		// rejects them, and there are six actions.
		for (index in MetaUiAction.entries.indices) cancelRepeat(MetaUiAction.entries[index])
		setFocusedActor(null)
		selectedActorBacking = emptySelection
		focusedRoot = null
		modalRoot = null
		beforeModal = null
		transientControls = null
	}

	private fun handleActionDown(action: MetaUiAction, keycode: Int) {
		if (isNavigationAction(action)) {
			navigate(action)
			scheduleRepeat(action)
		}
		synthesizeCanonicalKeyDown(action, keycode)
	}

	private fun handleActionUp(action: MetaUiAction, keycode: Int) {
		cancelRepeat(action)
		if (action == MetaUiAction.CONFIRM) activateSelectedActor()
		// Secondary cursors and input adapters without the primary Back interceptor.
		if (action == MetaUiAction.BACK) adjustingSlider?.handleMetaUiAction(action)
		synthesizeCanonicalKeyUp(action, keycode)
	}

	/**
	 * Player one only.
	 *
	 * Synthesis exists so a listener registered on a canonical keycode hears every alias bound to that action -
	 * a rebound key, or a pad button `MetaControllerListener` has already turned into a key. Doing it for a second
	 * player would defeat the isolation this class now offers: player two's confirm would arrive at player one's
	 * cursor as ENTER, and both would act.
	 *
	 * The consequence to know about is that a screen-level listener on a canonical key hears player one only. That is
	 * the right default - "back" or "pause" is a property of the screen, not of a player - but it is a decision, not
	 * an accident.
	 */
	private fun synthesizeCanonicalKeyDown(action: MetaUiAction, keycode: Int) {
		if (!isPrimary) return
		val canonicalKey = uiBindings.canonicalKeyFor(action)
		if (keycode == canonicalKey) return
		synthesizingCanonicalAction = true
		try {
			metaInput.keyDownSynthetic(canonicalKey)
		} finally {
			synthesizingCanonicalAction = false
		}
	}

	/** Player one only; see [synthesizeCanonicalKeyDown]. */
	private fun synthesizeCanonicalKeyUp(action: MetaUiAction, keycode: Int) {
		if (!isPrimary) return
		val canonicalKey = uiBindings.canonicalKeyFor(action)
		if (keycode == canonicalKey) return
		synthesizingCanonicalAction = true
		try {
			metaInput.keyUpSynthetic(canonicalKey)
		} finally {
			synthesizingCanonicalAction = false
		}
	}

	private fun scheduleRepeat(action: MetaUiAction) {
		cancelRepeat(action)
		val adjusting = adjustingSlider != null
		val task = object : Timer.Task() {
			override fun run() {
				// While an exclusive grab is active, MetaInput routes keyUp to the grab owner only, so cancelRepeat
				// would never be reached - self-cancel instead of stepping navigation forever behind the grab.
				// A held direction also must not cross from navigating to adjusting or back.
				val modeChanged = adjusting != (adjustingSlider != null)
				if (metaInput.exclusiveProcessor != null || hasTextEditingFocus() || modeChanged) {
					cancel()
					return
				}
				navigate(action)
			}
		}
		repeatTasks.put(action, task)
		Timer.schedule(task, NAV_REPEAT_DELAY_SECONDS, NAV_REPEAT_SECONDS)
	}

	private fun cancelRepeat(action: MetaUiAction) {
		repeatTasks.remove(action)?.cancel()
	}

	/**
	 * Scene2d keyboard focus is authoritative while text is being edited. UI navigation must not reinterpret arrows,
	 * Enter, Escape, or custom-bound typing keys, otherwise the caret edit and controller selection diverge.
	 */
	private fun hasTextEditingFocus(): Boolean {
		val stage = selectedActor.stage ?: focusedRoot?.stage ?: return false
		return stage.keyboardFocus is TextField
	}

	private fun navigate(action: MetaUiAction) {
		if (!activated || !canMove) return
		ensureModalSelection()
		if (canFocus(selectedActor) && (selectedActor as? MetaUiActionHandler)?.handleMetaUiAction(action) == true) return
		selectedActor = findNavigationTarget(action)
	}

	private fun isNavigationAction(action: MetaUiAction): Boolean =
		action == MetaUiAction.NAVIGATE_UP ||
			action == MetaUiAction.NAVIGATE_DOWN ||
			action == MetaUiAction.NAVIGATE_LEFT ||
			action == MetaUiAction.NAVIGATE_RIGHT

	private fun activateSelectedActor() {
		if (activated) ensureModalSelection()
		val actor = selectedActor
		val actorStage = actor.stage ?: return
		if (
			!activated || !canFocus(actor) ||
			Gdx.input.isKeyPressed(Input.Keys.ALT_LEFT) ||
			Gdx.input.isKeyPressed(Input.Keys.CONTROL_LEFT)
		) return

		// A synthetic center click would move a slider to half of its range.
		if (actor is MetaSlider) {
			actor.handleMetaUiAction(MetaUiAction.CONFIRM)
			return
		}

		val localX = actor.width * 0.5f
		val localY = actor.height * 0.5f
		clickPosition.set(localX, localY)
		actor.localToStageCoordinates(clickPosition)

		actor.fire(MetaSelectionEvent().apply {
			button = Input.Buttons.LEFT
			pointer = 0
			stageX = clickPosition.x
			stageY = clickPosition.y
			type = InputEvent.Type.touchDown
			stage = actorStage
		})
		if (actor.stage !== actorStage) return
		actor.fire(MetaSelectionEvent().apply {
			button = Input.Buttons.LEFT
			pointer = 0
			stageX = clickPosition.x
			stageY = clickPosition.y
			type = InputEvent.Type.touchUp
			stage = actorStage
		})
	}

	// --------------------------------------------------------------
	// POTENTIAL TARGETS
	// --------------------------------------------------------------

	private fun findNavigationTarget(action: MetaUiAction): Actor {
		val scopedRoot = selectedActor.enclosingDialog()
			?: focusedRoot?.takeIf { selectedActor.isDescendantOf(it) }
			?: modalRoot
		val scope = navigationScope(scopedRoot)
		if (scope is MetaNavigationScope) {
			val next = nextInDirection(action, collectNavigationTargets(scope, skipNestedScopes = true))
			if (next !== selectedActor || action !in scope.navigationExits) return next
		}
		return nextInDirection(action, collectNavigationTargets(scopedRoot))
	}

	private fun nextInDirection(action: MetaUiAction, candidates: Array<Actor>): Actor = when (action) {
		MetaUiAction.NAVIGATE_UP -> getNextY(candidates, up = true)
		MetaUiAction.NAVIGATE_DOWN -> getNextY(candidates, up = false)
		MetaUiAction.NAVIGATE_LEFT -> getNextX(candidates, left = true)
		MetaUiAction.NAVIGATE_RIGHT -> getNextX(candidates, left = false)
		else -> selectedActor
	}

	private fun collectNavigationTargets(root: Group?, skipNestedScopes: Boolean = false): Array<Actor> {
		targets.clear()
		if (root != null) {
			targetsInGroup(root, skipNestedScopes)
			return targets
		}

		var rootGroup = selectedActor.parent ?: selectedActor as? Group ?: return targets
		while (true) {
			targetsInGroup(rootGroup)
			rootGroup = rootGroup.parent ?: break
		}
		return targets
	}

	private fun navigationScope(scopedRoot: Group?): Group? {
		if (scopedRoot != null && !selectedActor.isDescendantOf(scopedRoot)) return null
		var ancestor = selectedActor.parent
		while (ancestor != null) {
			if (ancestor is MetaNavigationScope) return ancestor
			if (ancestor === scopedRoot) break
			ancestor = ancestor.parent
		}
		return null
	}

	private fun targetsInGroup(group: Group, skipNestedScopes: Boolean = false) {
		for (index in 0 until group.children.size) {
			val actor = group.children[index]
			if (actor.isVisible && !(skipNestedScopes && actor is MetaNavigationScope)) {
				if (actor != selectedActor && isNavigable(actor) && !targets.contains(actor, true)) {
					targets.add(actor)
				} else if (actor is Group) {
					targetsInGroup(actor, skipNestedScopes)
				}
			}
		}
	}

	private fun firstNavigable(group: Group, backgroundOnly: Boolean = false): Actor? {
		for (index in 0 until group.children.size) {
			val actor = group.children[index]
			if (!actor.isVisible || (backgroundOnly && actor is MetaDialog)) continue
			if (isNavigable(actor)) return actor
			if (actor is Group) firstNavigable(actor, backgroundOnly)?.let { return it }
		}
		return null
	}

	private fun canFocus(actor: Actor): Boolean =
		actor.stage != null && actor.ascendantsVisible() &&
			!(actor is Disableable && actor.isDisabled)

	private fun isNavigable(actor: Actor): Boolean {
		if (!canFocus(actor)) return false
		return when (actor) {
			is Button -> !actor.isDisabled
			is SelectBox<*> -> !actor.isDisabled
			is TextField -> !actor.isDisabled
			is MetaFocusable -> true
			else -> false
		}
	}

	private fun Actor.isDescendantOf(root: Group): Boolean {
		var actor: Actor? = this
		while (actor != null) {
			if (actor === root) return true
			actor = actor.parent
		}
		return false
	}

	private fun Actor.enclosingDialog(): MetaDialog? {
		var actor: Actor? = this
		while (actor != null) {
			if (actor is MetaDialog) return actor
			actor = actor.parent
		}
		return null
	}

	// --------------------------------------------------------------
	// NAVIGATION: SIDE-BASED + EUCLIDEAN DISTANCE
	// --------------------------------------------------------------

	/**
	 * Return the next actor to the left or right.
	 *
	 * - If [left] = true, we only consider actors whose RIGHT edge is strictly less than
	 *   this actor's LEFT edge.
	 * - If [left] = false, we only consider actors whose LEFT edge is strictly greater
	 *   than this actor's RIGHT edge.
	 *
	 * Among those filtered, we pick the smallest Euclidean distance between the "side center"
	 * of the current actor and the "opposite side center" of the candidate.
	 */
	private fun getNextX(candidates: Array<Actor>, left: Boolean): Actor {
		// Determine which side is relevant
		val currRight = selectedActor.rightEdgeOnStage()
		val currLeft = selectedActor.leftEdgeOnStage()

		// We'll compute the Euclidian distance from currentActor's "rightEdgeCenter" (or leftEdgeCenter)
		// to candidateActor's "leftEdgeCenter" (or rightEdgeCenter). This runs at repeat rate (5Hz) while a nav
		// key is held, so filtering and edge centers are computed in-place - no intermediate lists or vectors.
		if (left) selectedActor.leftEdgeCenterOnStage(navStart) else selectedActor.rightEdgeCenterOnStage(navStart)

		var best: Actor? = null
		var bestDist = Float.MAX_VALUE

		for (i in 0 until candidates.size) {
			val cand = candidates[i]
			if (cand is Disableable && cand.isDisabled) continue
			if (left) {
				if (cand.rightEdgeOnStage() > currLeft) continue
				cand.rightEdgeCenterOnStage(navEnd)
			} else {
				if (cand.leftEdgeOnStage() < currRight) continue
				cand.leftEdgeCenterOnStage(navEnd)
			}
			val dx = navEnd.x - navStart.x
			val dy = (navEnd.y - navStart.y) * 2f // Y-axis weighted more to prefer straight targets
			val dist = sqrt(dx * dx + dy * dy)

			if (dist < bestDist) {
				bestDist = dist
				best = cand
			}
		}
		return best ?: selectedActor
	}

	/**
	 * Return the next actor up or down.
	 *
	 * - If [up] = true, we only consider actors whose bottom edge is strictly greater than
	 *   this actor's top edge.
	 * - If [up] = false, we only consider actors whose top edge is strictly less than
	 *   this actor's bottom edge.
	 *
	 * Among those filtered, we pick the smallest Euclidean distance between the "topEdgeCenter"
	 * or "bottomEdgeCenter" of the current actor and the corresponding "bottomEdgeCenter" or
	 * "topEdgeCenter" of the candidate.
	 */
	private fun getNextY(candidates: Array<Actor>, up: Boolean): Actor {
		val currTop = selectedActor.topEdgeOnStage()
		val currBottom = selectedActor.bottomEdgeOnStage()

		// See getNextX: filtering and edge centers are computed in-place to avoid per-step allocation.
		if (up) selectedActor.topEdgeCenterOnStage(navStart) else selectedActor.bottomEdgeCenterOnStage(navStart)

		var best: Actor? = null
		var bestDist = Float.MAX_VALUE

		for (i in 0 until candidates.size) {
			val cand = candidates[i]
			if (cand is Disableable && cand.isDisabled) continue
			if (up) {
				if (cand.bottomEdgeOnStage() < currTop) continue
				cand.bottomEdgeCenterOnStage(navEnd)
			} else {
				if (cand.topEdgeOnStage() > currBottom) continue
				cand.topEdgeCenterOnStage(navEnd)
			}
			val dx = (navEnd.x - navStart.x) * 2f // X-axis weighted more to prefer straight targets
			val dy = navEnd.y - navStart.y
			val dist = sqrt(dx * dx + dy * dy)

			if (dist < bestDist) {
				bestDist = dist
				best = cand
			}
		}
		return best ?: selectedActor
	}

	// --------------------------------------------------------------
	// EXTENSION-LIKE HELPERS FOR EDGE POSITIONS
	// --------------------------------------------------------------

	private val tmpVec = Vector2()

	// Reusable endpoints for the navigation distance search (getNextX/getNextY). Separate from tmpVec, which the
	// edge helpers below clobber internally.
	private val navStart = Vector2()
	private val navEnd = Vector2()

	/**
	 * Left edge in stage coordinates.
	 */
	private fun Actor.leftEdgeOnStage(): Float {
		tmpVec.set(0f, 0f)
		localToStageCoordinates(tmpVec)
		return tmpVec.x
	}

	/**
	 * Bottom edge in stage coordinates.
	 */
	private fun Actor.bottomEdgeOnStage(): Float {
		tmpVec.set(0f, 0f)
		localToStageCoordinates(tmpVec)
		return tmpVec.y
	}

	/**
	 * Right edge in stage coordinates (left edge + width).
	 */
	private fun Actor.rightEdgeOnStage(): Float {
		return leftEdgeOnStage() + width
	}

	/**
	 * Top edge in stage coordinates (bottom edge + height).
	 */
	private fun Actor.topEdgeOnStage(): Float {
		return bottomEdgeOnStage() + height
	}

	/**
	 * Center of the right edge in stage coordinates, written into [out] (no allocation).
	 */
	private fun Actor.rightEdgeCenterOnStage(out: Vector2): Vector2 {
		// x = rightEdge, y = vertical center
		return out.set(rightEdgeOnStage(), bottomEdgeOnStage() + height * 0.5f)
	}

	/**
	 * Center of the left edge in stage coordinates, written into [out] (no allocation).
	 */
	private fun Actor.leftEdgeCenterOnStage(out: Vector2): Vector2 {
		return out.set(leftEdgeOnStage(), bottomEdgeOnStage() + height * 0.5f)
	}

	/**
	 * Center of the top edge in stage coordinates, written into [out] (no allocation).
	 */
	private fun Actor.topEdgeCenterOnStage(out: Vector2): Vector2 {
		return out.set(leftEdgeOnStage() + width * 0.5f, topEdgeOnStage())
	}

	/**
	 * Center of the bottom edge in stage coordinates, written into [out] (no allocation).
	 */
	private fun Actor.bottomEdgeCenterOnStage(out: Vector2): Vector2 {
		return out.set(leftEdgeOnStage() + width * 0.5f, bottomEdgeOnStage())
	}

	private companion object {
		const val NAV_REPEAT_DELAY_SECONDS = 0.4f
		const val NAV_REPEAT_SECONDS = 0.2f

		/** Nesting depth of canonical redispatch, across every helper. See [synthesizingCanonicalAction]. */
		private var synthesizingDepth = 0
	}
}
