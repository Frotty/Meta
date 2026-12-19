package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.scenes.scene2d.Event
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.TextField
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener.ChangeEvent
import de.fatox.meta.api.graphics.FontProvider
import de.fatox.meta.api.graphics.FontType
import de.fatox.meta.api.graphics.drawPixelSnapped
import de.fatox.meta.api.graphics.physicalPixelsPerUnit
import de.fatox.meta.api.graphics.snapTextX
import de.fatox.meta.api.graphics.snapTextY
import de.fatox.meta.api.extensions.cursorText
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.reactive.Signal
import de.fatox.meta.reactive.signal
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.ui.FontGenerationTracker
import de.fatox.meta.ui.FontRefreshable
import de.fatox.meta.ui.MetaFocusable
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaType

/**
 * Text input using Meta's generated field drawables and TTF font. Prefer this over raw scene2d fields.
 */
open class MetaTextField @JvmOverloads constructor(
	text: String = "",
	size: Int = MetaType.BODY,
	fontProvider: FontProvider = inject(),
	placeholder: String = "",
	styleName: String = MetaSkin.TEXT_FIELD,
) : TextField(text, textFieldStyle(size, fontProvider, styleName)), MetaFocusable, FontRefreshable {
	private val focusStyle = MetaTextFieldFocusStyle(this, style, MetaSkin::focusedTextFieldStyle)
	private var metaInitialized = false
	private val fontSize = size
	private val fontProvider = fontProvider
	private val fontTracker = FontGenerationTracker(fontProvider)

	val textValue: Signal<String> = signal(this.text)
	val disabledValue: Signal<Boolean> = signal(isDisabled)
	@Suppress("unused")
	private val textBinding = textValue.subscribe {
		val next = textValue.peek()
		if (next != this.text) setText(next)
	}
	@Suppress("unused")
	private val disabledBinding = disabledValue.subscribe { setDisabled(disabledValue.peek()) }

	var isFocusBorderEnabled: Boolean = true
		set(value) {
			field = value
			focusStyle.setFocusEnabled(value)
		}

	init {
		metaInitialized = true
		if (placeholder.isNotEmpty()) setMessageText(placeholder)
		cursorText()
	}

	protected fun installMetaTextFieldStyle(style: TextFieldStyle) {
		focusStyle.install(style, isFocusBorderEnabled)
	}

	/** Re-fetches the font into the (cloned) normal/focused styles after a UI-scale change. */
	override fun refreshFont() {
		val font = fontProvider.getFont(fontSize, FontType.REGULAR)
		fontTracker.markFresh()
		focusStyle.refreshFont(font)
		invalidateHierarchy()
	}

	/** Self-heal on (re)attach: a field that was detached during a UI-scale change holds a disposed font. */
	override fun setStage(stage: Stage?) {
		super.setStage(stage)
		if (stage != null) refreshFontIfStale()
	}

	internal fun refreshFontIfStale() {
		// Scene2D calls setText and getPrefHeight before the Meta styles and tracker are initialized.
		if (metaInitialized) fontTracker.refreshIfStale(this)
	}

	override fun getPrefHeight(): Float {
		refreshFontIfStale()
		return super.getPrefHeight()
	}

	override fun setMetaFocused(focused: Boolean) {
		focusStyle.setFocused(focused)
	}

	// Scene2D puts the proposed text in the field before firing the event. A listener anywhere
	// along the propagation path can still cancel it, in which case Scene2D restores the old text.
	override fun fire(event: Event): Boolean {
		val cancelled = super.fire(event)
		if (event is ChangeEvent && !cancelled && metaInitialized) syncTextValue()
		return cancelled
	}

	override fun setText(str: String) {
		refreshFontIfStale()
		super.setText(str)
		if (metaInitialized) syncProgrammaticEdit()
	}

	override fun appendText(str: String?) {
		refreshFontIfStale()
		super.appendText(str)
		syncProgrammaticEdit()
	}

	override fun cut() {
		refreshFontIfStale()
		super.cut()
		syncProgrammaticEdit()
	}

	private fun syncProgrammaticEdit() {
		// With events enabled, fire already published an accepted change. A signal write may
		// still need correcting when the input was filtered or the change was rejected.
		if (!programmaticChangeEvents || textValue.peek() != text) syncTextValue()
	}

	override fun setDisabled(disabled: Boolean) {
		super.setDisabled(disabled)
		disabledValue.value = disabled
	}

	// Vanilla TextField positions its internal BitmapFontCache (background, text, cursor, selection) straight from
	// this actor's own x/y with no pixel-grid awareness, unlike MetaLabel - snap the whole thing together so it's
	// crisp regardless of what fractional position layout/HiDPI scaling produced.
	override fun draw(batch: Batch, parentAlpha: Float) {
		refreshFontIfStale()
		drawPixelSnapped(batch, parentAlpha, style.font.physicalPixelsPerUnit()) { b, a -> super.draw(b, a) }
	}

	override fun drawText(batch: Batch, font: BitmapFont, x: Float, y: Float) {
		val density = font.physicalPixelsPerUnit()
		// TextField adds textOffset after this hook for alignment and horizontal scrolling.
		super.drawText(batch, font, batch.snapTextX(x + textOffset, density) - textOffset, batch.snapTextY(y, density))
	}

	override fun drawMessageText(batch: Batch, font: BitmapFont, x: Float, y: Float, maxWidth: Float) {
		val density = font.physicalPixelsPerUnit()
		super.drawMessageText(batch, font, batch.snapTextX(x, density), batch.snapTextY(y, density), maxWidth)
	}

	internal open fun syncTextValue() {
		val current = text
		if (textValue.peek() != current) textValue.value = current
	}

	companion object {
		fun textFieldStyle(
			size: Int = MetaType.BODY,
			fontProvider: FontProvider = inject(),
			styleName: String = MetaSkin.TEXT_FIELD,
		): TextFieldStyle {
			val skin = MetaSkin.skin()
			val baseStyle = if (skin.has(styleName, TextFieldStyle::class.java)) {
				skin.get(styleName, TextFieldStyle::class.java)
			} else {
				skin.get(TextFieldStyle::class.java)
			}
			val font = fontProvider.getFont(size, FontType.REGULAR)
			return TextFieldStyle(baseStyle).apply {
				this.font = font
				messageFont = font
			}
		}
	}
}
