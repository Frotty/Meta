package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Slider
import com.badlogic.gdx.scenes.scene2d.utils.BaseDrawable
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import de.fatox.meta.api.extensions.cursorPointer
import de.fatox.meta.input.MetaUiAction
import de.fatox.meta.reactive.FloatEquality
import de.fatox.meta.reactive.FloatSignal
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.Signal
import de.fatox.meta.reactive.batch
import de.fatox.meta.reactive.booleanSignal
import de.fatox.meta.reactive.floatSignal
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.ui.MetaFocusable
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaUiActionHandler
import kotlin.math.abs

/**
 * Confirm toggles adjustment. While adjusting, steps along the slider's axis commit immediately.
 * Back or moving focus elsewhere leaves the current value in place. Pointer drags always work directly.
 */
class MetaSlider(
	min: Float,
	max: Float,
	stepSize: Float,
	private val vertical: Boolean = false,
	showTrack: Boolean = true,
) : Slider(min, max, stepSize, vertical, sliderStyle(vertical, showTrack)), MetaFocusable, MetaUiActionHandler {
	private val normalStyle = SliderStyle(style)
	private val focusedStyle = SliderStyle(style).apply {
		knob = normalStyle.knobOver ?: normalStyle.knob
	}
	private val adjustingStyle = SliderStyle(style).apply {
		knob = normalStyle.knobDown ?: focusedStyle.knob
		knobOver = knob
	}
	private val focusBorder = MetaSkin.skin().optional("meta.field.focusBorder", Drawable::class.java)
	private val adjustingBackground = if (showTrack) {
		MetaSkin.skin().optional("meta.button.primary.focus", Drawable::class.java) ?: focusBorder
	} else focusBorder // Keep the underlying color ramp visible.
	private var focused = false
	private val adjusting = booleanSignal(false)
	/** True while keyboard/controller directions adjust this slider. Read in a prompt bar's entry binding. */
	val adjustingValue: ReactiveValue<Boolean> get() = adjusting
	internal val isAdjusting: Boolean get() = adjusting.peekBoolean()
	val disabledValue = booleanSignal(isDisabled)
	@Suppress("unused")
	private val disabledBinding = disabledValue.subscribe {
		if (isDisabled != disabledValue.peekBoolean()) isDisabled = disabledValue.peekBoolean()
	}

	/** Primitive live value for allocation-sensitive bindings. */
	val valueSignal: FloatSignal = floatSignal(value, EPSILON_EQUALITY)
	/** Primitive committed value for allocation-sensitive bindings. */
	val committedSignal: FloatSignal = floatSignal(value, EPSILON_EQUALITY)
	/** Generic compatibility view. Prefer [valueSignal] for primitive reads and writes. */
	val valueValue: Signal<Float> get() = valueSignal
	/** Generic compatibility view. Prefer [committedSignal] for primitive reads and writes. */
	val committedValue: Signal<Float> get() = committedSignal
	private var pointerGestureActive = false
	private var syncingFromSignal = false
	@Suppress("unused")
	private val valueBinding = valueSignal.subscribe {
		if (syncingFromSignal) return@subscribe
		syncingFromSignal = true
		value = valueSignal.peekFloat()
		val actual = value
		if (abs(valueSignal.peekFloat() - actual) >= EPSILON) valueSignal.floatValue = actual
		if (!pointerGestureActive && !isDragging) committedSignal.floatValue = actual
		syncingFromSignal = false
	}

	init {
		cursorPointer()
		addListener(object : ChangeListener() {
			override fun changed(event: ChangeEvent, actor: Actor) {
				if (!syncingFromSignal) valueSignal.floatValue = value
				if (!pointerGestureActive && !isDragging) committedSignal.floatValue = value
			}
		})
		addListener(object : InputListener() {
			override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int): Boolean {
				if (pointer != 0 || button != 0 || isDisabled) return false
				endAdjustment()
				pointerGestureActive = true
				return true
			}

			override fun touchUp(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int) {
				if (pointer != 0 || !pointerGestureActive) return
				pointerGestureActive = false
				committedSignal.floatValue = value
			}
		})
	}

	override fun setMetaFocused(focused: Boolean) {
		this.focused = focused
		updateStyle()
	}

	override fun sizeChanged() {
		super.sizeChanged()
		// Reserve the same space for the frame in every state, including during pointer input.
		val track = style.background as? InsetTrack ?: return
		val travel = if (isVertical) height - style.knob.minHeight else width - style.knob.minWidth
		val inset = (travel * 0.25f).coerceIn(0f, MetaSpacing.SM)
		if (isVertical) {
			track.topHeight = inset
			track.bottomHeight = inset
		} else {
			track.leftWidth = inset
			track.rightWidth = inset
		}
	}

	override fun draw(batch: Batch, parentAlpha: Float) {
		if (!isDisabled && (focused || isAdjusting)) {
			val frame = if (isAdjusting) adjustingBackground else focusBorder
			batch.setColor(color.r, color.g, color.b, color.a * parentAlpha)
			frame?.draw(batch, x, y, width, height)
		}
		super.draw(batch, parentAlpha)
	}

	override fun setDisabled(disabled: Boolean) {
		super.setDisabled(disabled)
		batch {
			disabledValue.booleanValue = disabled
			if (disabled) endAdjustment()
		}
	}

	override fun setStage(stage: Stage?) {
		if (stage == null) endAdjustment()
		super.setStage(stage)
	}

	internal fun endAdjustment() {
		if (!isAdjusting) return
		adjusting.booleanValue = false
		updateStyle()
	}

	private fun updateStyle() {
		style = when {
			isAdjusting -> adjustingStyle
			focused -> focusedStyle
			else -> normalStyle
		}
	}

	override fun handleMetaUiAction(action: MetaUiAction): Boolean {
		if (isDisabled) return false
		if (action == MetaUiAction.CONFIRM) {
			if (!isDragging) {
				adjusting.booleanValue = !isAdjusting
				updateStyle()
			}
			return true
		}
		if (!isAdjusting) return false
		if (action == MetaUiAction.BACK) {
			endAdjustment()
			return true
		}
		val delta = when {
			!vertical && action == MetaUiAction.NAVIGATE_LEFT -> -stepSize
			!vertical && action == MetaUiAction.NAVIGATE_RIGHT -> stepSize
			vertical && action == MetaUiAction.NAVIGATE_DOWN -> -stepSize
			vertical && action == MetaUiAction.NAVIGATE_UP -> stepSize
			else -> return false
		}
		value += delta
		return true
	}

	/** Scene2D uses the background's insets for thumb travel and pointer mapping, but draws it full size. */
	private class InsetTrack(private val track: Drawable) : BaseDrawable(track) {
		override fun draw(batch: Batch, x: Float, y: Float, width: Float, height: Float) {
			track.draw(batch, x + leftWidth, y + bottomHeight, width - leftWidth - rightWidth, height - topHeight - bottomHeight)
		}
	}

	private companion object {
		const val EPSILON = 0.0001f
		val EPSILON_EQUALITY = FloatEquality { current, next -> abs(current - next) < EPSILON }

		fun sliderStyle(vertical: Boolean, showTrack: Boolean): SliderStyle {
			val skin = MetaSkin.skin()
			val styleName = when {
				vertical && skin.has("default-vertical", SliderStyle::class.java) -> "default-vertical"
				skin.has(MetaSkin.SLIDER_HORIZONTAL, SliderStyle::class.java) -> MetaSkin.SLIDER_HORIZONTAL
				else -> "default-horizontal"
			}
			val resolved = SliderStyle(skin.get(styleName, SliderStyle::class.java))
			val track = resolved.background
			if (!showTrack) {
				// libGDX's Slider dereferences its background while converting pointer position to a value.
				// A transparent drawable preserves that geometry contract without painting over a custom ramp.
				resolved.background = BaseDrawable()
				resolved.disabledBackground = BaseDrawable()
				resolved.knobBefore = null
				resolved.knobAfter = null
				resolved.disabledKnobBefore = null
				resolved.disabledKnobAfter = null
			} else if (track != null && track === skin.optional("meta.slider.track", Drawable::class.java)) {
				resolved.background = InsetTrack(track)
			}
			return resolved
		}
	}
}
