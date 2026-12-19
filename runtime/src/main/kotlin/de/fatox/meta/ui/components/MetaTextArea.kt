package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.scenes.scene2d.Event
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.ui.TextArea
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener.ChangeEvent
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.cursorText
import de.fatox.meta.api.graphics.FontProvider
import de.fatox.meta.api.graphics.FontType
import de.fatox.meta.api.graphics.drawPixelSnapped
import de.fatox.meta.api.graphics.physicalPixelsPerUnit
import de.fatox.meta.api.graphics.snapTextX
import de.fatox.meta.api.graphics.snapTextY
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.reactive.Signal
import de.fatox.meta.reactive.batch
import de.fatox.meta.reactive.signal
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.ui.FontGenerationTracker
import de.fatox.meta.ui.FontRefreshable
import de.fatox.meta.ui.MetaFocusable
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaType

/** Scene2d-native multiline input with Meta validation, TTF styling, and reactive state. */
open class MetaTextArea @JvmOverloads constructor(
	text: String = "",
	private val fontSize: Int = MetaType.BODY,
	private val fontProvider: FontProvider = inject(),
	placeholder: String = "",
	prefRows: Float = DEFAULT_PREF_ROWS,
) : TextArea(text, MetaTextField.textFieldStyle(fontSize, fontProvider, MetaSkin.TEXT_AREA)), MetaFocusable, FontRefreshable {
	private val validators = Array<MetaInputValidator>()
	private val validStyle = style
	private val focusedStyle = MetaSkin.focusedTextFieldStyle(validStyle)
	private val invalidStyle = MetaTextField.textFieldStyle(fontSize, fontProvider, MetaSkin.TEXT_FIELD_ERROR)
	private var metaFocused = false
	private val fontTracker = FontGenerationTracker(fontProvider)
	private val placeholderLayout = GlyphLayout()
	private var metaInitialized = false

	val textValue: Signal<String> = signal(this.text)
	val inputValidValue: Signal<Boolean> = signal(true)
	@Suppress("unused")
	private val textBinding = textValue.subscribe {
		val next = textValue.peek()
		if (next != this.text) setText(next)
	}
	val isInputValid: Boolean get() = inputValidValue.peek()

	var isValidationEnabled: Boolean = true
		set(value) {
			field = value
			validateInput()
		}

	init {
		metaInitialized = true
		setPrefRows(prefRows)
		if (placeholder.isNotEmpty()) setMessageText(placeholder)
		cursorText()
	}

	override fun setMetaFocused(focused: Boolean) {
		// Navigation previews the field. A click or Confirm starts Scene2D's native caret editing.
		metaFocused = focused
		updateStyle()
	}

	private fun updateStyle() {
		val next = when {
			!isInputValid -> invalidStyle
			metaFocused -> focusedStyle
			else -> validStyle
		}
		if (style !== next) style = next
	}

	override fun refreshFont() {
		val font = fontProvider.getFont(fontSize, FontType.REGULAR)
		fontTracker.markFresh()
		validStyle.font = font
		validStyle.messageFont = font
		focusedStyle.font = font
		focusedStyle.messageFont = font
		invalidStyle.font = font
		invalidStyle.messageFont = font
		setStyle(style)
		// Scene2D caches line breaks and the visible row count until its size changes.
		super.sizeChanged()
		invalidateHierarchy()
	}

	override fun setStage(stage: Stage?) {
		super.setStage(stage)
		if (stage != null) refreshFontIfStale()
	}

	private fun refreshFontIfStale() {
		if (metaInitialized) fontTracker.refreshIfStale(this)
	}

	override fun getPrefHeight(): Float {
		refreshFontIfStale()
		return super.getPrefHeight()
	}

	// As in MetaTextField, wait until all listeners have had the chance to veto the edit.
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
		if (!programmaticChangeEvents || textValue.peek() != text) syncTextValue()
	}

	fun setInputValid(valid: Boolean) {
		refreshFontIfStale()
		batch {
			inputValidValue.value = valid
			updateStyle()
		}
	}

	fun addValidator(validator: MetaInputValidator) {
		validators.add(validator)
		validateInput()
	}

	fun getValidators(): Array<MetaInputValidator> = validators

	fun validateInput(): Boolean {
		var valid = true
		if (isValidationEnabled) for (i in 0 until validators.size) valid = validators[i].validateInput(text) && valid
		setInputValid(valid)
		return valid
	}

	private fun syncTextValue() {
		batch {
			validateInput()
			if (textValue.peek() != text) textValue.value = text
		}
	}

	// Vanilla TextArea (via TextField) positions its internal BitmapFontCache straight from this actor's own x/y
	// with no pixel-grid awareness, unlike MetaLabel - snap it so multi-line input stays crisp at every UI scale.
	override fun draw(batch: Batch, parentAlpha: Float) {
		refreshFontIfStale()
		drawPixelSnapped(batch, parentAlpha, style.font.physicalPixelsPerUnit()) { b, a -> super.draw(b, a) }
	}

	override fun drawText(batch: Batch, font: BitmapFont, x: Float, y: Float) {
		val density = font.physicalPixelsPerUnit()
		// TextArea centers its first line inside the line height, then steps whole font lines.
		val offset = (textHeight - font.lineHeight) * 0.5f
		super.drawText(batch, font, batch.snapTextX(x, density), batch.snapTextY(y + offset, density) - offset)
	}

	override fun drawMessageText(batch: Batch, font: BitmapFont, x: Float, y: Float, maxWidth: Float) {
		val message = messageText
		if (message.isNullOrEmpty()) return
		val color = style.messageFontColor ?: font.color
		placeholderLayout.setText(font, message, 0, message.length, color, maxWidth, Align.left, true, null)
		val pixelsPerUnit = font.physicalPixelsPerUnit()
		font.draw(
			batch,
			placeholderLayout,
			batch.snapTextX(x, pixelsPerUnit),
			batch.snapTextY(y, pixelsPerUnit),
		)
	}

	private companion object {
		const val DEFAULT_PREF_ROWS = 4f
	}
}
