package de.fatox.meta.ui

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.NinePatch
import com.badlogic.gdx.graphics.g2d.PixmapPacker
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.ui.List
import com.badlogic.gdx.scenes.scene2d.ui.ProgressBar
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.SelectBox
import com.badlogic.gdx.scenes.scene2d.ui.Skin
import com.badlogic.gdx.scenes.scene2d.ui.Slider
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.scenes.scene2d.utils.BaseDrawable
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.scenes.scene2d.utils.NinePatchDrawable
import com.badlogic.gdx.scenes.scene2d.utils.TextureRegionDrawable
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.TimeUtils
import de.fatox.meta.ui.components.ScrollEdgeFade
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Runtime-generated Meta skin resources. These are deliberately created from code instead of bundled UI textures so
 * downstream games get a polished default look without shipping a full custom atlas for basic controls.
 */
object MetaSkin {
	const val BUTTON_PRIMARY = "meta.button.primary"
	const val BUTTON_SECONDARY = "meta.button"
	const val BUTTON_TERTIARY = "meta.button.tertiary"
	internal const val LIST_ROW = "meta.list.row"
	const val BUTTON = BUTTON_SECONDARY
	const val BUTTON_TOGGLE = "meta.button.toggle"
	const val ICON_BUTTON = "meta.iconButton"
	const val IMAGE_BUTTON = "meta.imageButton"
	const val CHECKBOX = "meta.checkbox"
	const val TEXT_FIELD = "meta.textField"
	const val TEXT_FIELD_ERROR = "meta.textField.error"
	const val SPINNER_TEXT_FIELD = "meta.spinner.textField"
	const val SPINNER_DECREMENT = "meta.spinner.decrement"
	const val SPINNER_INCREMENT = "meta.spinner.increment"
	const val TEXT_AREA = "meta.textArea"
	const val SELECT_BOX = "meta.selectBox"
	const val DROPDOWN = "meta.dropdown"
	const val SCROLL_PANE = "meta.scrollPane"
	const val SCROLL_PANE_FLAT = "meta.scrollPane.flat"
	const val SLIDER_HORIZONTAL = "meta.slider.horizontal"
	const val PROGRESS_HORIZONTAL = "meta.progress.horizontal"
	const val SEPARATOR = "meta.separator"
	internal const val WINDOW_TITLE_RULE = "meta.window.titleRule"
	const val TOAST = "meta.toast"
	const val TOAST_PRIMARY = "meta.toast.primary"
	const val TOAST_WARNING = "meta.toast.warning"
	const val TOAST_ERROR = "meta.toast.error"
	const val TOAST_MUTED = "meta.toast.muted"
	const val BOTTOM_BAR = "meta.bottomBar"
	/** A floating pill for button prompts: rounded all round, because it sits above the edge rather than on it. */
	const val PROMPT_BAR = "meta.promptBar"
	const val COLOR_FILL = "meta.color.fill"
	internal const val SEARCH_HIGHLIGHT = "meta.searchHighlight"
	internal const val SEARCH_TEXT_HIGHLIGHT = "meta.searchTextHighlight"
	const val LOADING_RING = "meta.loading.ring"
	internal const val LOADING_SKELETON_HIGHLIGHT = "meta.loading.skeleton.highlight"
	const val WINDOW = "meta.window"
	const val WINDOW_RESIZABLE = "meta.window.resizable"
	private const val WINDOW_BACKGROUND = "meta.window.background"

	private const val INSTALLED_COLOR = "meta.skin.installed"
	private const val SCROLL_FADE = "meta.scrollPane.fade"
	/**
	 * Sized for chrome *and* glyphs, because they share it - see [sharedPacker]. The chrome is about 132k pixels;
	 * the rest is headroom for every font size an application rasterizes, including the extra sets a UI-scale
	 * change adds. Overflow spills to a second page, which costs a bind rather than breaking anything.
	 */
	private const val ATLAS_PAGE_SIZE = 2048
	/**
	 * Two pixels, with duplicated borders, so linear filtering cannot sample a neighbour.
	 *
	 * Not optional. A nine-patch stretches its middle band and a 1x1 solid is magnified enormously; without padded,
	 * duplicated edges both would pull in whatever was packed next to them - the classic atlas bleed, which shows
	 * up as a faint wrong-coloured fringe rather than as anything that looks like a bug.
	 */
	private const val ATLAS_PADDING = 2
	private const val ATLAS_TEXTURE_PREFIX = "meta.atlas.page"
	private const val PATCH_SIZE = 32
	private const val SHAPE_AA_SAMPLES = 4
	private const val DEPTH_EDGE_THICKNESS = 1.4f
	private const val FIELD_RADIUS = 2
	/** One silhouette for every resting/interactive state of a secondary button, so pressing never reshapes it. */
	private const val SECONDARY_RADIUS = 3
	private const val ICON_SIZE = 24
	private const val ICON_PIXMAP_SCALE = 3
	private const val ICON_PIXMAP_SIZE = ICON_SIZE * ICON_PIXMAP_SCALE
	private const val LOADING_RING_PIXMAP_SIZE = 64
	private const val NANOS_PER_MILLI = 1_000_000L
	// Register native prompt cleanup only when opened. Portable hosts need no FreeType linkage.
	internal var releasePromptFaces: (() -> Unit)? = null
	private var activeSkin: Skin? = null
	private var packer: PixmapPacker? = null
	private var atlasGeneration = 0
	private val atlasEntries = Array<PendingDrawable>()
	private var installActions: Array<() -> Unit>? = null
	private var installCursor = 0
	private var collectingInstallActions = false

	/**
	 * A drawable whose pixels are packed but whose region cannot exist yet.
	 *
	 * Rasterizing and uploading are separated because the page texture does not exist until every patch has been
	 * packed into it. Each generator records one of these; [finalizeAtlas] turns the lot into drawables in one pass
	 * after the single upload.
	 */
	private class PendingDrawable(
		val name: String,
		/** Nine-patch splits as left/right/top/bottom, or null for a plain region drawable. */
		val splits: IntArray?,
		val padLeft: Float,
		val padRight: Float,
		val padTop: Float,
		val padBottom: Float,
		val minWidth: Float,
		val minHeight: Float,
	)

	private fun requirePacker(): PixmapPacker =
		packer ?: PixmapPacker(ATLAS_PAGE_SIZE, ATLAS_PAGE_SIZE, Pixmap.Format.RGBA8888, ATLAS_PADDING, true)
			.also { packer = it }

	/**
	 * Packs [pixmap] into the shared atlas and records how to build its drawable.
	 *
	 * Takes ownership of [pixmap]: the packer blits it into a page, so the source is disposed here.
	 */
	private fun packDrawable(
		name: String,
		pixmap: Pixmap,
		splits: IntArray? = null,
		padLeft: Float = 0f,
		padRight: Float = 0f,
		padTop: Float = 0f,
		padBottom: Float = 0f,
		minWidth: Float = 1f,
		minHeight: Float = 1f,
	) {
		requirePacker().pack(name, pixmap)
		pixmap.dispose()
		atlasEntries.add(
			PendingDrawable(name, splits, padLeft, padRight, padTop, padBottom, minWidth, minHeight),
		)
	}

	/**
	 * Uploads the atlas and builds every drawable from it.
	 *
	 * This is the whole point of the change. Every generated drawable used to own a private `Texture`, and
	 * `SpriteBatch` flushes on each texture change - so a plain six-row screen cost 37 texture binds and therefore
	 * 37 draw calls, one per drawn quad. One page means one bind for all of the chrome.
	 *
	 * Register the current page textures with the skin. Meta removes these registrations before retiring the pages.
	 */
	private fun finalizeAtlas(skin: Skin) {
		val packer = requirePacker()
		packer.updatePageTextures(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear, false)
		registerAtlasTextures(packer, skin)
		for (index in 0 until atlasEntries.size) {
			val pending = atlasEntries[index]
			val rect = checkNotNull(packer.getRect(pending.name)) { "Nothing was packed for ${pending.name}" }
			val bounds = rect.bounds
			val region = TextureRegion(rect.page.texture, bounds.x, bounds.y, bounds.width, bounds.height)
			val splits = pending.splits
			val drawable: BaseDrawable = if (splits == null) {
				TextureRegionDrawable(region)
			} else {
				NinePatchDrawable(NinePatch(region, splits[0], splits[1], splits[2], splits[3]))
			}
			drawable.leftWidth = pending.padLeft
			drawable.rightWidth = pending.padRight
			drawable.topHeight = pending.padTop
			drawable.bottomHeight = pending.padBottom
			drawable.minWidth = pending.minWidth
			drawable.minHeight = pending.minHeight
			skin.add(pending.name, drawable, Drawable::class.java)
		}
		// Deliberately not cleared. A rebuild needs to know what is on the page and how each drawable was
		// configured, and re-deriving that would mean re-running the generators - which is the 32ms this exists
		// to avoid.
	}

	/**
	 * Moves the chrome onto a fresh page and re-points the existing drawables at it.
	 *
	 * Glyphs share this atlas, and `PixmapPacker` cannot reclaim a region - so every UI-scale change leaves the
	 * previous scale's glyph pixels resident forever. Enough changes spill onto a second page, and a second page
	 * means the batch starts flushing between whatever landed on each, undoing the reason the atlas exists.
	 *
	 * The chrome is copied rather than re-rasterized. Its pixels do not depend on scale - nine-patches are
	 * stretched at draw time from a fixed 32x32 source - so regenerating them would repeat 32ms of shape sampling
	 * to arrive at the bytes already sitting in the old page's pixmap. Copying is a few hundred kilobytes of blit.
	 *
	 * Crucially the *drawable objects* are kept and re-pointed. Every live widget's style holds references to
	 * them, so replacing them would need a restyle pass across the whole tree; mutating what they draw from needs
	 * nothing. Callers see no change beyond the pixels coming from a different texture.
	 *
	 * Call before regenerating fonts, so the new glyphs are packed into the new page rather than the old one.
	 */
	fun rebuildAtlas() {
		val previous = packer ?: return
		val skin = activeSkin ?: return
		if (atlasEntries.size == 0) return

		val replacement = PixmapPacker(ATLAS_PAGE_SIZE, ATLAS_PAGE_SIZE, Pixmap.Format.RGBA8888, ATLAS_PADDING, true)
		for (index in 0 until atlasEntries.size) {
			val entry = atlasEntries[index]
			val rect = previous.getRect(entry.name) ?: continue
			val source = rect.page.pixmap ?: continue
			val bounds = rect.bounds
			val copy = Pixmap(bounds.width, bounds.height, Pixmap.Format.RGBA8888)
			copy.setBlending(Pixmap.Blending.None)
			copy.drawPixmap(source, 0, 0, bounds.x, bounds.y, bounds.width, bounds.height)
			replacement.pack(entry.name, copy)
			copy.dispose()
		}
		replacement.updatePageTextures(Texture.TextureFilter.Linear, Texture.TextureFilter.Linear, false)

		for (index in 0 until atlasEntries.size) {
			val entry = atlasEntries[index]
			val rect = replacement.getRect(entry.name) ?: continue
			val bounds = rect.bounds
			val region = TextureRegion(rect.page.texture, bounds.x, bounds.y, bounds.width, bounds.height)
			val existing = skin.optional(entry.name, Drawable::class.java) as? BaseDrawable ?: continue
			// Read the metrics off the drawable rather than out of the record. What packDrawable captured is what
			// the *generator* asked for, and several drawables are reconfigured after installation - the menu bar
			// and menu items are packed with no padding and then given 8/2 and 8/4 with larger minimums. Restoring
			// the recorded values would quietly revert that, changing menu geometry on the first scale change.
			// Taking the live values also survives any reconfiguration added later without this needing to know.
			val padLeft = existing.leftWidth
			val padRight = existing.rightWidth
			val padTop = existing.topHeight
			val padBottom = existing.bottomHeight
			val minWidth = existing.minWidth
			val minHeight = existing.minHeight
			val splits = entry.splits
			when {
				existing is NinePatchDrawable && splits != null ->
					existing.patch = NinePatch(region, splits[0], splits[1], splits[2], splits[3])
				existing is TextureRegionDrawable -> existing.region = region
				else -> continue
			}
			// setPatch copies padding and minimum size out of the patch, so they have to go back on afterwards or
			// every rebuilt widget silently changes size.
			existing.leftWidth = padLeft
			existing.rightWidth = padRight
			existing.topHeight = padTop
			existing.bottomHeight = padBottom
			existing.minWidth = minWidth
			existing.minHeight = minHeight
		}

		// After the re-point, so nothing is drawing from a texture that has been deleted.
		disposeAtlas(previous, skin)
		registerAtlasTextures(replacement, skin)
		packer = replacement
		atlasGeneration++
	}

	private fun registerAtlasTextures(atlas: PixmapPacker, skin: Skin) {
		val pages = atlas.pages
		for (index in 0 until pages.size) {
			val texture = pages[index].texture ?: continue
			// PixmapPacker uses a Texture subclass. Register the type used during teardown.
			skin.add("$ATLAS_TEXTURE_PREFIX$index", texture, Texture::class.java)
		}
	}

	private fun disposeAtlas(atlas: PixmapPacker, skin: Skin?) {
		val pages = atlas.pages
		for (index in 0 until pages.size) {
			val texture = pages[index].texture ?: continue
			val name = "$ATLAS_TEXTURE_PREFIX$index"
			if (skin?.optional(name, Texture::class.java) === texture) {
				skin.remove(name, Texture::class.java)
			}
			// The packer's texture override frees the page pixmap each time it is disposed.
			texture.dispose()
		}
		// The packer frees pages that never acquired a texture.
		atlas.dispose()
	}

	/** How many atlas pages the generated chrome occupies. One means every patch shares a texture. */
	val atlasPageCount: Int get() = packer?.pages?.size ?: 0
	internal val currentAtlasGeneration: Int get() = atlasGeneration

	/**
	 * The page that generated chrome lives on, so glyphs can be packed beside it.
	 *
	 * This is the whole draw-call story. Scene2d draws a widget's background then its text, so with chrome and
	 * glyphs on separate textures the batch flushes between the two - twenty buttons cost forty draw calls against
	 * only two textures. Sharing one page means there is nothing to switch to and the screen collapses to one.
	 *
	 * Null until the skin has been installed. [MetaFontProvider] passes it to FreeType; nothing else should.
	 */
	internal fun sharedPacker(): PixmapPacker = requirePacker()

	fun skin(): Skin = activeSkin ?: error("MetaSkin has not been initialized")

	internal val scrollFadeShader: ShaderProgram?
		get() = activeSkin?.optional(SCROLL_FADE, ShaderProgram::class.java)

	fun buttonStyle(tier: MetaButtonTier): Button.ButtonStyle = skin().get(
		when (tier) {
			MetaButtonTier.PRIMARY -> BUTTON_PRIMARY
			MetaButtonTier.SECONDARY -> BUTTON_SECONDARY
			MetaButtonTier.TERTIARY -> BUTTON_TERTIARY
		},
		Button.ButtonStyle::class.java,
	)

	fun initialize(skin: Skin = Skin(), installDefaults: Boolean = true): Skin {
		activeSkin = skin
		if (installDefaults) install(skin)
		return skin
	}

	fun dispose() {
		// The prompt faces live beside the skin rather than on its atlas, and go with it.
		releasePromptFaces?.invoke()
		releasePromptFaces = null
		installActions?.clear()
		installActions = null
		installCursor = 0
		collectingInstallActions = false
		atlasEntries.clear()
		packer?.let { disposeAtlas(it, activeSkin) }
		packer = null
		activeSkin?.dispose()
		activeSkin = null
	}

	fun install(skin: Skin) {
		if (skin.has(INSTALLED_COLOR, Color::class.java)) return
		beginInstall(skin)
		while (!updateInstall(Int.MAX_VALUE)) {
			// Int.MAX_VALUE is intentionally synchronous for the compatibility API.
		}
	}

	/**
	 * Starts generating the default skin without doing raster or GL work yet. SplashScreen advances it through
	 * [updateIncrementalInitialize], keeping dozens of generated drawables out of one transition frame.
	 */
	internal fun beginIncrementalInitialize(skin: Skin = Skin()) {
		activeSkin = skin
		beginInstall(skin)
	}

	/** Advances generated skin resources for a soft time budget. Zero is a poll and performs no work. */
	internal fun updateIncrementalInitialize(millis: Int): Boolean = updateInstall(millis)

	internal val pendingInstallSteps: Int
		get() = (installActions?.size ?: 0) - installCursor

	private fun beginInstall(skin: Skin) {
		if (skin.has(INSTALLED_COLOR, Color::class.java) || installActions != null) return
		val actions = Array<() -> Unit>()
		installActions = actions
		installCursor = 0
		collectingInstallActions = true

		actions.add { addPalette(skin) }
		// Compile once during startup. Skin owns and disposes the program alongside its other resources.
		actions.add { skin.add(SCROLL_FADE, ScrollEdgeFade.createShader()) }
		addPanelDrawables(skin)
		addControlDrawables(skin)
		// Order matters and is the whole structure of the install: the steps above only rasterize and pack, so no
		// drawable exists until the atlas is uploaded. Everything that reads one has to come after that.
		actions.add { finalizeAtlas(skin) }
		actions.add { configureToolbarDrawables(skin) }
		actions.add { configureMenuItemDrawables(skin) }
		actions.add {
			addStyles(skin)
			skin.add(INSTALLED_COLOR, Color.WHITE.cpy())
		}
		collectingInstallActions = false
	}

	private fun updateInstall(millis: Int): Boolean {
		val actions = installActions ?: return true
		if (millis <= 0) return false
		val deadline = TimeUtils.nanoTime() + millis.toLong() * NANOS_PER_MILLI
		do {
			actions[installCursor++].invoke()
			if (installCursor >= actions.size) {
				actions.clear()
				installActions = null
				installCursor = 0
				return true
			}
		} while (TimeUtils.nanoTime() < deadline)
		return false
	}

	private fun deferInstall(action: () -> Unit): Boolean {
		if (!collectingInstallActions) return false
		installActions!!.add(action)
		return true
	}

	private fun addPalette(skin: Skin) {
		skin.add("meta.background", MetaColor.BACKGROUND.cpy())
		skin.add("meta.surface", MetaColor.SURFACE.cpy())
		skin.add("meta.surfaceRaised", MetaColor.SURFACE_RAISED.cpy())
		skin.add("meta.border", MetaColor.BORDER.cpy())
		skin.add("meta.borderStrong", MetaColor.BORDER_STRONG.cpy())
		skin.add("meta.text", MetaColor.TEXT.cpy())
		skin.add("meta.textMuted", MetaColor.TEXT_MUTED.cpy())
		skin.add("meta.textDisabled", MetaColor.TEXT_DISABLED.cpy())
		skin.add("meta.accent", MetaColor.ACCENT.cpy())
		skin.add("meta.selection", MetaColor.SELECTION.cpy())
		skin.add("meta.selectionFill", MetaColor.SELECTION_FILL.cpy())
	}

	private fun addPanelDrawables(skin: Skin) {
		solid(skin, COLOR_FILL, Color.WHITE, minWidth = 1f, minHeight = 1f)
		loadingRing(skin)
		loadingSkeletonHighlight(skin)
		menuBarBackground(skin)
		windowTitleRule(skin)
		rounded(skin, "meta.panel", MetaColor.SURFACE, MetaColor.BORDER, radius = 2, border = 1, padding = 8f)
		rounded(skin, "meta.panel.raised", MetaColor.SURFACE_RAISED, MetaColor.BORDER, radius = 3, border = 1, padding = 8f)
		rounded(skin, WINDOW_BACKGROUND, MetaColor.SURFACE, MetaColor.WINDOW_FRAME, radius = 8, border = 1, padding = 8f,
			minWidth = 32f, minHeight = 32f, cutCorners = true)
		// Neutral notifications must not outshout semantic toasts, so they get the neutral strong border.
		rounded(skin, TOAST, MetaColor.SURFACE_RAISED, MetaColor.BORDER_STRONG, radius = 6, border = 1, padding = 10f, cutCorners = true)
		rounded(skin, TOAST_PRIMARY, MetaColor.FILL_FOCUS, MetaColor.ACCENT, radius = 6, border = 1, padding = 10f, cutCorners = true)
		rounded(skin, TOAST_WARNING, Color.valueOf("302717FF"), MetaColor.WARNING, radius = 6, border = 1, padding = 10f, cutCorners = true)
		rounded(skin, TOAST_ERROR, Color.valueOf("321C20FF"), MetaColor.NEGATIVE, radius = 6, border = 1, padding = 10f, cutCorners = true)
		rounded(skin, TOAST_MUTED, MetaColor.SURFACE, MetaColor.BORDER, radius = 6, border = 1, padding = 10f, cutCorners = true)
		rounded(skin, "meta.tooltip", MetaColor.BACKGROUND, MetaColor.BORDER_STRONG, radius = 2, border = 1, padding = 8f)
		rounded(skin, DROPDOWN, MetaColor.SURFACE_RAISED, MetaColor.BORDER_STRONG, radius = 5, border = 1, padding = 7f, cutCorners = true)
		topRounded(skin, BOTTOM_BAR, MetaColor.SURFACE, MetaColor.BORDER, radius = 4, border = 1, padding = 14f)
		rounded(skin, PROMPT_BAR, MetaColor.SURFACE, MetaColor.BORDER, radius = 5, border = 1, padding = 12f, cutCorners = true)
	}

	private fun menuBarBackground(skin: Skin) {
		if (deferInstall { menuBarBackground(skin) }) return
		val pixmap = Pixmap(1, 2, Pixmap.Format.RGBA8888)
		pixmap.drawPixel(0, 0, Color.rgba8888(MetaColor.SURFACE))
		pixmap.drawPixel(0, 1, Color.rgba8888(MetaColor.BORDER))
		packDrawable("meta.menu.bar", pixmap, splits = intArrayOf(0, 0, 0, 1))
	}

	private fun windowTitleRule(skin: Skin) {
		if (deferInstall { windowTitleRule(skin) }) return
		// A quiet full-width hairline on the bottom row. The header needs separation, not a second accent competing
		// with focus rings and selected controls.
		val pixmap = Pixmap(1, 2, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		pixmap.drawPixel(0, 0, Color.rgba8888(TRANSPARENT))
		pixmap.drawPixel(0, 1, Color.rgba8888(MetaColor.BORDER))
		packDrawable(WINDOW_TITLE_RULE, pixmap, splits = intArrayOf(0, 0, 1, 0))
	}

	private fun loadingRing(skin: Skin) {
		if (deferInstall { loadingRing(skin) }) return
		val pixmap = Pixmap(LOADING_RING_PIXMAP_SIZE, LOADING_RING_PIXMAP_SIZE, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		val center = LOADING_RING_PIXMAP_SIZE * 0.5f
		val gapSlope = 15f / center
		val gapNormal = 1f / sqrt(1f + gapSlope * gapSlope)
		for (y in 0 until pixmap.height) {
			for (x in 0 until pixmap.width) {
				val dx = x + 0.5f - center
				val dy = y + 0.5f - center
				val radius = hypot(dx, dy)
				val gapEdge = (abs(dx) - dy * gapSlope) * gapNormal
				val distance = minOf(28f - radius, radius - 22f, gapEdge)
				// About one screen pixel of coverage at the default 32px size. White RGB under zero alpha
				// keeps bilinear sampling from darkening the tint as the ring rotates.
				val alpha = ((0.5f + distance * 0.5f).coerceIn(0f, 1f) * 255f).roundToInt()
				pixmap.drawPixel(x, y, 0xFFFFFF00.toInt() or alpha)
			}
		}
		packDrawable(LOADING_RING, pixmap, minWidth = 1f, minHeight = 1f)
	}

	private fun loadingSkeletonHighlight(skin: Skin) {
		if (deferInstall { loadingSkeletonHighlight(skin) }) return
		val pixmap = Pixmap(64, 1, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		for (x in 0 until pixmap.width) {
			val phase = x.toFloat() / (pixmap.width - 1)
			val alpha = ((1.0 - cos(phase * 2.0 * PI)) * 127.5).roundToInt()
			pixmap.drawPixel(x, 0, 0xFFFFFF00.toInt() or alpha)
		}
		packDrawable(LOADING_SKELETON_HIGHLIGHT, pixmap, minWidth = 1f, minHeight = 1f)
	}

	private fun addControlDrawables(skin: Skin) {
		rounded(skin, "meta.button.primary.up", MetaColor.PRIMARY, MetaColor.ACCENT_DIM, radius = 6, border = 1, padding = 9f, cutCorners = true)
		rounded(skin, "meta.button.primary.over", MetaColor.PRIMARY_HOVER, MetaColor.ACCENT, radius = 6, border = 1, padding = 9f, cutCorners = true)
		rounded(skin, "meta.button.primary.focus", MetaColor.PRIMARY, MetaColor.ACCENT_BRIGHT, radius = 6, border = 2, padding = 9f, cutCorners = true)
		rounded(skin, "meta.button.primary.down", MetaColor.PRIMARY_PRESSED, MetaColor.ACCENT, radius = 6, border = 1, padding = 9f, cutCorners = true)
		rounded(skin, "meta.button.primary.disabled", MetaColor.FILL_SUNKEN, MetaColor.BORDER_DISABLED, radius = 6, border = 1, padding = 9f, cutCorners = true)

		// Selected (checked) secondary buttons deliberately switch to the chamfered silhouette that marks emphasis.
		rounded(skin, "meta.button.up", MetaColor.SECONDARY, MetaColor.BORDER, radius = SECONDARY_RADIUS, border = 1, padding = 9f)
		rounded(skin, "meta.button.over", MetaColor.SECONDARY_HOVER, MetaColor.BORDER_STRONG, radius = SECONDARY_RADIUS, border = 1, padding = 9f)
		rounded(skin, "meta.button.focus", MetaColor.FILL_FOCUS, MetaColor.ACCENT_BRIGHT, radius = SECONDARY_RADIUS, border = 2, padding = 9f)
		rounded(skin, "meta.button.focusOver", MetaColor.SECONDARY_HOVER, MetaColor.ACCENT_BRIGHT, radius = SECONDARY_RADIUS, border = 2, padding = 9f)
		rounded(skin, "meta.button.down", MetaColor.FILL_PRESSED, MetaColor.ACCENT, radius = SECONDARY_RADIUS, border = 1, padding = 9f, depth = MetaDepth.PRESSED)
		rounded(skin, "meta.button.checked", MetaColor.SELECTION_FILL, MetaColor.ACCENT_DIM, radius = 4, border = 1, padding = 9f, cutCorners = true)
		rounded(skin, "meta.button.checkedOver", MetaColor.SELECTION, MetaColor.ACCENT_DIM, radius = 4, border = 1, padding = 9f, cutCorners = true)
		rounded(skin, "meta.button.checkedFocus", MetaColor.SELECTION_FILL, MetaColor.ACCENT_BRIGHT, radius = 4, border = 2, padding = 9f, cutCorners = true)
		rounded(skin, "meta.button.disabled", MetaColor.FILL_SUNKEN, MetaColor.BORDER_DISABLED, radius = SECONDARY_RADIUS, border = 1, padding = 9f)

		// Standalone actions keep their resting frame. Lists use a single divider between adjacent rows.
		rounded(skin, "meta.button.tertiary.up", MetaColor.TERTIARY, MetaColor.BORDER, radius = 4, border = 1, padding = 9f)
		rounded(skin, "meta.button.tertiary.over", MetaColor.TERTIARY_HOVER, MetaColor.BORDER_STRONG, radius = 4, border = 1, padding = 9f, depth = MetaDepth.RAISED)
		rounded(skin, "meta.button.tertiary.focus", MetaColor.FILL_FOCUS, MetaColor.ACCENT, radius = 4, border = 2, padding = 9f, depth = MetaDepth.RAISED)
		rounded(skin, "meta.button.tertiary.down", MetaColor.FILL_PRESSED, MetaColor.ACCENT, radius = 4, border = 1, padding = 9f, depth = MetaDepth.PRESSED)
		rounded(skin, "meta.button.tertiary.disabled", MetaColor.TERTIARY, MetaColor.BORDER_DISABLED, radius = 4, border = 1, padding = 9f)
		listRowDivider(skin)
		rounded(skin, "meta.list.row.over", MetaColor.TERTIARY_HOVER, null, radius = 4, border = 0, padding = 9f)

		// Image utilities share the tertiary resting frame: anything fainter disappears on raised window surfaces,
		// and the resting edge is what makes their hit target discoverable without hover (keyboard/controller, tiles).
		rounded(skin, "meta.imageButton.up", MetaColor.TERTIARY, MetaColor.BORDER, radius = 3, border = 1, padding = 8f)
		rounded(skin, "meta.imageButton.over", MetaColor.TERTIARY_HOVER, MetaColor.BORDER_STRONG, radius = 3, border = 1, padding = 8f, depth = MetaDepth.RAISED)
		rounded(skin, "meta.imageButton.focus", MetaColor.FILL_FOCUS, MetaColor.ACCENT, radius = 3, border = 2, padding = 8f, depth = MetaDepth.RAISED)
		rounded(skin, "meta.imageButton.down", MetaColor.FILL_PRESSED, MetaColor.ACCENT, radius = 3, border = 1, padding = 8f, depth = MetaDepth.PRESSED)
		// Checked is a persistent "on" state: selection fill plus dim-accent edge, clearly distinct from the
		// 2px bright-accent focus ring so keyboard users can tell the cursor from a toggled-on tool.
		rounded(skin, "meta.imageButton.checked", MetaColor.SELECTION_FILL, MetaColor.ACCENT_DIM, radius = 3, border = 1, padding = 8f, depth = MetaDepth.RAISED)
		rounded(skin, "meta.imageButton.checkedOver", MetaColor.SELECTION, MetaColor.ACCENT_DIM, radius = 3, border = 1, padding = 8f, depth = MetaDepth.RAISED)
		rounded(skin, "meta.imageButton.checkedFocus", MetaColor.SELECTION_FILL, MetaColor.ACCENT_BRIGHT, radius = 3, border = 2, padding = 8f, depth = MetaDepth.RAISED)
		rounded(skin, "meta.imageButton.disabled", Color.valueOf("00000000"), null, radius = 3, border = 0, padding = 8f)

		rounded(skin, "meta.field.up", MetaColor.FILL_FIELD, MetaColor.BORDER_STRONG, radius = FIELD_RADIUS, border = 1, padding = 7f, depth = MetaDepth.PRESSED)
		rounded(skin, "meta.field.over", MetaColor.SURFACE_RAISED, MetaColor.BORDER_STRONG, radius = FIELD_RADIUS, border = 1, padding = 7f)
		rounded(skin, "meta.field.focus", MetaColor.FILL_FIELD, MetaColor.ACCENT_BRIGHT, radius = FIELD_RADIUS, border = 2, padding = 7f)
		rounded(skin, "meta.field.error", Color.valueOf("241E20FF"), MetaColor.NEGATIVE, radius = FIELD_RADIUS, border = 2, padding = 7f, depth = MetaDepth.PRESSED)
		rounded(skin, "meta.field.disabled", MetaColor.FILL_SUNKEN, MetaColor.BORDER_DISABLED, radius = FIELD_RADIUS, border = 1, padding = 7f)
		rounded(skin, "meta.field.focusBorder", TRANSPARENT, MetaColor.ACCENT_BRIGHT, radius = FIELD_RADIUS, border = 2, padding = 0f)
		rounded(skin, "meta.field.errorBorder", TRANSPARENT, MetaColor.NEGATIVE, radius = FIELD_RADIUS, border = 2, padding = 0f)
		rounded(skin, SEARCH_HIGHLIGHT, TRANSPARENT, MetaColor.SEARCH_MATCH, radius = 4, border = 2, padding = 0f)
		rounded(skin, SEARCH_TEXT_HIGHLIGHT, Color(1f, 1f, 1f, 0.14f), Color(1f, 1f, 1f, 0.62f),
			radius = 4, border = 1, padding = 0f)
		rounded(skin, "meta.selection", MetaColor.SELECTION, null, radius = 3, border = 0, padding = 4f)
		rounded(skin, "meta.dropdown.over", MetaColor.TERTIARY_HOVER, null, radius = 5, border = 0, padding = 6f)
		rounded(skin, "meta.dropdown.selection", MetaColor.SELECTION_FILL, MetaColor.ACCENT_DIM, radius = 5, border = 1, padding = 6f)
		rounded(skin, "meta.menu.bar.open", TRANSPARENT, null, radius = 5, border = 0, padding = 0f)
		rounded(skin, "meta.menu.bar.over", MetaColor.TERTIARY_HOVER, null, radius = 5, border = 0, padding = 0f)
		rounded(skin, "meta.menu.bar.selected", MetaColor.SELECTION_FILL, MetaColor.ACCENT, radius = 5, border = 1, padding = 0f)
		rounded(skin, "meta.menu.item", TRANSPARENT, null, radius = 4, border = 0, padding = 0f)
		rounded(skin, "meta.menu.item.over", MetaColor.TERTIARY_HOVER, null, radius = 4, border = 0, padding = 0f)
		rounded(skin, "meta.menu.item.selected", MetaColor.SELECTION_FILL, null, radius = 4, border = 0, padding = 0f)
		rounded(skin, "meta.menu.item.focus", MetaColor.SELECTION_FILL, MetaColor.ACCENT, radius = 4, border = 1, padding = 0f)
		solid(skin, "meta.cursor", MetaColor.TEXT, minWidth = 2f, minHeight = 20f)

		rounded(skin, "meta.scroll.track", MetaColor.FILL_SUNKEN, null, radius = 1, border = 0, padding = 0f, minWidth = 6f, minHeight = 6f)
		rounded(skin, "meta.scroll.knob", MetaColor.BORDER_STRONG, null, radius = 1, border = 0, padding = 0f, minWidth = 6f, minHeight = 6f)
		solid(skin, SEPARATOR, MetaColor.BORDER, minWidth = 1f, minHeight = 1f)
		// The same track runs along either axis. Leave the focus frame visible on both sides.
		rounded(skin, "meta.slider.track", MetaColor.FILL_SUNKEN, MetaColor.BORDER_STRONG, radius = 1, border = 1, padding = 0f, minWidth = 8f, minHeight = 8f)
		rounded(skin, "meta.slider.fill", MetaColor.ACCENT_DIM, null, radius = 1, border = 0, padding = 0f, minWidth = 8f, minHeight = 8f)
		// Keep a fixed thumb footprint through hover and press so the slider value doesn't shift under the pointer.
		sliderThumb(skin, "meta.slider.knob", MetaColor.ACCENT, MetaColor.BACKGROUND)
		sliderThumb(skin, "meta.slider.knob.over", MetaColor.ACCENT_BRIGHT, MetaColor.BACKGROUND)
		sliderThumb(skin, "meta.slider.knob.down", MetaColor.PRIMARY, MetaColor.ACCENT_BRIGHT)

		segmentedRounded(skin, "meta.spinner.left.up", MetaColor.TERTIARY, MetaColor.BORDER, roundLeft = true)
		segmentedRounded(skin, "meta.spinner.left.over", MetaColor.TERTIARY_HOVER, MetaColor.BORDER_STRONG, roundLeft = true)
		segmentedRounded(skin, "meta.spinner.left.down", MetaColor.FILL_PRESSED, MetaColor.ACCENT, roundLeft = true)
		segmentedRounded(skin, "meta.spinner.right.up", MetaColor.TERTIARY, MetaColor.BORDER, roundRight = true)
		segmentedRounded(skin, "meta.spinner.right.over", MetaColor.TERTIARY_HOVER, MetaColor.BORDER_STRONG, roundRight = true)
		segmentedRounded(skin, "meta.spinner.right.down", MetaColor.FILL_PRESSED, MetaColor.ACCENT, roundRight = true)
		// The spinner is a composite (segment | field | segment); its parts stay flat so shading seams can't split it.
		rounded(skin, "meta.spinner.field.up", MetaColor.FILL_SUNKEN, MetaColor.BORDER_STRONG, radius = 0, border = 1, padding = 7f)
		rounded(skin, "meta.spinner.field.focus", MetaColor.FILL_SUNKEN, MetaColor.ACCENT, radius = 0, border = 2, padding = 7f)
		rounded(skin, "meta.spinner.field.disabled", MetaColor.FILL_SUNKEN, MetaColor.BORDER_DISABLED, radius = 0, border = 1, padding = 7f)

		checkbox(skin, "meta.checkbox.off", checked = false, over = false, down = false)
		checkbox(skin, "meta.checkbox.over", checked = false, over = true, down = false)
		checkbox(skin, "meta.checkbox.focus", checked = false, over = true, down = false, focused = true)
		checkbox(skin, "meta.checkbox.down", checked = false, over = true, down = true)
		checkbox(skin, "meta.checkbox.on", checked = true, over = false, down = false)
		checkbox(skin, "meta.checkbox.onOver", checked = true, over = true, down = false)
		checkbox(skin, "meta.checkbox.onFocus", checked = true, over = true, down = false, focused = true)
		checkbox(skin, "meta.checkbox.disabled", checked = false, over = false, down = false, disabled = true)
		checkbox(skin, "meta.checkbox.onDisabled", checked = true, over = false, down = false, disabled = true)
	}

	private fun addStyles(skin: Skin) {
		val defaultFont = if (skin.has("default-font", BitmapFont::class.java)) {
			skin.get("default-font", BitmapFont::class.java)
		} else {
			BitmapFont().also { skin.add("default-font", it, BitmapFont::class.java) }
		}
		skin.add(BUTTON_PRIMARY, Button.ButtonStyle().apply {
			up = skin.getDrawable("meta.button.primary.up")
			over = skin.getDrawable("meta.button.primary.over")
			down = skin.getDrawable("meta.button.primary.down")
			focused = skin.getDrawable("meta.button.primary.focus")
			disabled = skin.getDrawable("meta.button.primary.disabled")
		})
		skin.add(BUTTON_SECONDARY, Button.ButtonStyle().apply {
			up = skin.getDrawable("meta.button.up")
			over = skin.getDrawable("meta.button.over")
			down = skin.getDrawable("meta.button.down")
			focused = skin.getDrawable("meta.button.focus")
			disabled = skin.getDrawable("meta.button.disabled")
		})
		skin.add(BUTTON_TERTIARY, Button.ButtonStyle().apply {
			up = skin.getDrawable("meta.button.tertiary.up")
			over = skin.getDrawable("meta.button.tertiary.over")
			down = skin.getDrawable("meta.button.tertiary.down")
			focused = skin.getDrawable("meta.button.tertiary.focus")
			disabled = skin.getDrawable("meta.button.tertiary.disabled")
		})
		skin.add(SPINNER_DECREMENT, Button.ButtonStyle().apply {
			up = skin.getDrawable("meta.spinner.left.up")
			over = skin.getDrawable("meta.spinner.left.over")
			down = skin.getDrawable("meta.spinner.left.down")
			focused = skin.getDrawable("meta.spinner.left.over")
			disabled = skin.getDrawable("meta.imageButton.disabled")
		})
		skin.add(SPINNER_INCREMENT, Button.ButtonStyle().apply {
			up = skin.getDrawable("meta.spinner.right.up")
			over = skin.getDrawable("meta.spinner.right.over")
			down = skin.getDrawable("meta.spinner.right.down")
			focused = skin.getDrawable("meta.spinner.right.over")
			disabled = skin.getDrawable("meta.imageButton.disabled")
		})
		skin.add(BUTTON_TOGGLE, Button.ButtonStyle(skin.get(BUTTON, Button.ButtonStyle::class.java)).apply {
			up = skin.getDrawable("meta.button.up")
			checked = skin.getDrawable("meta.button.checked")
			checkedOver = skin.getDrawable("meta.button.checkedOver")
			checkedFocused = skin.getDrawable("meta.button.checkedFocus")
		})
		skin.add(LIST_ROW, Button.ButtonStyle(skin.get(BUTTON_TOGGLE, Button.ButtonStyle::class.java)).apply {
			up = skin.getDrawable("meta.list.row.up")
			over = skin.getDrawable("meta.list.row.over")
			disabled = up
		})
		skin.add(ICON_BUTTON, Button.ButtonStyle(skin.get(BUTTON_SECONDARY, Button.ButtonStyle::class.java)))
		skin.add(IMAGE_BUTTON, Button.ButtonStyle().apply {
			up = skin.getDrawable("meta.imageButton.up")
			over = skin.getDrawable("meta.imageButton.over")
			checked = skin.getDrawable("meta.imageButton.checked")
			checkedOver = skin.getDrawable("meta.imageButton.checkedOver")
			checkedFocused = skin.getDrawable("meta.imageButton.checkedFocus")
			down = skin.getDrawable("meta.imageButton.down")
			disabled = skin.getDrawable("meta.imageButton.disabled")
		})
		skin.add(CHECKBOX, Button.ButtonStyle().apply {
			up = skin.getDrawable("meta.checkbox.off")
			over = skin.getDrawable("meta.checkbox.over")
			down = skin.getDrawable("meta.checkbox.down")
			checked = skin.getDrawable("meta.checkbox.on")
			checkedOver = skin.getDrawable("meta.checkbox.onOver")
			focused = skin.getDrawable("meta.checkbox.focus")
			checkedFocused = skin.getDrawable("meta.checkbox.onFocus")
			disabled = skin.getDrawable("meta.checkbox.disabled")
		})

		val baseWindow = if (skin.has("default", com.badlogic.gdx.scenes.scene2d.ui.Window.WindowStyle::class.java)) {
			skin.get("default", com.badlogic.gdx.scenes.scene2d.ui.Window.WindowStyle::class.java)
		} else {
			com.badlogic.gdx.scenes.scene2d.ui.Window.WindowStyle(defaultFont, MetaColor.TEXT.cpy(), null).also {
				skin.add("default", it, com.badlogic.gdx.scenes.scene2d.ui.Window.WindowStyle::class.java)
			}
		}
		skin.add(WINDOW, com.badlogic.gdx.scenes.scene2d.ui.Window.WindowStyle(baseWindow).apply {
			background = skin.getDrawable(WINDOW_BACKGROUND)
		})
		skin.add(WINDOW_RESIZABLE, com.badlogic.gdx.scenes.scene2d.ui.Window.WindowStyle(baseWindow).apply {
			background = skin.getDrawable(WINDOW_BACKGROUND)
		})

		val baseTextField = if (skin.has("default", TextField.TextFieldStyle::class.java)) {
			skin.get("default", TextField.TextFieldStyle::class.java)
		} else {
			TextField.TextFieldStyle(defaultFont, MetaColor.TEXT.cpy(), skin.getDrawable("meta.cursor"),
				skin.getDrawable("meta.selection"), skin.getDrawable("meta.field.up")).also {
				skin.add("default", it, TextField.TextFieldStyle::class.java)
			}
		}
		skin.add(TEXT_FIELD, TextField.TextFieldStyle(baseTextField).apply {
				background = skin.getDrawable("meta.field.up")
				focusedBackground = skin.getDrawable("meta.field.focus")
				disabledBackground = skin.getDrawable("meta.field.disabled")
				cursor = skin.getDrawable("meta.cursor")
				selection = skin.getDrawable("meta.selection")
				fontColor = MetaColor.TEXT.cpy()
				focusedFontColor = MetaColor.TEXT.cpy()
				disabledFontColor = MetaColor.TEXT_DISABLED.cpy()
				messageFontColor = MetaColor.TEXT_MUTED.cpy()
			})
		skin.add(TEXT_FIELD_ERROR, TextField.TextFieldStyle(baseTextField).apply {
				background = skin.getDrawable("meta.field.error")
				focusedBackground = skin.getDrawable("meta.field.error")
				disabledBackground = skin.getDrawable("meta.field.disabled")
				cursor = skin.getDrawable("meta.cursor")
				selection = skin.getDrawable("meta.selection")
				fontColor = MetaColor.TEXT.cpy()
				focusedFontColor = MetaColor.TEXT.cpy()
				disabledFontColor = MetaColor.TEXT_DISABLED.cpy()
				messageFontColor = MetaColor.TEXT_MUTED.cpy()
			})
		skin.add(TEXT_AREA, TextField.TextFieldStyle(skin.get(TEXT_FIELD, TextField.TextFieldStyle::class.java)))
		skin.add(SPINNER_TEXT_FIELD, TextField.TextFieldStyle(skin.get(TEXT_FIELD, TextField.TextFieldStyle::class.java)).apply {
			background = skin.getDrawable("meta.spinner.field.up")
			focusedBackground = skin.getDrawable("meta.spinner.field.focus")
			disabledBackground = skin.getDrawable("meta.spinner.field.disabled")
		})

		val defaultScroll = if (skin.has("default", ScrollPane.ScrollPaneStyle::class.java)) {
			ScrollPane.ScrollPaneStyle(skin.get(ScrollPane.ScrollPaneStyle::class.java))
		} else ScrollPane.ScrollPaneStyle().also { skin.add("default", it, ScrollPane.ScrollPaneStyle::class.java) }
			skin.add(SCROLL_PANE, ScrollPane.ScrollPaneStyle(defaultScroll).apply {
				background = skin.getDrawable("meta.panel")
				vScroll = skin.getDrawable("meta.scroll.track")
				hScroll = skin.getDrawable("meta.scroll.track")
				vScrollKnob = skin.getDrawable("meta.scroll.knob")
				hScrollKnob = skin.getDrawable("meta.scroll.knob")
			})
			skin.add(SCROLL_PANE_FLAT, ScrollPane.ScrollPaneStyle(defaultScroll).apply {
				background = null
				vScroll = skin.getDrawable("meta.scroll.track")
				hScroll = skin.getDrawable("meta.scroll.track")
				vScrollKnob = skin.getDrawable("meta.scroll.knob")
				hScrollKnob = skin.getDrawable("meta.scroll.knob")
			})

		val baseList = if (skin.has("default", List.ListStyle::class.java)) skin.get(List.ListStyle::class.java) else
			List.ListStyle(defaultFont, MetaColor.TEXT.cpy(), MetaColor.TEXT.cpy(), skin.getDrawable("meta.dropdown.selection")).also {
				skin.add("default", it, List.ListStyle::class.java)
			}
		val baseSelect = if (skin.has("default", SelectBox.SelectBoxStyle::class.java)) skin.get(SelectBox.SelectBoxStyle::class.java) else
			SelectBox.SelectBoxStyle(defaultFont, MetaColor.TEXT.cpy(), skin.getDrawable("meta.field.up"), defaultScroll, baseList).also {
				skin.add("default", it, SelectBox.SelectBoxStyle::class.java)
			}
			val base = baseSelect
			skin.add(SELECT_BOX, SelectBox.SelectBoxStyle(base).apply {
				background = skin.getDrawable("meta.field.up")
				backgroundOver = skin.getDrawable("meta.field.over")
				backgroundOpen = skin.getDrawable("meta.field.focus")
				backgroundDisabled = skin.getDrawable("meta.field.disabled")
				fontColor = MetaColor.TEXT.cpy()
				overFontColor = MetaColor.TEXT.cpy()
				disabledFontColor = MetaColor.TEXT_DISABLED.cpy()
				listStyle = List.ListStyle(base.listStyle).apply {
					background = null
					selection = skin.getDrawable("meta.dropdown.selection")
					over = skin.getDrawable("meta.dropdown.over")
					down = skin.getDrawable("meta.dropdown.selection")
					fontColorSelected = MetaColor.TEXT.cpy()
					fontColorUnselected = MetaColor.TEXT.cpy()
				}
				scrollStyle = if (skin.has(SCROLL_PANE_FLAT, ScrollPane.ScrollPaneStyle::class.java)) {
					ScrollPane.ScrollPaneStyle(skin.get(SCROLL_PANE_FLAT, ScrollPane.ScrollPaneStyle::class.java)).apply {
						background = skin.getDrawable(DROPDOWN)
					}
				} else {
					base.scrollStyle
				}
			})

		val baseSlider = if (skin.has("default-horizontal", Slider.SliderStyle::class.java)) skin.get("default-horizontal", Slider.SliderStyle::class.java)
		else Slider.SliderStyle(skin.getDrawable("meta.slider.track"), skin.getDrawable("meta.slider.knob")).also {
			skin.add("default-horizontal", it, Slider.SliderStyle::class.java)
		}
			skin.add(SLIDER_HORIZONTAL, Slider.SliderStyle(baseSlider).apply {
				background = skin.getDrawable("meta.slider.track")
				knobBefore = skin.getDrawable("meta.slider.fill")
				knob = skin.getDrawable("meta.slider.knob")
				knobOver = skin.getDrawable("meta.slider.knob.over")
				knobDown = skin.getDrawable("meta.slider.knob.down")
			})
		val baseProgress = if (skin.has("default-horizontal", ProgressBar.ProgressBarStyle::class.java)) skin.get("default-horizontal", ProgressBar.ProgressBarStyle::class.java)
		else ProgressBar.ProgressBarStyle(skin.getDrawable("meta.slider.track"), skin.getDrawable("meta.slider.fill")).also {
			skin.add("default-horizontal", it, ProgressBar.ProgressBarStyle::class.java)
		}
			skin.add(PROGRESS_HORIZONTAL, ProgressBar.ProgressBarStyle(baseProgress).apply {
				background = skin.getDrawable("meta.slider.track")
				knob = skin.getDrawable("meta.slider.fill")
				knobBefore = skin.getDrawable("meta.slider.fill")
			})
	}

	/**
	 * Baked lighting for generated fills: a subtle vertical gradient plus a one-pixel inner edge at the top.
	 * RAISED reads as a lit surface (buttons, panels, toasts); PRESSED reads as sunken (inputs, tracks, pressed
	 * states). Rendered once into the patch texture, so richness costs nothing at draw time.
	 */
	private enum class MetaDepth { NONE, RAISED, PRESSED }

	private fun rounded(
		skin: Skin,
		name: String,
		fill: Color,
		stroke: Color?,
		radius: Int,
		border: Int,
		padding: Float,
		minWidth: Float = 24f,
		minHeight: Float = 24f,
		depth: MetaDepth = MetaDepth.NONE,
		cutCorners: Boolean = false,
	) {
		if (deferInstall {
				rounded(skin, name, fill, stroke, radius, border, padding, minWidth, minHeight, depth, cutCorners)
			}) return
		val pixmap = Pixmap(PATCH_SIZE, PATCH_SIZE, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		val inside = if (cutCorners) ::insideChamferedRect else ::insideRoundRect
		val innerRadius = (radius - border).coerceAtLeast(0)
		val outerTest = { sx: Float, sy: Float ->
			inside(sx, sy, PATCH_SIZE.toFloat(), PATCH_SIZE.toFloat(), radius.toFloat())
		}
		val innerTest = { sx: Float, sy: Float ->
			border <= 0 || inside(
				sx - border,
				sy - border,
				(PATCH_SIZE - border * 2).toFloat(),
				(PATCH_SIZE - border * 2).toFloat(),
				innerRadius.toFloat(),
			)
		}
		// A fully transparent fill has nothing to light; gradients on it would ghost a gray plate into thin air.
		val useDepth = depth != MetaDepth.NONE && fill.a > 0f
		val raised = depth == MetaDepth.RAISED
		val topFill = if (useDepth) Color(fill).lerp(if (raised) Color.WHITE else Color.BLACK, if (raised) 0.06f else 0.09f).also { it.a = fill.a } else fill
		val bottomFill = if (useDepth) Color(fill).lerp(if (raised) Color.BLACK else Color.WHITE, if (raised) 0.09f else 0.04f).also { it.a = fill.a } else fill
		val edgeLight = if (useDepth) Color(fill).lerp(if (raised) Color.WHITE else Color.BLACK, if (raised) 0.30f else 0.25f).also { it.a = fill.a } else fill
		val rowFill = Color()
		for (y in 0 until PATCH_SIZE) {
			for (x in 0 until PATCH_SIZE) {
				val pixelFill = if (!useDepth) fill else {
					rowFill.set(topFill).lerp(bottomFill, y / (PATCH_SIZE - 1f))
					// The lit/shadowed inner edge lives in the top nine-patch region, so it stays one crisp pixel
					// no matter how far the middle band stretches.
					val cx = x + 0.5f
					val cy = y + 0.5f
					if (innerTest(cx, cy) && !innerTest(cx, cy - DEPTH_EDGE_THICKNESS)) rowFill.lerp(edgeLight, 0.8f)
					rowFill.a = fill.a
					rowFill
				}
				val pixel = sampleShapePixel(x, y, pixelFill, stroke, outerTest, innerTest)
				if (pixel.a > 0f) pixmap.drawPixel(x, y, Color.rgba8888(pixel))
			}
		}
		val split = radius + 2
		packDrawable(
			name, pixmap,
			splits = intArrayOf(split, split, split, split),
			padLeft = padding, padRight = padding, padTop = padding, padBottom = padding,
			minWidth = minWidth, minHeight = minHeight,
		)
	}

	private fun segmentedRounded(
		skin: Skin,
		name: String,
		fill: Color,
		stroke: Color,
		roundLeft: Boolean = false,
		roundRight: Boolean = false,
	) {
		if (deferInstall { segmentedRounded(skin, name, fill, stroke, roundLeft, roundRight) }) return
		val pixmap = Pixmap(PATCH_SIZE, PATCH_SIZE, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		// Matches the text field radius so a spinner reads as the same family as fields and select boxes.
		val radius = FIELD_RADIUS.toFloat()
		val border = 1f
		for (y in 0 until PATCH_SIZE) {
			for (x in 0 until PATCH_SIZE) {
				val pixel = sampleShapePixel(
					x,
					y,
					fill,
					stroke,
					outer = { sx, sy -> insideSegmentRect(sx, sy, PATCH_SIZE.toFloat(), PATCH_SIZE.toFloat(), radius, roundLeft, roundRight) },
					inner = { sx, sy -> insideSegmentRect(
						sx - border,
						sy - border,
						PATCH_SIZE - border * 2f,
						PATCH_SIZE - border * 2f,
						radius - border,
						roundLeft,
						roundRight,
					) },
				)
				if (pixel.a > 0f) pixmap.drawPixel(x, y, Color.rgba8888(pixel))
			}
		}
		val split = radius.toInt() + 2
		packDrawable(
			name, pixmap,
			splits = intArrayOf(split, split, split, split),
			padLeft = 8f, padRight = 8f, padTop = 8f, padBottom = 8f,
			minWidth = 24f, minHeight = 24f,
		)
	}

	private fun configureToolbarDrawable(drawable: Drawable) {
		drawable.leftWidth = 8f
		drawable.rightWidth = 8f
		drawable.topHeight = 2f
		drawable.bottomHeight = 2f
		drawable.minWidth = 24f
		drawable.minHeight = 24f
	}

	private fun configureToolbarDrawables(skin: Skin) {
		configureToolbarDrawable(skin.getDrawable("meta.menu.bar.open"))
		configureToolbarDrawable(skin.getDrawable("meta.menu.bar.over"))
		configureToolbarDrawable(skin.getDrawable("meta.menu.bar.selected"))
	}

	private fun configureMenuItemDrawable(drawable: Drawable) {
		drawable.leftWidth = 8f
		drawable.rightWidth = 8f
		drawable.topHeight = 4f
		drawable.bottomHeight = 4f
		drawable.minWidth = 28f
		drawable.minHeight = 28f
	}

	private fun configureMenuItemDrawables(skin: Skin) {
		configureMenuItemDrawable(skin.getDrawable("meta.menu.item"))
		configureMenuItemDrawable(skin.getDrawable("meta.menu.item.over"))
		configureMenuItemDrawable(skin.getDrawable("meta.menu.item.selected"))
		configureMenuItemDrawable(skin.getDrawable("meta.menu.item.focus"))
	}

	private fun listRowDivider(skin: Skin) {
		if (deferInstall { listRowDivider(skin) }) return
		val pixmap = Pixmap(1, 2, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		pixmap.drawPixel(0, 1, Color.rgba8888(MetaColor.BORDER.cpy().also { it.a = 0.55f }))
		// Stretch only the transparent portion. Match button insets so selection and hover don't move the text.
		packDrawable("meta.list.row.up", pixmap, splits = intArrayOf(0, 0, 0, 1),
			padLeft = 9f, padRight = 9f, padTop = 9f, padBottom = 9f, minWidth = 24f, minHeight = 24f)
	}

	private fun solid(skin: Skin, name: String, color: Color, minWidth: Float, minHeight: Float) {
		if (deferInstall { solid(skin, name, color, minWidth, minHeight) }) return
		val pixmap = Pixmap(1, 1, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		pixmap.drawPixel(0, 0, Color.rgba8888(color))
		packDrawable(name, pixmap, minWidth = minWidth, minHeight = minHeight)
	}

	internal fun focusedButtonStyle(base: Button.ButtonStyle): Button.ButtonStyle {
		return Button.ButtonStyle(base).apply {
			val focus = base.focused ?: skin().getDrawable("meta.button.focus")
			up = focus
			over = focus
			focused = focus
			if (base.checked != null || base.checkedOver != null || base.checkedFocused != null) {
				val selectedFocus = base.checkedFocused ?: skin().getDrawable("meta.button.checkedFocus")
				checked = selectedFocus
				checkedOver = selectedFocus
				checkedFocused = selectedFocus
			}
		}
	}

	internal fun focusedImageButtonStyle(base: Button.ButtonStyle): Button.ButtonStyle {
		val skin = skin()
		return Button.ButtonStyle(base).apply {
			up = skin.getDrawable("meta.imageButton.focus")
			over = skin.getDrawable("meta.imageButton.focus")
			focused = skin.getDrawable("meta.imageButton.focus")
			down = skin.getDrawable("meta.imageButton.down")
			disabled = skin.getDrawable("meta.imageButton.disabled")
			if (base.checked != null || base.checkedOver != null || base.checkedFocused != null) {
				checked = skin.getDrawable("meta.imageButton.checkedFocus")
				checkedOver = skin.getDrawable("meta.imageButton.checkedFocus")
				checkedFocused = skin.getDrawable("meta.imageButton.checkedFocus")
			}
		}
	}

	// Selection is a persistent state, not the keyboard cursor: selected controls wear the checked (selection-fill)
	// look, keeping the bright 2px focus ring unambiguous for keyboard/controller navigation.
	internal fun selectedButtonStyle(base: Button.ButtonStyle): Button.ButtonStyle {
		val skin = skin()
		return Button.ButtonStyle(base).apply {
			val selected = skin.getDrawable("meta.button.checked")
			val selectedOver = skin.getDrawable("meta.button.checkedOver")
			val selectedFocus = skin.getDrawable("meta.button.checkedFocus")
			up = selected
			over = selectedOver
			down = selected
			checked = selected
			checkedOver = selectedOver
			checkedFocused = selectedFocus
			focused = selectedFocus
		}
	}

	internal fun selectedImageButtonStyle(base: Button.ButtonStyle): Button.ButtonStyle {
		val skin = skin()
		return Button.ButtonStyle(base).apply {
			val selected = skin.getDrawable("meta.imageButton.checked")
			val selectedOver = skin.getDrawable("meta.imageButton.checkedOver")
			val selectedFocus = skin.getDrawable("meta.imageButton.checkedFocus")
			up = selected
			over = selectedOver
			down = skin.getDrawable("meta.imageButton.down")
			checked = selected
			checkedOver = selectedOver
			checkedFocused = selectedFocus
			focused = selectedFocus
		}
	}

	internal fun focusedCheckboxStyle(base: Button.ButtonStyle): Button.ButtonStyle {
		val skin = skin()
		return Button.ButtonStyle(base).apply {
			up = skin.getDrawable("meta.checkbox.focus")
			over = skin.getDrawable("meta.checkbox.focus")
			focused = skin.getDrawable("meta.checkbox.focus")
			checked = skin.getDrawable("meta.checkbox.onFocus")
			checkedOver = skin.getDrawable("meta.checkbox.onFocus")
			checkedFocused = skin.getDrawable("meta.checkbox.onFocus")
		}
	}

	internal fun focusedSelectBoxStyle(base: SelectBox.SelectBoxStyle): SelectBox.SelectBoxStyle {
		val skin = skin()
		return SelectBox.SelectBoxStyle(base).apply {
			background = skin.getDrawable("meta.field.focus")
			backgroundOver = skin.getDrawable("meta.field.focus")
			backgroundOpen = skin.getDrawable("meta.field.focus")
		}
	}

	internal fun focusedTextFieldStyle(base: TextField.TextFieldStyle): TextField.TextFieldStyle {
		return TextField.TextFieldStyle(base).apply {
			val focus = base.focusedBackground ?: skin().getDrawable("meta.field.focus")
			background = focus
			focusedBackground = focus
		}
	}

	private fun topRounded(
		skin: Skin,
		name: String,
		fill: Color,
		stroke: Color?,
		radius: Int,
		border: Int,
		padding: Float,
	) {
		if (deferInstall { topRounded(skin, name, fill, stroke, radius, border, padding) }) return
		val pixmap = Pixmap(PATCH_SIZE, PATCH_SIZE, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		val innerRadius = (radius - border).coerceAtLeast(0)
		for (y in 0 until PATCH_SIZE) {
			for (x in 0 until PATCH_SIZE) {
				val pixel = sampleShapePixel(
					x,
					y,
					fill,
					stroke,
					outer = { sx, sy -> insideTopRoundRect(sx, sy, PATCH_SIZE.toFloat(), PATCH_SIZE.toFloat(), radius.toFloat()) },
					inner = { sx, sy ->
						border <= 0 || insideTopRoundRect(
							sx - border,
							sy - border,
							(PATCH_SIZE - border * 2).toFloat(),
							(PATCH_SIZE - border * 2).toFloat(),
							innerRadius.toFloat(),
						)
					},
				)
				if (pixel.a > 0f) pixmap.drawPixel(x, y, Color.rgba8888(pixel))
			}
		}
		val split = radius + 2
		packDrawable(
			name, pixmap,
			splits = intArrayOf(split, split, split, 0),
			padLeft = padding, padRight = padding, padTop = padding, padBottom = padding * 0.5f,
			minWidth = 28f, minHeight = 30f,
		)
	}

	private fun checkbox(
		skin: Skin,
		name: String,
		checked: Boolean,
		over: Boolean,
		down: Boolean,
		disabled: Boolean = false,
		focused: Boolean = false,
	) {
		if (deferInstall { checkbox(skin, name, checked, over, down, disabled, focused) }) return
		val scale = ICON_PIXMAP_SCALE
		val pixmap = Pixmap(ICON_PIXMAP_SIZE, ICON_PIXMAP_SIZE, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		val fill = when {
			disabled -> MetaColor.FILL_SUNKEN
			down -> MetaColor.FILL_PRESSED
			over -> MetaColor.TERTIARY_HOVER
			else -> MetaColor.FILL_SUNKEN
		}
		val stroke = when {
			disabled -> MetaColor.BORDER_DISABLED
			focused -> MetaColor.ACCENT_BRIGHT
			checked -> MetaColor.ACCENT
			over -> MetaColor.BORDER_STRONG
			else -> MetaColor.BORDER_STRONG
		}
		drawRoundedPixels(pixmap, fill, stroke, radius = 5 * scale, border = 2 * scale)
		packDrawable(name, pixmap, minWidth = ICON_SIZE.toFloat(), minHeight = ICON_SIZE.toFloat())
	}

	/** Supersampled outlined diamond rendered at [ICON_PIXMAP_SCALE], for knobs that must never nine-patch-stretch. */
	private fun sliderThumb(skin: Skin, name: String, fill: Color, stroke: Color) {
		if (deferInstall { sliderThumb(skin, name, fill, stroke) }) return
		val diameter = 18f
		val size = diameter.toInt() * ICON_PIXMAP_SCALE
		val pixmap = Pixmap(size, size, Pixmap.Format.RGBA8888)
		pixmap.setBlending(Pixmap.Blending.None)
		val center = size * 0.5f
		val inner = center - ICON_PIXMAP_SCALE * 2f
		for (y in 0 until size) {
			for (x in 0 until size) {
				val pixel = sampleShapePixel(
					x, y, fill, stroke,
					outer = { sx, sy -> kotlin.math.abs(sx - center) + kotlin.math.abs(sy - center) <= center },
					inner = { sx, sy -> kotlin.math.abs(sx - center) + kotlin.math.abs(sy - center) <= inner },
				)
				if (pixel.a > 0f) pixmap.drawPixel(x, y, Color.rgba8888(pixel))
			}
		}
		packDrawable(name, pixmap, minWidth = diameter, minHeight = diameter)
	}

	private fun drawRoundedPixels(pixmap: Pixmap, fill: Color, stroke: Color, radius: Int, border: Int) {
		for (y in 0 until pixmap.height) {
			for (x in 0 until pixmap.width) {
				val pixel = sampleShapePixel(
					x,
					y,
					fill,
					stroke,
					outer = { sx, sy -> insideRoundRect(sx, sy, pixmap.width.toFloat(), pixmap.height.toFloat(), radius.toFloat()) },
					inner = { sx, sy ->
						insideRoundRect(
							sx - border,
							sy - border,
							(pixmap.width - border * 2).toFloat(),
							(pixmap.height - border * 2).toFloat(),
							(radius - border).coerceAtLeast(0).toFloat(),
						)
					},
				)
				if (pixel.a > 0f) pixmap.drawPixel(x, y, Color.rgba8888(pixel))
			}
		}
	}

	private fun insideRoundRect(px: Float, py: Float, width: Float, height: Float, radius: Float): Boolean {
		if (width <= 0f || height <= 0f) return false
		val r = radius.coerceAtMost(width * 0.5f).coerceAtMost(height * 0.5f)
		val cx = px.coerceIn(r, width - r)
		val cy = py.coerceIn(r, height - r)
		val dx = px - cx
		val dy = py - cy
		return dx * dx + dy * dy <= r * r
	}

	private fun insideChamferedRect(px: Float, py: Float, width: Float, height: Float, cut: Float): Boolean {
		if (px < 0f || py < 0f || px > width || py > height) return false
		val c = cut.coerceAtMost(width * 0.5f).coerceAtMost(height * 0.5f)
		return px + py >= c &&
			(width - px) + py >= c &&
			px + (height - py) >= c &&
			(width - px) + (height - py) >= c
	}

	private fun insideSegmentRect(
		px: Float,
		py: Float,
		width: Float,
		height: Float,
		radius: Float,
		roundLeft: Boolean,
		roundRight: Boolean,
	): Boolean {
		if (px < 0f || py < 0f || px > width || py > height) return false
		if (!roundLeft && px <= radius) return true
		if (!roundRight && px >= width - radius) return true
		return insideRoundRect(px, py, width, height, radius)
	}

	private inline fun sampleShapePixel(
		x: Int,
		y: Int,
		fill: Color,
		stroke: Color?,
		outer: (Float, Float) -> Boolean,
		inner: (Float, Float) -> Boolean,
	): Color {
		var fillSamples = 0
		var strokeSamples = 0
		for (sy in 0 until SHAPE_AA_SAMPLES) {
			for (sx in 0 until SHAPE_AA_SAMPLES) {
				val sampleX = x + (sx + 0.5f) / SHAPE_AA_SAMPLES
				val sampleY = y + (sy + 0.5f) / SHAPE_AA_SAMPLES
				if (outer(sampleX, sampleY)) {
					if (inner(sampleX, sampleY) || stroke == null) fillSamples++ else strokeSamples++
				}
			}
		}
		val total = SHAPE_AA_SAMPLES * SHAPE_AA_SAMPLES
		val covered = fillSamples + strokeSamples
		if (covered == 0) return TRANSPARENT
		if (strokeSamples == 0) return TMP_COLOR.set(fill.r, fill.g, fill.b, fill.a * covered / total)
		if (fillSamples == 0) return TMP_COLOR.set(stroke!!.r, stroke.g, stroke.b, stroke.a * covered / total)

		val fillWeight = fillSamples.toFloat() / covered
		val strokeWeight = strokeSamples.toFloat() / covered
		return TMP_COLOR.set(
			fill.r * fillWeight + stroke!!.r * strokeWeight,
			fill.g * fillWeight + stroke.g * strokeWeight,
			fill.b * fillWeight + stroke.b * strokeWeight,
			(fill.a * fillSamples + stroke.a * strokeSamples) / total,
		)
	}

	private fun insideTopRoundRect(px: Float, py: Float, width: Float, height: Float, radius: Float): Boolean {
		if (width <= 0f || height <= 0f) return false
		val r = radius.coerceAtMost(width * 0.5f).coerceAtMost(height)
		if (py >= r) return px >= 0f && px <= width && py <= height
		val cx = px.coerceIn(r, width - r)
		val cy = r
		val dx = px - cx
		val dy = py - cy
		return dx * dx + dy * dy <= r * r
	}

	private val TRANSPARENT = Color(0f, 0f, 0f, 0f)
	private val TMP_COLOR = Color()
}
