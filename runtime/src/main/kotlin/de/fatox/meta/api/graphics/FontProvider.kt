package de.fatox.meta.api.graphics

import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.TextureRegion
import de.fatox.meta.ui.MetaInputGlyphFaces
import de.fatox.meta.ui.components.MetaInputGlyph

interface FontProvider {
	/** Nominal cell size of a pre-baked Kenney prompt atlas, or zero for native pixel-sized glyphs. */
	val promptCellPixels: Int get() = 0

	/** Borrowed until the next call. Hosts without FreeType can supply their own pre-baked regions. */
	fun promptGlyph(glyph: MetaInputGlyph, cellPixels: Int): TextureRegion? =
		MetaInputGlyphFaces.region(glyph.set, glyph.name, cellPixels)


	fun getFont(size: Int, type: FontType): BitmapFont

	fun write(x: Float, y: Float, text: String, size: Int, type: FontType)

	/**
	 * Monotonic counter, incremented every time the cached fonts are rebuilt (e.g. after a UI-scale change).
	 * Widgets that keep a font while off-stage (cached windows) compare against this to detect a stale font and
	 * re-fetch on re-show. Default (for custom providers that never rebuild): constant 0.
	 */
	val fontGeneration: Int get() = 0

	/**
	 * Opens the configured faces without touching the GL thread, so the files are parsed before anything draws.
	 *
	 * Called by [de.fatox.meta.api.SplashScreen] on its preparation worker. Implementations must not create
	 * textures here: reading and parsing the face is the part that can move off the GL thread; rasterizing and
	 * uploading is not. Optional: the default does nothing, and a provider that ignores it simply opens faces on
	 * first use as before.
	 */
	fun prepareFaces() {}

	/**
	 * Disposes fonts orphaned by a rebuild (see [fontGeneration]) on the GL thread, after the renderer refreshes
	 * its stage. Widgets on other stages refresh themselves before using their cached fonts. Default: no-op.
	 */
	fun disposeOrphanedFonts() {}

	/** Disposes all generated fonts and font generators. Call once at application shutdown. Default: no-op. */
	fun dispose() {}
}
