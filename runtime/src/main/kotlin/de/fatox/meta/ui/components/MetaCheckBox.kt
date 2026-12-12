package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Event
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import com.badlogic.gdx.utils.Align
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.extensions.cursorPointer
import de.fatox.meta.reactive.Signal
import de.fatox.meta.reactive.signal
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaControlSize
import de.fatox.meta.ui.MetaFocusable
import de.fatox.meta.ui.MetaMotion
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaType
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract

/**
 * A simple checkbox using Meta's generated checked/unchecked/hover states. The assetProvider parameter is retained
 * for source compatibility with older call sites; the default visuals no longer require texture assets.
 */
class MetaCheckBox @JvmOverloads constructor(
	@Suppress("UNUSED_PARAMETER")
	assetProvider: AssetProvider? = null,
	initialChecked: Boolean = false,
) : Button(Button.ButtonStyle(MetaSkin.skin().get(MetaSkin.CHECKBOX, Button.ButtonStyle::class.java))), MetaFocusable {
	private val focusStyle = MetaButtonFocusStyle(this, style, MetaSkin::focusedCheckboxStyle)
	private val checkIcon = MetaIcon("ri-check-line", CHECK_ICON_SIZE, MetaColor.TEXT.cpy()).apply {
		touchable = Touchable.disabled
	}
	private var checkIconAttached = false
	var label: MetaLabel? = null
		private set
	val checkedValue: Signal<Boolean> = signal(initialChecked)
	val disabledValue: Signal<Boolean> = signal(isDisabled)
	private val checkedBinding = checkedValue.subscribe { applySignalToButton() }
	private val disabledBinding = disabledValue.subscribe { applyDisabledSignalToButton() }

	init {
		// Signal writes sync back into the widget in [applySignalToButton]; disable programmatic ChangeEvents so
		// that sync (and programmatic setChecked calls) can't fire consumer ChangeListeners or recurse. User clicks
		// still fire their ChangeEvent unconditionally.
		setProgrammaticChangeEvents(false)
		isChecked = initialChecked
		addListener(object : ChangeListener() {
			override fun changed(event: ChangeEvent, actor: Actor) {
				syncSignalsFromButton()
			}
		})
		syncSignalsFromButton()
		syncCheckIcon()
		cursorPointer()
	}

	/** The label and the space beside it share the checkbox's hit area, hover state and single navigation stop. */
	constructor(text: String, initialChecked: Boolean = false, size: Int = MetaType.BODY) : this(null, initialChecked) {
		val caption = MetaLabel(text, size).apply {
			color.set(MetaColor.TEXT)
			setAlignment(Align.left)
			setEllipsis(true)
			touchable = Touchable.disabled
		}
		label = caption
		clearChildren()
		pad(0f)
		add(checkIcon).size(CHECK_ICON_SIZE.toFloat()).pad((BOX_SIZE - CHECK_ICON_SIZE) * 0.5f)
		add(caption).minWidth(0f).growX().padLeft(MetaSpacing.SM)
		checkIcon.isVisible = isChecked
	}

	override fun drawBackground(batch: Batch, parentAlpha: Float, x: Float, y: Float) {
		if (label == null) return super.drawBackground(batch, parentAlpha, x, y)
		val tint = color
		batch.setColor(tint.r, tint.g, tint.b, tint.a * parentAlpha)
		background?.draw(batch, x, y + (height - BOX_SIZE) * 0.5f, BOX_SIZE, BOX_SIZE)
	}

	override fun notify(event: Event, capture: Boolean): Boolean {
		if (!capture && event is InputEvent && event.type == InputEvent.Type.touchDown && event.targetsNestedButton(this)) {
			event.stop()
			return event.isCancelled
		}
		return super.notify(event, capture)
	}

	override fun setMetaFocused(focused: Boolean) {
		focusStyle.setFocused(focused)
	}

	override fun setChecked(isChecked: Boolean) {
		super.setChecked(isChecked)
		syncSignalsFromButton()
	}

	override fun setDisabled(isDisabled: Boolean) {
		super.setDisabled(isDisabled)
		touchable = if (isDisabled) Touchable.disabled else Touchable.enabled
		label?.setColor(if (isDisabled) MetaColor.TEXT_DISABLED else MetaColor.TEXT)
		disabledValue.value = isDisabled
		syncCheckIcon()
	}

	private fun syncSignalsFromButton() {
		if (checkedValue.peek() != isChecked) checkedValue.value = isChecked
	}

	/**
	 * Signal -> widget direction: an external [checkedValue] write updates [isChecked] and the check glyph. No
	 * recursion: setChecked -> [syncSignalsFromButton] sees the states already equal, and programmaticChangeEvents
	 * is off so no consumer ChangeEvent fires.
	 */
	private fun applySignalToButton() {
		val desired = checkedValue.peek()
		if (isChecked != desired) isChecked = desired
		syncCheckIcon()
	}

	private fun applyDisabledSignalToButton() {
		val desired = disabledValue.peek()
		if (isDisabled != desired) setDisabled(desired) else syncCheckIcon()
	}

	private fun syncCheckIcon() {
		if (label != null) {
			// Keep the same cell in the row on both states so toggling never moves the caption.
			if (isChecked && !checkIcon.isVisible) popCheckIcon()
			checkIcon.isVisible = isChecked
		} else if (isChecked != checkIconAttached) {
			clearChildren()
			if (isChecked) {
				add(checkIcon).size(CHECK_ICON_SIZE.toFloat()).center()
				popCheckIcon()
			}
			checkIconAttached = isChecked
			invalidateHierarchy()
		}
		if (isChecked) checkIcon.setColor(if (isDisabled) MetaColor.TEXT_DISABLED else MetaColor.TEXT)
	}

	/** Springs the check glyph in on interactive checks; initial off-stage state renders instantly. */
	private fun popCheckIcon() {
		checkIcon.clearActions()
		if (stage == null || !MetaMotion.enabled) {
			checkIcon.setScale(1f)
			return
		}
		checkIcon.setOrigin(CHECK_ICON_SIZE * 0.5f, CHECK_ICON_SIZE * 0.5f)
		checkIcon.setScale(0.3f)
		checkIcon.addAction(Actions.scaleTo(1f, 1f, MetaMotion.POP, MetaMotion.OVERSHOOT))
	}

	private companion object {
		const val CHECK_ICON_SIZE = 18
		val BOX_SIZE = MetaControlSize.COMPACT.iconTarget
	}
}

@Suppress("FunctionName")
@OptIn(ExperimentalContracts::class)
inline fun MetaCheckBox(
	initialChecked: Boolean = false,
	assetProvider: AssetProvider? = null,
	init: MetaCheckBox.() -> Unit,
): MetaCheckBox {
	contract { callsInPlace(init, InvocationKind.EXACTLY_ONCE) }
	return MetaCheckBox(assetProvider, initialChecked).apply(init)
}
