package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import de.fatox.meta.ui.MetaSkin

/** A tinted or graded parallelogram in the current UI batch, including its transform, clip and shader. */
internal class MetaQuad {
	// Keep the drawable. Its region is replaced when the skin atlas is rebuilt.
	private val white = MetaSkin.skin().getDrawable(MetaSkin.COLOR_FILL)
	private val vertices = FloatArray(20)

	fun draw(
		batch: Batch, x: Float, y: Float, width: Float, height: Float,
		left: Float, right: Float = left, skew: Float = 0f,
	) {
		// Custom skins may supply a plain drawable without access to its texture.
		if (white !is TextureRegionDrawable) {
			val previous = batch.packedColor
			batch.packedColor = left
			white.draw(batch, x, y, width, height)
			batch.packedColor = previous
			return
		}
		val region = white.region
		val u = (region.u + region.u2) * 0.5f
		val v = (region.v + region.v2) * 0.5f
		vertex(0, x, y, left, u, v)
		vertex(5, x + skew, y + height, left, u, v)
		vertex(10, x + width + skew, y + height, right, u, v)
		vertex(15, x + width, y, right, u, v)
		batch.draw(region.texture, vertices, 0, vertices.size)
	}

	private fun vertex(index: Int, x: Float, y: Float, packed: Float, u: Float, v: Float) {
		vertices[index] = x
		vertices[index + 1] = y
		vertices[index + 2] = packed
		vertices[index + 3] = u
		vertices[index + 4] = v
	}
}
