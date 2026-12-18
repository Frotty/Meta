package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Widget
import com.badlogic.gdx.utils.Disposable
import de.fatox.meta.reactive.FloatSignal
import de.fatox.meta.reactive.Signal
import de.fatox.meta.ui.MetaSpacing

/**
 * Reactive Meta slider over a live color ramp. The ramp is presentation-only; [slider] retains standard Meta focus,
 * keyboard/controller and pointer behavior.
 */
class MetaColorRampSlider(
	min: Float,
	max: Float,
	stepSize: Float,
	private val checkerboard: Boolean = false,
	private val colorAt: (position: Float, out: Color) -> Unit,
) : MetaStack(), Disposable {
	val slider = MetaSlider(min, max, stepSize, showTrack = false)
	val valueSignal: FloatSignal get() = slider.valueSignal
	val committedSignal: FloatSignal get() = slider.committedSignal
	val valueValue: Signal<Float> get() = slider.valueValue
	val committedValue: Signal<Float> get() = slider.committedValue
	private val ramp = MetaColorRamp(checkerboard, colorAt)

	init {
		addItem(ramp)
		addItem(slider)
	}

	override fun draw(batch: Batch, parentAlpha: Float) {
		// Avoid two flushes for a translation alone. Keep actor scale/rotation and the caller's
		// transform setting intact for animated controls.
		if (!isTransform || rotation != 0f || scaleX != 1f || scaleY != 1f) {
			super.draw(batch, parentAlpha)
			return
		}
		isTransform = false
		try {
			super.draw(batch, parentAlpha)
		} finally {
			isTransform = true
		}
	}

	override fun dispose() {
		ramp.dispose()
	}
}

private class MetaColorRamp(
	private val checkerboard: Boolean,
	private val colorAt: (position: Float, out: Color) -> Unit,
) : Widget(), Disposable {
	private val quad = MetaQuad()
	private val sample = Color()
	private var disposed = false

	init {
		touchable = Touchable.disabled
	}

	override fun getPrefHeight(): Float = MetaSpacing.LG

	override fun draw(batch: Batch, parentAlpha: Float) {
		val alpha = color.a * parentAlpha
		if (disposed || alpha <= 0f || width <= 0f || height <= 0f) return
		val h = minOf(MetaSpacing.LG, height)
		val bottom = y + (height - h) * 0.5f
		if (checkerboard) drawCheckerboard(batch, bottom, h, alpha)
		val step = width / SEGMENTS
		var left = sample(0, alpha)
		for (index in 0 until SEGMENTS) {
			val right = sample(index + 1, alpha)
			quad.draw(batch, x + index * step, bottom, step, h, left, right)
			left = right
		}
	}

	private fun sample(index: Int, alpha: Float): Float {
		colorAt(POSITIONS[index], sample)
		return Color.toFloatBits(sample.r, sample.g, sample.b, sample.a * alpha)
	}

	private fun drawCheckerboard(batch: Batch, bottom: Float, h: Float, alpha: Float) {
		val light = Color.toFloatBits(0.72f, 0.72f, 0.72f, alpha)
		val dark = Color.toFloatBits(0.42f, 0.42f, 0.42f, alpha)
		for (row in 0..(h / CHECK_SIZE).toInt()) {
			val dy = row * CHECK_SIZE
			if (dy >= h) break
			for (column in 0..(width / CHECK_SIZE).toInt()) {
				val dx = column * CHECK_SIZE
				if (dx >= width) break
				quad.draw(batch, x + dx, bottom + dy, minOf(width - dx, CHECK_SIZE), minOf(h - dy, CHECK_SIZE),
					if ((row + column) and 1 == 0) light else dark)
			}
		}
	}

	override fun dispose() {
		disposed = true
	}

	private companion object {
		const val SEGMENTS = 24
		const val CHECK_SIZE = 6f
		// The public function type takes boxed Floats. Reuse the same 25 arguments across all frames.
		val POSITIONS = Array(SEGMENTS + 1) { it.toFloat() / SEGMENTS }
	}
}
