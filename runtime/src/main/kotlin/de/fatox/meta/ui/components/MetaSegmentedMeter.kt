package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Widget
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaMotion
import de.fatox.meta.ui.MetaSpacing

/**
 * A non-interactive HUD gauge for charge, health or cooldowns. Bind [fraction] from the owning
 * screen's scope or write it directly in a frame loop. Losses leave a brief trail, gains are instant.
 * Call [snapTo] when reusing the actor for another entity.
 */
class MetaSegmentedMeter(val segments: Int = 10) : Widget() {
	private val quad = MetaQuad()
	val fillColor = MetaColor.ACCENT.cpy()
	val trailColor = MetaColor.WARNING.cpy()
	val trackColor = MetaColor.BORDER.cpy()

	private var start = 0f
	private var elapsed = 0f
	internal var trail = 0f
		private set

	/** Normalized amount. Clamp overshoot and ignore invalid samples. */
	var fraction = 0f
		set(value) {
			if (!value.isFinite()) return
			val next = value.coerceIn(0f, 1f)
			if (next == field) return
			if (next < field && MetaMotion.enabled) {
				// A continuously draining resource must not keep restarting the hold.
				if (trail == field) {
					start = trail
					elapsed = 0f
				}
			} else {
				trail = next
			}
			field = next
		}

	init {
		require(segments > 0) { "A meter needs at least one segment" }
		touchable = Touchable.disabled
	}

	fun snapTo(value: Float) {
		fraction = value
		trail = fraction
	}

	override fun getPrefWidth(): Float = MetaSpacing.LG * segments
	override fun getMinWidth(): Float = 0f
	override fun getPrefHeight(): Float = MetaSpacing.LG

	override fun act(delta: Float) {
		super.act(delta)
		if (trail <= fraction) return
		if (!MetaMotion.enabled) {
			trail = fraction
			return
		}
		if (delta <= 0f || !delta.isFinite()) return
		elapsed += delta
		val t = ((elapsed - MetaMotion.QUICK) / MetaMotion.POP).coerceIn(0f, 1f)
		trail = fraction + (start - fraction) * (1f - t) * (1f - t)
	}

	override fun draw(batch: Batch, parentAlpha: Float) {
		if (width <= 0f || height <= 0f || parentAlpha * color.a <= 0f) return
		val skew = minOf(height * 0.25f, width * 0.1f)
		val span = width - skew
		// Collapse decorative gaps on tight layouts while preserving the amount represented.
		val count = if (span / segments < MetaSpacing.XS) 1 else segments
		val gap = if (count == 1) 0f else MetaSpacing.XXS
		val step = (span + gap) / count
		val cell = step - gap
		val fill = packed(fillColor, parentAlpha)
		val track = packed(trackColor, parentAlpha)
		val loss = packed(trailColor, parentAlpha)
		val tail = if (MetaMotion.enabled) trail else fraction
		for (i in 0 until count) {
			val left = x + step * i
			val filled = (fraction * count - i).coerceIn(0f, 1f) * cell
			val end = (tail * count - i).coerceIn(0f, 1f) * cell
			if (end < cell) quad.draw(batch, left + end, y, cell - end, height, track, skew = skew)
			if (filled < end) quad.draw(batch, left + filled, y, end - filled, height, loss, skew = skew)
			if (filled > 0f) quad.draw(batch, left, y, filled, height, fill, skew = skew)
		}
	}

	private fun packed(tint: Color, alpha: Float) = Color.toFloatBits(
		tint.r * color.r, tint.g * color.g, tint.b * color.b, tint.a * color.a * alpha,
	)
}
