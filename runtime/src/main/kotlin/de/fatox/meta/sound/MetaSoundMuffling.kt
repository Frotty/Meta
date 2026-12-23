package de.fatox.meta.sound

import com.badlogic.gdx.math.MathUtils
import kotlin.math.sqrt

/** Dulls positional sounds with distance. Off by default; a game opts in by raising [strength]. */
object MetaSoundMuffling {
	/** 0 leaves every sound natural, 1 applies the full curve. */
	var strength: Float = 0f

	/** Muffling at a distance given as a fraction of the audible range. Nearby sounds stay untouched. */
	internal fun amount(normalizedDistance: Float): Float {
		val t = MathUtils.clamp((normalizedDistance - CLEAR_DISTANCE) / FADE_DISTANCE, 0f, 1f)
		// The square root offsets how little a small share of the muffled signal takes off the treble.
		return MathUtils.clamp(strength, 0f, 1f) * sqrt(t * t * (3f - 2f * t))
	}

	internal fun normalizedDistance(distance2: Float, audibleRange2: Float): Float =
		if (audibleRange2 <= 0f) 0f else sqrt(distance2 / audibleRange2)

	private const val CLEAR_DISTANCE = 0.12f
	private const val FADE_DISTANCE = 0.6f
}
