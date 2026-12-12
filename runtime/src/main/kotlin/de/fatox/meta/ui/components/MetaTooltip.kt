package de.fatox.meta.ui.components

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.utils.Disableable
import com.badlogic.gdx.utils.Align
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaType
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min

object MetaTooltip {
	private data class AttachedTooltip(val attachment: Attachment, val listener: InputListener)
	internal data class TextWidth(val width: Float, val wrap: Boolean)
	private enum class Source { POINTER, NAVIGATION, HIDING }

	private val attachments = WeakHashMap<Actor, AttachedTooltip>()
	private var active: Attachment? = null

	private const val DEFAULT_SHOW_DELAY_SECONDS = 0f
	private const val FOCUS_DELAY_SECONDS = 0.6f
	private const val DEFAULT_HIDE_DELAY_SECONDS = 0.04f
	private const val DEFAULT_MAX_WIDTH = 280f

	private class Attachment(
		target: Actor,
		text: String,
	) {
		private val target = WeakReference(target)
		private val targetMin = Vector2()
		private val targetMax = Vector2()
		private val pointerPosition = Vector2()
		private var align = Align.center
		private var showDelaySeconds = DEFAULT_SHOW_DELAY_SECONDS
		private var hideDelaySeconds = DEFAULT_HIDE_DELAY_SECONDS
		private var remaining = 0f
		var source = Source.POINTER
			private set
		private val label = MetaLabel(text, MetaType.CAPTION, MetaColor.TEXT)
		// Only the current hint is mounted. Its stage clock owns the delay, so removing the hint also
		// cancels pending work, including when a stage is cleared without a pointer exit.
		private val tooltip = object : MetaTable() {
			init {
				background = MetaSkin.skin().getDrawable("meta.tooltip")
				touchable = Touchable.disabled
				isVisible = false
			}

			override fun act(delta: Float) {
				super.act(delta)
				if (active !== this@Attachment || remaining <= 0f) return
				remaining -= delta
				if (remaining <= 0f) {
					if (source == Source.HIDING) hideNow()
					else if (maintainVisibility()) isVisible = true
				}
			}

			override fun setStage(stage: Stage?) {
				super.setStage(stage)
				if (stage == null) {
					isVisible = false
					if (active === this@Attachment) active = null
				}
			}
		}
		private val labelCell = tooltip.add(label).pad(MetaSpacing.SM)

		fun configure(
			text: String,
			align: Int,
			showDelaySeconds: Float,
			hideDelaySeconds: Float,
			maxWidth: Float,
		) {
			label.setText(text)
			this.align = align
			this.showDelaySeconds = showDelaySeconds
			this.hideDelaySeconds = hideDelaySeconds
			label.setWrap(false)
			label.setAlignment(Align.center)
			label.width = 0f
			label.invalidateHierarchy()

			val textWidth = resolveTextWidth(label.prefWidth, maxWidth)
			label.setWrap(textWidth.wrap)
			label.setAlignment(if (textWidth.wrap) Align.left else Align.center)
			label.width = textWidth.width
			labelCell.width(textWidth.width)
			labelCell.align(if (textWidth.wrap) Align.left else Align.center)
			tooltip.pack()
		}

		fun requestShow(source: Source) {
			if (active === this && this.source == source) return
			if (active !== this) active?.hideNow()
			val actor = target.get() ?: return
			val stage = actor.stage ?: return
			if (!canShow(actor)) return
			active = this
			this.source = source
			remaining = when {
				tooltip.isVisible -> 0f
				source == Source.NAVIGATION -> max(showDelaySeconds, FOCUS_DELAY_SECONDS)
				else -> showDelaySeconds
			}
			if (tooltip.stage !== stage) stage.addActor(tooltip)
			tooltip.isVisible = remaining <= 0f
			if (tooltip.isVisible) positionTooltip(stage)
		}

		fun pointerExited() {
			if (active !== this || source != Source.POINTER) return
			if (hideDelaySeconds <= 0f || !tooltip.isVisible) hideNow()
			else {
				source = Source.HIDING
				remaining = hideDelaySeconds
			}
		}

		fun hideNow() {
			tooltip.remove()
			tooltip.isVisible = false
		}

		private fun canShow(actor: Actor) = actor.ascendantsVisible() && !(actor is Disableable && actor.isDisabled)

		/** Keeps a shown tooltip honest when its target is moved, detached, or replaced without an exit event. */
		fun maintainVisibility(): Boolean {
			val target = target.get()
			val stage = target?.stage
			if (stage == null || tooltip.stage !== stage || !canShow(target) ||
				source == Source.POINTER && !isPointerOverTarget(target, stage)) {
				hideNow()
				return false
			}
			positionTooltip(stage)
			if (tooltip.parent.children.peek() !== tooltip) tooltip.toFront()
			return true
		}

		private fun isPointerOverTarget(target: Actor, stage: Stage): Boolean {
			pointerPosition.set(Gdx.input.x.toFloat(), Gdx.input.y.toFloat())
			stage.screenToStageCoordinates(pointerPosition)
			target.stageToLocalCoordinates(pointerPosition)
			return pointerPosition.x >= 0f && pointerPosition.x <= target.width &&
				pointerPosition.y >= 0f && pointerPosition.y <= target.height
		}

		private fun positionTooltip(stage: Stage) {
			val target = target.get() ?: return
			target.localToStageCoordinates(targetMin.set(0f, 0f))
			target.localToStageCoordinates(targetMax.set(target.width, target.height))
			val left = min(targetMin.x, targetMax.x)
			val right = max(targetMin.x, targetMax.x)
			val bottom = min(targetMin.y, targetMax.y)
			val top = max(targetMin.y, targetMax.y)
			val targetCenterX = (left + right) * 0.5f
			val targetCenterY = (bottom + top) * 0.5f
			val gap = MetaSpacing.SM

			var x = targetCenterX - tooltip.width * 0.5f
			var y = top + gap

			when {
				align and Align.right != 0 && right + gap + tooltip.width <= stage.width - MetaSpacing.XS -> {
					x = right + gap
					y = targetCenterY - tooltip.height * 0.5f
				}
				align and Align.left != 0 && left - gap - tooltip.width >= MetaSpacing.XS -> {
					x = left - gap - tooltip.width
					y = targetCenterY - tooltip.height * 0.5f
				}
				top + gap + tooltip.height <= stage.height - MetaSpacing.XS -> {
					x = targetCenterX - tooltip.width * 0.5f
					y = top + gap
				}
				bottom - gap - tooltip.height >= MetaSpacing.XS -> {
					x = targetCenterX - tooltip.width * 0.5f
					y = bottom - gap - tooltip.height
				}
				right + gap + tooltip.width <= stage.width - MetaSpacing.XS -> {
					x = right + gap
					y = targetCenterY - tooltip.height * 0.5f
				}
				left - gap - tooltip.width >= MetaSpacing.XS -> {
					x = left - gap - tooltip.width
					y = targetCenterY - tooltip.height * 0.5f
				}
			}

			x = min(x, stage.width - tooltip.width - MetaSpacing.XS)
			y = min(y, stage.height - tooltip.height - MetaSpacing.XS)
			x = max(MetaSpacing.XS, x)
			y = max(MetaSpacing.XS, y)
			tooltip.setPosition(x, y)
		}

		fun configuredText(): String = label.text.toString()
		fun isVisible(): Boolean = tooltip.isVisible && tooltip.stage != null
	}

	fun attach(
		target: Actor?,
		text: String,
		align: Int = Align.center,
		showDelaySeconds: Float = DEFAULT_SHOW_DELAY_SECONDS,
		hideDelaySeconds: Float = DEFAULT_HIDE_DELAY_SECONDS,
		maxWidth: Float = DEFAULT_MAX_WIDTH,
	) {
		if (target == null) return
		val existing = attachments[target]
		if (existing != null) {
			existing.attachment.configure(text, align, showDelaySeconds, hideDelaySeconds, maxWidth)
			return
		}

		val attachment = Attachment(target, text)
		attachment.configure(text, align, showDelaySeconds, hideDelaySeconds, maxWidth)
		val listener = object : InputListener() {
			override fun enter(event: InputEvent, x: Float, y: Float, pointer: Int, fromActor: Actor?) {
				// Reflow under a stationary mouse can synthesize enter/exit. Real motion is handled by pointerMoved.
				if (pointer != -1 || active?.source == Source.NAVIGATION) return
				if (nearest(event.target) === attachment) attachment.requestShow(Source.POINTER)
			}

			override fun exit(event: InputEvent, x: Float, y: Float, pointer: Int, toActor: Actor?) {
				if (pointer != -1 || active?.source == Source.NAVIGATION) return
				val currentTarget = event.listenerActor
				if (toActor != null && (toActor === currentTarget || toActor.isDescendantOf(currentTarget))) return
				attachment.pointerExited()
				nearest(toActor)?.requestShow(Source.POINTER)
			}
		}
		target.addListener(listener)
		attachments[target] = AttachedTooltip(attachment, listener)
	}

	fun remove(target: Actor?) {
		if (target == null) return
		val attached = attachments.remove(target) ?: return
		attached.attachment.hideNow()
		target.removeListener(attached.listener)
	}

	// Kept as a convenience alias for existing Meta consumers.
	fun removeTooltip(target: Actor) = remove(target)

	private fun Actor.isDescendantOf(target: Actor): Boolean {
		var current: Actor? = this
		while (current != null) {
			if (current === target) return true
			current = current.parent
		}
		return false
	}

	private fun nearest(actor: Actor?): Attachment? {
		var current = actor
		while (current != null) {
			attachments[current]?.let { return it.attachment }
			current = current.parent
		}
		return null
	}

	internal fun focusChanged(actor: Actor?) {
		nearest(actor)?.requestShow(Source.NAVIGATION) ?: active?.hideNow()
	}

	internal fun pointerMoved(actor: Actor?) {
		val next = nearest(actor)
		if (next != null) next.requestShow(Source.POINTER)
		else if (active?.source == Source.NAVIGATION) active?.hideNow()
		else active?.pointerExited()
	}

	internal fun bringVisibleToFront() {
		active?.maintainVisibility()
	}

	internal fun resolveTextWidth(contentWidth: Float, maxWidth: Float): TextWidth {
		if (maxWidth <= 0f || contentWidth <= maxWidth) return TextWidth(contentWidth, false)
		return TextWidth(maxWidth, true)
	}

	internal fun isAttached(target: Actor): Boolean = attachments.containsKey(target)
	internal fun configuredText(target: Actor): String? = attachments[target]?.attachment?.configuredText()
	internal fun isVisible(target: Actor): Boolean = attachments[target]?.attachment?.isVisible() == true
}
