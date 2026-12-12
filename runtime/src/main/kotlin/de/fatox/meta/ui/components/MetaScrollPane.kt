package de.fatox.meta.ui.components

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.Input
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.utils.FocusListener
import com.badlogic.gdx.scenes.scene2d.utils.Layout
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing

/**
 * A [ScrollPane] with a faster mouse-wheel step, thin scrollbars, a content gutter and soft edges where more
 * content lies outside the viewport. Keyboard and controller focus reveal the target through nested panes.
 * Uses the borderless `meta.scrollPane.flat` style by default; use `MetaSkin.SCROLL_PANE` explicitly when you need
 * a bordered container look.
 */
class MetaScrollPane : ScrollPane {
	private val edgeFade = ScrollEdgeFade()

	constructor(widget: Actor?, style: ScrollPaneStyle) : super(wrapContent(widget), style) {
		configure()
	}

	constructor(widget: Actor?, styleName: String?) : super(wrapContent(widget), MetaSkin.skin(), styleName) {
		configure()
	}

	constructor(widget: Actor?) : super(wrapContent(widget), MetaSkin.skin(), defaultStyleName()) {
		configure()
	}

	override fun getMouseWheelY(): Float = MOUSE_WHEEL_STEP

	override fun clipBegin(x: Float, y: Float, width: Float, height: Float): Boolean {
		edgeFade.clip.set(x, y, width, height)
		return super.clipBegin(x, y, width, height)
	}

	override fun drawChildren(batch: Batch, parentAlpha: Float) = edgeFade.draw(this, batch) {
		super.drawChildren(batch, parentAlpha)
	}

	private fun configure() {
		setScrollbarsOnTop(false)
		setFadeScrollBars(false)
		setOverscroll(false, false)
		setFlickScroll(false)
		// Native text-field traversal (Tab) can move keyboard focus independently of UiControlHelper.
		addListener(object : FocusListener() {
			private val point = Vector2()

			override fun keyboardFocusChanged(event: FocusEvent, actor: Actor, focused: Boolean) {
				if (focused && actor.parent.nearestScrollableMetaScrollPane() === this@MetaScrollPane) {
					actor.scrollIntoView(point)
				}
			}
		})
	}

	// Scene2D's default listener cancels the event before it clamps the offset. Bubble a blocked
	// gesture to the next pane instead, leaving scroll focus on the inner pane for the reverse trip.
	override fun addScrollListener() {
		addListener(object : InputListener() {
			override fun scrolled(
				event: InputEvent,
				x: Float,
				y: Float,
				amountX: Float,
				amountY: Float,
			): Boolean {
				validate()
				val oldX = scrollX
				val oldY = scrollY
				if (amountY != 0f && shiftPressed() && event.target.nearestHorizontallyScrollableMetaScrollPane() != null) {
					if (isScrollX) scrollX = shiftedHorizontalScrollPosition(oldX, maxX, amountY, MOUSE_WHEEL_STEP)
				} else {
					// Preserve ScrollPane's single-axis wheel fallback and native two-axis trackpad gestures.
					if (isScrollY) scrollY = oldY + mouseWheelY * (if (!isScrollX && amountY == 0f) amountX else amountY)
					if (isScrollX) scrollX = oldX + mouseWheelX * (if (!isScrollY && amountX == 0f) amountY else amountX)
				}
				if (oldX == scrollX && oldY == scrollY && parent.nearestScrollableMetaScrollPane() != null) return false
				setScrollbarsVisible(true)
				event.cancel()
				return true
			}
		})
	}

	private fun shiftPressed(): Boolean =
		Gdx.input.isKeyPressed(Input.Keys.SHIFT_LEFT) || Gdx.input.isKeyPressed(Input.Keys.SHIFT_RIGHT)

	private fun Actor?.nearestHorizontallyScrollableMetaScrollPane(): MetaScrollPane? {
		var current = this
		while (current != null) {
			if (current is MetaScrollPane) {
				current.validate()
				if (!current.isScrollingDisabledX && current.maxX > 0f) return current
			}
			current = current.parent
		}
		return null
	}

	private companion object {
		const val MOUSE_WHEEL_STEP = 100f
		const val SCROLLBAR_GUTTER = MetaSpacing.SM

		fun defaultStyleName(): String =
			if (MetaSkin.skin().has(MetaSkin.SCROLL_PANE_FLAT, ScrollPaneStyle::class.java)) {
				MetaSkin.SCROLL_PANE_FLAT
			} else if (MetaSkin.skin().has(MetaSkin.SCROLL_PANE, ScrollPaneStyle::class.java)) {
				MetaSkin.SCROLL_PANE
			} else {
				"list"
			}

		fun wrapContent(widget: Actor?): Actor? {
			if (widget == null) return null
			return Table(MetaSkin.skin()).apply {
				add(widget).grow().padRight(SCROLLBAR_GUTTER)
			}
		}
	}
}

/** Reveals a mounted, visible actor through all enclosing scroll panes, from the inside out. */
fun Actor.scrollIntoView(): Boolean = scrollIntoView(Vector2())

internal fun Actor.scrollIntoView(point: Vector2): Boolean {
	if (stage == null || !ascendantsVisible()) return false
	// A tab switch can mount the destination and receive the next navigation event before its first draw.
	// Bring the path up to date even when the new panel fits without a scroll pane.
	validateAncestors(this)
	var ancestor: Actor? = parent
	while (ancestor != null) {
		if (ancestor is ScrollPane) {
			val content = ancestor.actor
			if (content != null && (ancestor.isScrollX || ancestor.isScrollY) && isDescendantOf(content)) {
				var minX = Float.POSITIVE_INFINITY
				var minY = Float.POSITIVE_INFINITY
				var maxX = Float.NEGATIVE_INFINITY
				var maxY = Float.NEGATIVE_INFINITY
				for (corner in 0..3) {
					localToAscendantCoordinates(content, point.set(
						if (corner and 1 == 0) 0f else width,
						if (corner and 2 == 0) 0f else height,
					))
					minX = minOf(minX, point.x)
					minY = minOf(minY, point.y)
					maxX = maxOf(maxX, point.x)
					maxY = maxOf(maxY, point.y)
				}
				ancestor.revealBounds(minX, minY, maxX, maxY)
			}
		}
		ancestor = ancestor.parent
	}
	return true
}

/** Bounds are in the validated pane's content coordinates. Scene2D measures scrollY from the top. */
internal fun ScrollPane.revealBounds(minX: Float, minY: Float, maxX: Float, maxY: Float) {
	if (isScrollX) scrollX = revealOffset(scrollX, scrollWidth, minX, maxX)
	if (isScrollY) {
		val top = this.maxY + scrollHeight
		scrollY = revealOffset(scrollY, scrollHeight, top - maxY, top - minY)
	}
	if (visualScrollX == scrollX && visualScrollY == scrollY) return
	// updateVisualScroll changes the amounts, but only layout/draw moves the content. The next enclosing pane
	// needs the new position immediately when it converts the same actor's bounds.
	updateVisualScroll()
	invalidate()
	validate()
}

private fun revealOffset(current: Float, viewport: Float, start: Float, end: Float): Float {
	if (viewport <= 0f) return current
	val spare = viewport - (end - start)
	// For an oversized target keep the current portion visible, or bring its nearest end into view.
	if (spare <= 0f) return current.coerceIn(start, maxOf(start, end - viewport))
	// Use the nearest valid offset on either axis. ScrollPane.scrollTo in gdx 1.14.2 reverses the X limits.
	val margin = minOf(ScrollEdgeFade.fadeLength(viewport), spare * 0.5f)
	val lower = end - viewport + margin
	return current.coerceIn(lower, maxOf(lower, start - margin))
}

private fun validateAncestors(actor: Actor?) {
	if (actor == null) return
	validateAncestors(actor.parent)
	(actor as? Layout)?.validate()
}

internal fun Actor?.nearestScrollableMetaScrollPane(): MetaScrollPane? {
	var current = this
	while (current != null) {
		if (current is MetaScrollPane) {
			current.validate()
			val canScrollX = !current.isScrollingDisabledX && current.maxX > 0f
			val canScrollY = !current.isScrollingDisabledY && current.maxY > 0f
			if (canScrollX || canScrollY) return current
		}
		current = current.parent
	}
	return null
}

/** Stage-level ownership avoids child controls and nested panes fighting over enter/exit event ordering. */
internal fun updateMetaScrollFocus(stage: Stage, hitActor: Actor?) {
	val hoveredPane = hitActor.nearestScrollableMetaScrollPane()
	if (hoveredPane != null) {
		if (stage.scrollFocus !== hoveredPane) stage.scrollFocus = hoveredPane
	} else if (stage.scrollFocus is MetaScrollPane) {
		stage.scrollFocus = null
	}
}

internal fun shiftedHorizontalScrollPosition(currentX: Float, maxX: Float, amountY: Float, step: Float = 100f): Float =
	(currentX + amountY * step).coerceIn(0f, maxX.coerceAtLeast(0f))
