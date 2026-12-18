package de.fatox.meta.api.graphics

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.scenes.scene2d.Actor
import de.fatox.meta.graphics.font.FONT_ATLAS_OVERSAMPLE
import de.fatox.meta.graphics.font.MetaFontData
import kotlin.math.roundToInt

/** Font whose logical scaling is unrelated to the resolution of its glyph atlas. */
internal interface PhysicalPixelDensityFont {
	val physicalPixelDensity: Float
}

/**
 * Rounds [value] (in the caller's coordinate space) to the nearest whole physical device pixel.
 *
 * Native glyphs sample one texel per pixel when the origin is on this grid.
 * [physicalPixelsPerUnit] is how many device pixels one unit of the caller's space covers; see [BitmapFont.physicalPixelsPerUnit] and
 * [physicalPixelsPerStageUnit] for the two ways to obtain it. Every text/glyph draw call should snap through this -
 * this is the one canonical implementation other than call sites that can't reuse it (none should exist).
 */
fun snapToPhysicalPixel(value: Float, physicalPixelsPerUnit: Float): Float {
	val ppu = physicalPixelsPerUnit.coerceAtLeast(0.01f)
	return (value * ppu).roundToInt() / ppu
}

// Scene2d can put a parent panel's position in the batch transform. At 125% scale even an
// integer translation can shift text half a device pixel after local coordinates were rounded.
internal fun Batch.snapTextX(x: Float, density: Float): Float = snapTextOrigin(x, density, Matrix4.M03)
internal fun Batch.snapTextY(y: Float, density: Float): Float = snapTextOrigin(y, density, Matrix4.M13)

private fun Batch.snapTextOrigin(value: Float, density: Float, axis: Int): Float {
	val matrix = transformMatrix.`val`
	// A rotated or scaled actor can't preserve one atlas texel per pixel.
	if (matrix[Matrix4.M00] != 1f || matrix[Matrix4.M11] != 1f ||
		matrix[Matrix4.M01] != 0f || matrix[Matrix4.M10] != 0f) return value
	val translation = matrix[axis]
	return snapToPhysicalPixel(value + translation, density) - translation
}

/**
 * The display density used to generate this font, independent of temporary text fitting or atlas scale.
 * Custom providers without explicit density retain the original 2x convention.
 */
fun BitmapFont.physicalPixelsPerUnit(): Float {
	(data as? MetaFontData)?.let { return it.pixelsPerUnit }
	return if (this is PhysicalPixelDensityFont) {
		physicalPixelDensity.coerceAtLeast(0.01f)
	} else {
		((1f / scaleX) / FONT_ATLAS_OVERSAMPLE).coerceAtLeast(0.01f)
	}
}

/** Physical device pixels per stage/UI unit, from the live backbuffer-to-logical-size ratio. */
fun physicalPixelsPerStageUnit(stageWidthInUnits: Float): Float {
	if (stageWidthInUnits <= 0f) return 1f
	val pixels = Gdx.graphics.backBufferWidth
	// Zooming out below 100% is valid. Rounding the ratio up moves glyphs off the pixel grid.
	return if (pixels > 0) pixels / stageWidthInUnits else 1f
}

/**
 * Draws this actor with its position momentarily snapped to the physical pixel grid, then restores the exact
 * original position. For wrapping a vanilla scene2d widget's own `draw()` (`TextField`, `TextArea`, ...) whose
 * internal `BitmapFontCache` positioning can't otherwise be intercepted without reimplementing it. Safe to call
 * every frame: outside of this call, `setPosition` has no observable side effect scene2d's own `draw()` doesn't
 * already redo from scratch (offsets/carets are recalculated from `x`/`y` on every call, not cached across frames).
 */
inline fun Actor.drawPixelSnapped(batch: Batch, parentAlpha: Float, physicalPixelsPerUnit: Float, superDraw: (Batch, Float) -> Unit) {
	val origX = x
	val origY = y
	setPosition(snapToPhysicalPixel(origX, physicalPixelsPerUnit), snapToPhysicalPixel(origY, physicalPixelsPerUnit))
	try {
		superDraw(batch, parentAlpha)
	} finally {
		setPosition(origX, origY)
	}
}
