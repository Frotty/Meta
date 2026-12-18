package de.fatox.meta.ui.components

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.BitmapFontCache
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.math.Matrix4
import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.Widget
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.CharArray
import com.badlogic.gdx.utils.FloatArray as FloatBuffer
import de.fatox.meta.api.graphics.FontProvider
import de.fatox.meta.api.graphics.FontType
import de.fatox.meta.api.graphics.physicalPixelsPerStageUnit
import de.fatox.meta.api.graphics.physicalPixelsPerUnit
import de.fatox.meta.api.graphics.snapToPhysicalPixel
import de.fatox.meta.graphics.font.MetaFontData
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.ui.FontGenerationTracker
import de.fatox.meta.ui.FontRefreshable
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaType
import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.InvocationKind
import kotlin.contracts.contract
import kotlin.math.roundToInt
import kotlin.math.max
import kotlin.math.min

/**
 * A text label, with optional word wrapping.
 *
 *
 * The preferred size of the label is determined by the actual text bounds, unless [word wrap][setWrap] is enabled.
 *
 * @author Nathan Sweet
 */
open class MetaLabel @JvmOverloads constructor(
	text: CharSequence,
	size: Int = MetaType.BODY,
	color: Color? = Color.WHITE,
	type: FontType = FontType.REGULAR
) : Widget(), FontRefreshable {
	val glyphLayout: GlyphLayout = GlyphLayout()
	private val prefSize = Vector2()
	val text: CharArray = CharArray()
	private var font: BitmapFont
	private var size = size.toFloat()

	/** Allows subclasses to access the cache in [draw].  */
	private var bitmapFontCache: BitmapFontCache
	var labelAlign: Int = Align.left
		private set
	var lineAlign: Int = Align.left
		private set
	private var wrap = false
	private var lastPrefHeight = 0f
	private var prefSizeInvalid = true
	private var fontScaleX = 1f
	private var fontScaleY = 1f
	private var fontBaseScaleX = 1f
	private var fontBaseScaleY = 1f
	private var fitMaxWidth: Float? = null
	private var fitMinimumScale = 0.7f
	private var ellipsis: String? = null
	private var highlightQuery = ""
	private var highlightColor: Color? = null
	private var highlightedText: String? = null
	private var highlightDrawable: Drawable? = null
	private var highlightBounds: FloatBuffer? = null
	internal val highlightCount: Int get() = (highlightBounds?.size ?: 0) / 4
	private val drawPosition = Vector2()
	private val oldBatchTransform = Matrix4()
	private val drawTransform = Matrix4()

	private val metaFontProvider: FontProvider by lazyInject()
	private val fontTracker = FontGenerationTracker(metaFontProvider)

	private val fontColor: Color?
	private val type: FontType = type

	fun setText(newText: CharSequence = "") {
		if (textEquals(newText)) return
		text.setLength(0)
		text.append(newText)
		updateHighlightedText()
		invalidateHierarchy()
		applyTextFit()
	}

	/**
	 * Draws a rounded background around case-insensitive occurrences of a literal substring.
	 * Pass an empty query to clear it.
	 * The highlight follows [setText] and preserves the original text, wrapping and text fitting.
	 */
	@JvmOverloads
	fun setHighlight(query: String, color: Color = MetaColor.SEARCH_MATCH) {
		val queryChanged = query != highlightQuery
		if (!queryChanged && (query.isEmpty() || color == highlightColor)) return
		highlightQuery = query
		highlightColor = if (query.isEmpty()) null else (highlightColor ?: Color()).set(color)
		if (queryChanged && updateHighlightedText()) invalidate()
	}

	private fun updateHighlightedText(): Boolean {
		val previous = highlightedText
		val first = if (highlightQuery.isEmpty()) -1 else text.indexOf(highlightQuery, ignoreCase = true)
		highlightedText = if (first < 0) null else buildString {
			var start = 0
			var match = first
			while (match >= 0) {
				appendLiteralText(text, start, match)
				append("[#FF0000]")
				start = match + highlightQuery.length
				appendLiteralText(text, match, start)
				append("[]")
				match = text.indexOf(highlightQuery, start, ignoreCase = true)
			}
			appendLiteralText(text, start, text.length)
		}
		return previous != highlightedText
	}

	private fun StringBuilder.appendLiteralText(text: CharSequence, start: Int, end: Int) {
		for (index in start until end) {
			val character = text[index]
			if (character == '[') append('[')
			append(character)
		}
	}

	fun textEquals(other: CharSequence): Boolean {
		val length = text.length
		if (length != other.length) return false

		for (i in 0 until length) if (text[i] != other[i]) return false
		return true
	}

	override fun invalidate() {
		super.invalidate()
		prefSizeInvalid = true
	}

	private fun scaleAndComputePrefSize() {
		val font = bitmapFontCache.font
		val oldScaleX = font.scaleX
		val oldScaleY = font.scaleY
		val originalDescent = font.descent
		if (fontScaleX != oldScaleX || fontScaleY != oldScaleY) font.data.setScale(fontScaleX, fontScaleY)
		computePrefSize()
		// FreeType's descent already includes the current display and fit scales. Reserve the same
		// single descent as the original 2x layout at 100%, independent of the atlas resolution.
		prefSize.y -= if (font.data is MetaFontData) font.descent else originalDescent * fontScaleY * 2
		if (fontScaleX != oldScaleX || fontScaleY != oldScaleY) font.data.setScale(oldScaleX, oldScaleY)
	}

	private fun computePrefSize() {
		prefSizeInvalid = false
		val prefSizeLayout = prefSizeLayout
		if (wrap && ellipsis == null) {
			val width = width
			prefSizeLayout.setText(bitmapFontCache.font, text, Color.WHITE, width, Align.left, true)
		} else prefSizeLayout.setText(bitmapFontCache.font, text)
		prefSize[prefSizeLayout.width] = prefSizeLayout.height
	}

	override fun layout() {
		fontTracker.refreshIfStale(this)
		val font = bitmapFontCache.font
		// A fitted label temporarily changes the shared font's scale, never the display density.
		val physicalScale = font.physicalPixelsPerUnit()
		val oldScaleX = font.scaleX
		val oldScaleY = font.scaleY
		if (fontScaleX != oldScaleX || fontScaleY != oldScaleY) font.data.setScale(fontScaleX, fontScaleY)
		val wrap = wrap && ellipsis == null
		if (wrap) {
			val prefHeight = prefHeight
			if (prefHeight != lastPrefHeight) {
				lastPrefHeight = prefHeight
				invalidateHierarchy()
			}
		}
		val width = width
		val height = height
		var x = 0f
		var y = 0f
		val layout = glyphLayout
		val textWidth: Float
		val textHeight: Float
		if (wrap || text.indexOf("\n") != -1) {
			// If the text can span multiple lines, determine the text's actual size so it can be aligned within the label.
			layoutText(font, width, wrap)
			textWidth = layout.width
			textHeight = layout.height
			if (labelAlign and Align.left == 0) {
				x += if (labelAlign and Align.right != 0) width - textWidth else (width - textWidth) / 2
			}
		} else {
			textWidth = width
			textHeight = font.data.capHeight
		}
		when {
			labelAlign and Align.top != 0 -> {
				y += if (bitmapFontCache.font.isFlipped) 0f else height - textHeight
				y += font.descent
			}
			labelAlign and Align.bottom != 0 -> {
				y += if (bitmapFontCache.font.isFlipped) height - textHeight else 0f
				y -= font.descent
			}
			else -> y += (height - textHeight) / 2
		}
		if (!bitmapFontCache.font.isFlipped) y += textHeight
		layoutText(font, textWidth, wrap)
		val cacheX = snapToPhysicalPixel(x, physicalScale)
		val cacheY = snapToPhysicalPixel(y, physicalScale)
		// At 1:1, centering a line on a half pixel blurs the entire row. Align the line
		// origin without rounding individual advances or changing icon placement.
		if ((font.data as? MetaFontData)?.nativeText == true) {
			for (i in 0 until layout.runs.size) {
				val run = layout.runs[i]
				run.x = snapToPhysicalPixel(x + run.x, physicalScale) - cacheX
				run.y = snapToPhysicalPixel(y + run.y, physicalScale) - cacheY
			}
		}
		layoutHighlightBackgrounds(font, cacheX, cacheY)
		bitmapFontCache.setText(layout, cacheX, cacheY)
		if (fontScaleX != oldScaleX || fontScaleY != oldScaleY) font.data.setScale(oldScaleX, oldScaleY)
	}

	private fun layoutText(font: BitmapFont, width: Float, wrap: Boolean) {
		val highlighted = highlightedText
		if (highlighted == null) {
			glyphLayout.setText(font, text, 0, text.length, Color.WHITE, width, lineAlign, wrap, ellipsis)
			return
		}
		val markupEnabled = font.data.markupEnabled
		font.data.markupEnabled = true
		try {
			glyphLayout.setText(font, highlighted, 0, highlighted.length, Color.WHITE, width, lineAlign, wrap, ellipsis)
		} finally {
			font.data.markupEnabled = markupEnabled
		}
	}

	private fun layoutHighlightBackgrounds(font: BitmapFont, x: Float, y: Float) {
		highlightBounds?.clear()
		if (highlightedText == null) return
		val bounds = highlightBounds ?: FloatBuffer().also { highlightBounds = it }
		val colors = glyphLayout.colors
		val marker = Color.RED.toIntBits()
		var nextColor = 0
		var glyphIndex = 0
		var matched = false
		val data = font.data
		val padX = MetaSpacing.XS
		val padY = MetaSpacing.XXS
		for (line in 0 until glyphLayout.runs.size) {
			val run = glyphLayout.runs[line]
			val cacheLineY = y + run.y + data.ascent
			var glyphX = x + run.x
			var left = Float.POSITIVE_INFINITY
			var right = Float.NEGATIVE_INFINITY
			var bottom = Float.POSITIVE_INFINITY
			var top = Float.NEGATIVE_INFINITY
			for (index in 0 until run.glyphs.size) {
				if (nextColor < colors.size && colors[nextColor] == glyphIndex) {
					matched = colors[nextColor + 1] == marker
					nextColor += 2
				}
				glyphIndex++
				glyphX += run.xAdvances[index]
				if (matched) {
					val glyph = run.glyphs[index]
					if (glyph.width > 0 && glyph.height > 0) {
						val inkLeft = glyphX + glyph.xoffset * data.scaleX
						val inkBottom = cacheLineY + glyph.yoffset * data.scaleY
						left = min(left, inkLeft)
						right = max(right, inkLeft + glyph.width * data.scaleX)
						bottom = min(bottom, inkBottom)
						top = max(top, inkBottom + glyph.height * data.scaleY)
					} else {
						left = min(left, glyphX)
						right = max(right, glyphX + run.xAdvances[index + 1])
					}
				}
				if (left < right && (!matched || index == run.glyphs.size - 1)) {
					// Match the baseline used by the font cache, then center the box on the visible ink.
					val midpoint = if (bottom < top) (bottom + top) * 0.5f
					else y + run.y + (if (font.isFlipped) 0.5f else -0.5f) * data.capHeight
					val height = max(data.capHeight, top - bottom) + 2f * padY
					bounds.add(left - padX, midpoint - height * 0.5f, right - left + 2f * padX, height)
					left = Float.POSITIVE_INFINITY
					right = Float.NEGATIVE_INFINITY
					bottom = Float.POSITIVE_INFINITY
					top = Float.NEGATIVE_INFINITY
				}
			}
		}
		// The color runs identify glyphs after wrapping/truncation. The glyphs themselves keep their usual color.
		if (colors.size > 0) {
			colors.truncate(2)
			colors[1] = Color.WHITE.toIntBits()
		}
	}

	override fun draw(batch: Batch, parentAlpha: Float) {
		// Before validate(), so a re-fetched font is laid out before this frame draws it. See FontGenerationTracker.
		fontTracker.refreshIfStale(this)
		validate()
		val color = tempColor.set(color)
		color.a *= parentAlpha
		if (fontColor != null) color.mul(fontColor)
		bitmapFontCache.tint(color)
		snapDrawPosition()
		adjustDrawPosition(drawPosition)
		bitmapFontCache.setPosition(drawPosition.x, drawPosition.y)
		if (rotation == 0f && scaleX == 1f && scaleY == 1f) {
			drawText(batch, parentAlpha)
			return
		}

		// Unlike a Group, a plain Widget is not transformed by scene2d. Apply the actor transform around its configured
		// origin so actions targeting rotation/scale work for labels and icons while retaining the allocation-free cache.
		oldBatchTransform.set(batch.transformMatrix)
		drawTransform.set(oldBatchTransform)
			.translate(x + originX, y + originY, 0f)
			.rotate(0f, 0f, 1f, rotation)
			.scale(scaleX, scaleY, 1f)
			.translate(-x - originX, -y - originY, 0f)
		batch.transformMatrix = drawTransform
		drawText(batch, parentAlpha)
		batch.transformMatrix = oldBatchTransform
	}

	private fun drawText(batch: Batch, parentAlpha: Float) {
		val bounds = highlightBounds
		val tint = highlightColor
		if (bounds != null && bounds.size > 0 && tint != null) {
			val drawable = highlightDrawable ?: MetaSkin.skin().getDrawable(MetaSkin.SEARCH_TEXT_HIGHLIGHT)
				.also { highlightDrawable = it }
			val original = batch.packedColor
			batch.setColor(tint.r, tint.g, tint.b, tint.a * this.color.a * parentAlpha)
			var index = 0
			while (index < bounds.size) {
				drawable.draw(batch, drawPosition.x + bounds[index], drawPosition.y + bounds[index + 1],
					bounds[index + 2], bounds[index + 3])
				index += 4
			}
			batch.packedColor = original
		}
		bitmapFontCache.draw(batch)
	}

	/** Allows specialized single-glyph labels to compensate for visual font bearings before actor transforms apply. */
	protected open fun adjustDrawPosition(position: Vector2) = Unit

	protected val activeFont: BitmapFont
		get() = bitmapFontCache.font

	private fun snapDrawPosition() {
		if (stage == null) {
			val ppu = font.physicalPixelsPerUnit()
			drawPosition.set(snapToPhysicalPixel(x, ppu), snapToPhysicalPixel(y, ppu))
			return
		}
		localToStageCoordinates(drawPosition.set(0f, 0f))
		val horizontalPixelsPerUnit = physicalPixelsPerStageUnit(stage.width)
		val verticalPixelsPerUnit = if (stage.height > 0f) {
			(Gdx.graphics.backBufferHeight / stage.height).coerceAtLeast(0.01f)
		} else {
			horizontalPixelsPerUnit
		}
		drawPosition.set(
			x + snapToPhysicalPixel(drawPosition.x, horizontalPixelsPerUnit) - drawPosition.x,
			y + snapToPhysicalPixel(drawPosition.y, verticalPixelsPerUnit) - drawPosition.y,
		)
	}

	override fun getPrefWidth(): Float {
		// Reactive text changes may measure a detached label before it is attached or drawn again.
		fontTracker.refreshIfStale(this)
		if (wrap) return 0f
		if (prefSizeInvalid) scaleAndComputePrefSize()
		return prefSize.x
	}

	override fun getPrefHeight(): Float {
		fontTracker.refreshIfStale(this)
		if (prefSizeInvalid) scaleAndComputePrefSize()
		return prefSize.y
	}

	/**
	 * If false, the text will only wrap where it contains newlines (\n). The preferred size of the label will be the text bounds.
	 * If true, the text will word wrap using the width of the label. The preferred width of the label will be 0, it is expected
	 * that something external will set the width of the label. Wrapping will not occur when ellipsis is enabled. Default is false.
	 *
	 *
	 * When wrap is enabled, the label's preferred height depends on the width of the label. In some cases the parent of the label
	 * will need to layout twice: once to set the width of the label and a second time to adjust to the label's new preferred
	 * height.
	 */
	fun setWrap(wrap: Boolean) {
		this.wrap = wrap
		invalidateHierarchy()
	}

	/**
	 * @param alignment Aligns all the text within the label (default left center) and each line of text horizontally (default
	 * left).
	 * @see Align
	 */
	fun setAlignment(alignment: Int) {
		setAlignment(alignment, alignment)
	}

	/**
	 * @param labelAlign Aligns all the text within the label (default left center).
	 * @param lineAlign  Aligns each line of text horizontally (default left).
	 * @see Align
	 */
	fun setAlignment(labelAlign: Int, lineAlign: Int) {
		this.labelAlign = labelAlign
		when {
			lineAlign and Align.left != 0 -> this.lineAlign = Align.left
			lineAlign and Align.right != 0 -> this.lineAlign = Align.right
			else -> this.lineAlign = Align.center
		}
		invalidate()
	}

	fun setFontScale(fontScale: Float) {
		setFontScale(fontScale, fontScale)
	}

	/** Scales this label down only when its natural width exceeds [maxWidth]. */
	fun fitTextToWidth(maxWidth: Float, minimumScale: Float = 0.7f) {
		require(maxWidth > 0f) { "Maximum text width must be positive" }
		require(minimumScale > 0f && minimumScale <= 1f) { "Minimum text scale must be in (0, 1]" }
		fitMaxWidth = maxWidth
		fitMinimumScale = minimumScale
		applyTextFit()
	}

	private fun applyTextFit() {
		val maxWidth = fitMaxWidth ?: return
		setAppliedFontScale(fontBaseScaleX, fontBaseScaleY)
		val naturalWidth = prefWidth
		val scale = if (naturalWidth <= maxWidth || naturalWidth == 0f) 1f
		else (maxWidth / naturalWidth).coerceAtLeast(fitMinimumScale)
		setAppliedFontScale(fontBaseScaleX * scale, fontBaseScaleY * scale)
	}

	fun setFontScale(fontScaleX: Float, fontScaleY: Float) {
		fitMaxWidth = null
		fontBaseScaleX = fontScaleX
		fontBaseScaleY = fontScaleY
		setAppliedFontScale(fontScaleX, fontScaleY)
	}

	private fun setAppliedFontScale(fontScaleX: Float, fontScaleY: Float) {
		this.fontScaleX = fontScaleX
		this.fontScaleY = fontScaleY
		invalidateHierarchy()
	}

	fun getFontScaleX(): Float {
		return fontScaleX
	}

	fun setFontScaleX(fontScaleX: Float) {
		fitMaxWidth = null
		fontBaseScaleX = fontScaleX
		setAppliedFontScale(fontBaseScaleX, fontScaleY)
	}

	fun getFontScaleY(): Float {
		return fontScaleY
	}

	fun setFontScaleY(fontScaleY: Float) {
		fitMaxWidth = null
		fontBaseScaleY = fontScaleY
		setAppliedFontScale(fontScaleX, fontBaseScaleY)
	}

	/**
	 * When non-null the text will be truncated "..." if it does not fit within the width of the label. Wrapping will not occur
	 * when ellipsis is enabled. Default is false.
	 */
	fun setEllipsis(ellipsis: String?) {
		this.ellipsis = ellipsis
	}

	/**
	 * When true the text will be truncated "..." if it does not fit within the width of the label. Wrapping will not occur when
	 * ellipsis is true. Default is false.
	 */
	fun setEllipsis(ellipsis: Boolean) {
		if (ellipsis) this.ellipsis = "..." else this.ellipsis = null
	}

	override fun toString(): String {
		return super.toString() + ": " + text
	}

	fun setMaxWidth(maxWidth: Int) {
		// Guard: a non-positive max width (or an unreachable one) must not shrink forever and churn font caches.
		if (maxWidth <= 0) return
		while (glyphLayout.width > maxWidth && size > MIN_FONT_SIZE) {
			size = size.times(0.95f).coerceAtLeast(MIN_FONT_SIZE)
			updateFont()
		}
	}

	/** Re-fetches the font from the provider (e.g. after a UI-scale change) and rebuilds the glyph cache. */
	override fun refreshFont() = updateFont()

	/** Self-heal on (re)attach: a label that was detached during a UI-scale change holds a disposed font. */
	override fun setStage(stage: Stage?) {
		super.setStage(stage)
		if (stage != null) fontTracker.refreshIfStale(this)
	}

	private fun updateFont() {
		font = metaFontProvider.getFont(size.roundToInt(), type)
		adoptFontBaseScale()
		bitmapFontCache = font.newFontCache()
		fontTracker.markFresh()
		applyTextFit()
		// New font metrics: invalidate pref size and parents, then relayout so glyphLayout reflects the new font.
		invalidateHierarchy()
		layout()
	}

	/**
	 * The font provider hands back HiDPI fonts pre-scaled (rasterized at physical pixels, `data.setScale(1/uiScale)`)
	 * so they stay crisp. Adopt that scale as our baseline so [layout] doesn't reset it back to 1.0 and re-blur/grow
	 * the text. At UI scale 1.0 the font scale is 1.0, so this is a no-op.
	 */
	private fun adoptFontBaseScale() {
		fontBaseScaleX = font.scaleX
		fontBaseScaleY = font.scaleY
		setAppliedFontScale(fontBaseScaleX, fontBaseScaleY)
	}

	fun setFontSize(size: Int) {
		this.size = size.toFloat()
		updateFont()
	}

	/**
	 * The style for a label, see [MetaLabel].
	 *
	 * @property font
	 * @property fontColor *Optional*
	 * @property background *Optional*
	 * @author Nathan Sweet
	 */
	class LabelStyle(
		var font: BitmapFont,
		var fontColor: Color? = null,
		var background: Drawable? = null,
	) {
		constructor(style: LabelStyle) : this(
			style.font,
			if (style.fontColor != null) Color(style.fontColor) else null,
			style.background,
		)
	}

	companion object {
		private val tempColor = Color()
		private val prefSizeLayout = GlyphLayout()
		private const val MIN_FONT_SIZE = 4f
	}

	init {
		font = metaFontProvider.getFont(size, type)
		adoptFontBaseScale()
		setAlignment(Align.center)
		fontColor = color
		setText(text)
		bitmapFontCache = font.newFontCache()
		fontTracker.markFresh()
		layout()
	}
}

@Suppress("FunctionName")
@OptIn(ExperimentalContracts::class)
inline fun MetaLabel(
	text: CharSequence,
	size: Int = MetaType.BODY,
	color: Color? = Color.WHITE,
	type: FontType = FontType.REGULAR,
	init: MetaLabel.() -> Unit
): MetaLabel {
	contract { callsInPlace(init, InvocationKind.EXACTLY_ONCE) }
	return MetaLabel(text, size, color, type).apply(init)
}

@Suppress("FunctionName")
@OptIn(ExperimentalContracts::class)
inline fun MetaLabel(
	text: CharSequence,
	size: Int,
	color: Color? = Color.WHITE,
	monospace: Boolean = false,
	init: MetaLabel.() -> Unit
): MetaLabel {
	contract { callsInPlace(init, InvocationKind.EXACTLY_ONCE) }
	return MetaLabel(text, size, color, if (monospace) FontType.MONO else FontType.REGULAR).apply(init)
}
