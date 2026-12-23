package de.fatox.meta.input

import de.fatox.meta.ui.components.MetaPadFamily

/** What a controller backend can offer beyond libGDX's `Controller`. */
interface MetaGamepad {
	/** The family the hardware reports, or null when only the name can tell. */
	val padFamily: MetaPadFamily?

	/** Runs the heavy (low-frequency) and light (high-frequency) motors at 0 to 1, replacing any running rumble. */
	fun rumble(heavy: Float, light: Float, milliseconds: Int)
}
