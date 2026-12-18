package de.fatox.meta.ui.components

import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.GlyphLayout
import com.badlogic.gdx.scenes.scene2d.ui.List
import com.badlogic.gdx.scenes.scene2d.ui.SelectBox
import com.badlogic.gdx.scenes.scene2d.ui.SelectBox.SelectBoxScrollPane
import com.badlogic.gdx.scenes.scene2d.ui.SelectBox.SelectBoxStyle
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import de.fatox.meta.api.graphics.FontProvider
import de.fatox.meta.api.graphics.FontType
import de.fatox.meta.api.graphics.physicalPixelsPerUnit
import de.fatox.meta.api.graphics.snapTextX
import de.fatox.meta.api.graphics.snapTextY
import de.fatox.meta.api.extensions.cursorPointer
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.reactive.Signal
import de.fatox.meta.reactive.signal
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.ui.FontGenerationTracker
import de.fatox.meta.ui.FontRefreshable
import de.fatox.meta.ui.MetaFocusable
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaType
import de.fatox.meta.ui.UiControlHelper

open class MetaSelectBox<T>(private val fontSize: Int = MetaType.BODY) : SelectBox<T>(MetaSkin.skin()), MetaFocusable, FontRefreshable {

	private val uiControlHelper: UiControlHelper = inject()
	private var releaseNavigation: (() -> Unit)? = null
	private val fontProvider: FontProvider = inject()
	private val fontTracker = FontGenerationTracker(fontProvider)
	private var fontReady = false
	private val focusStyle: MetaSelectBoxFocusStyle<T>
	val selectedValue: Signal<T?> = signal(selected)
	val dropdownOpenValue: Signal<Boolean> = signal(false)
	@Suppress("unused")
	private val selectedBinding = selectedValue.subscribe {
		val desired = selectedValue.peek()
		if (selected != desired) setSelected(desired)
	}
	private val chevronDown = MetaIconDrawable("ri-arrow-down-s-line", CHEVRON_SIZE, MetaColor.TEXT_MUTED.cpy())
	private val chevronUp = MetaIconDrawable("ri-arrow-up-s-line", CHEVRON_SIZE, MetaColor.TEXT_MUTED.cpy())

	init {
		val skin = MetaSkin.skin()
		// Clone before mutating - never write into the shared skin style (see MetaTextField for the pattern).
		val baseStyle = if (skin.has(MetaSkin.SELECT_BOX, SelectBoxStyle::class.java)) {
			skin.get(MetaSkin.SELECT_BOX, SelectBoxStyle::class.java)
		} else {
			style
		}
		style = SelectBoxStyle(baseStyle)
		list.style = List.ListStyle(style.listStyle)
		val font = fontProvider.getFont(fontSize, FontType.REGULAR)
		style.font = font
		// Set the font on style.listStyle (not just the list's current clone): focusStyle re-clones list.style from
		// style.listStyle on every apply(), so the dropdown would otherwise fall back to the skin's baked font.
		style.listStyle.font = font
		list.style.font = font
		focusStyle = MetaSelectBoxFocusStyle(this, style, MetaSkin::focusedSelectBoxStyle)
		focusStyle.install(style)
		fontReady = true
		addListener(object : ChangeListener() {
			override fun changed(event: ChangeEvent, actor: Actor) {
				selectedValue.value = selected
			}
		})
		cursorPointer()
	}

	override fun drawItem(batch: Batch, font: BitmapFont, item: T?, x: Float, y: Float, width: Float): GlyphLayout {
		// Vanilla SelectBox positions the selected-item text straight from x/y with no pixel-grid awareness.
		val pixelsPerUnit = font.physicalPixelsPerUnit()
		return super.drawItem(
			batch, font, item,
			batch.snapTextX(x, pixelsPerUnit),
			batch.snapTextY(y, pixelsPerUnit),
			(width - CHEVRON_RESERVED_WIDTH).coerceAtLeast(0f),
		)
	}

	/**
	 * The dropdown's own [List] draws its rows via vanilla `List.drawItem`, with the same unsnapped-position gap
	 * [drawItem] above fixes for the closed box - apply the identical snap via the two hooks gdx ships for exactly
	 * this (customizing the popup's scroll pane / list) instead of reimplementing the popup.
	 */
	override fun newScrollPane(): SelectBoxScrollPane<T> {
		return object : SelectBoxScrollPane<T>(this@MetaSelectBox) {
			private val edgeFade = ScrollEdgeFade()

			override fun clipBegin(x: Float, y: Float, width: Float, height: Float): Boolean {
				edgeFade.clip.set(x, y, width, height)
				return super.clipBegin(x, y, width, height)
			}

			override fun drawChildren(batch: Batch, parentAlpha: Float) = edgeFade.draw(this, batch) {
				super.drawChildren(batch, parentAlpha)
			}

			override fun setStage(stage: Stage?) {
				val removedWhileOpen = this.stage != null && stage == null && list.isTouchable
				super.setStage(stage)
				if (removedWhileOpen) {
					// Scene2D removes its stage listeners on detach but does not run onHide.
					list.touchable = Touchable.disabled
					finishClosing()
				}
			}

			override fun newList(): List<T> {
				return object : List<T>(this@MetaSelectBox.style.listStyle) {
					// Scene2D installs this listener on the stage while the popup is open. Follow keyboard
					// selection here so hovering a clipped row with the pointer never moves it under the mouse.
					private val keys = super.getKeyListener()
					private val scrollingKeys = object : InputListener() {
						override fun keyDown(event: InputEvent, keycode: Int): Boolean {
							val handled = keys.keyDown(event, keycode)
							if (handled) revealSelectedRow()
							return handled
						}

						override fun keyTyped(event: InputEvent, character: Char): Boolean {
							val previous = list.selected
							val handled = keys.keyTyped(event, character)
							if (list.selected !== previous) revealSelectedRow()
							return handled
						}
					}

					init {
						cursorPointer()
					}

					override fun getKeyListener(): InputListener = scrollingKeys

					override fun toString(obj: T): String = this@MetaSelectBox.toString(obj)

					override fun validate() {
						// The popup is attached directly to the stage and can validate independently of the box.
						refreshFontIfStale()
						super.validate()
					}

					override fun drawItem(batch: Batch, font: BitmapFont, index: Int, item: T, x: Float, y: Float, width: Float): GlyphLayout {
						val pixelsPerUnit = font.physicalPixelsPerUnit()
						return super.drawItem(
							batch, font, index, item,
							batch.snapTextX(x, pixelsPerUnit),
							batch.snapTextY(y, pixelsPerUnit),
							width,
						)
					}
				}
			}
		}
	}

	override fun validate() {
		refreshFontIfStale()
		super.validate()
	}

	override fun layout() {
		refreshFontIfStale()
		super.layout()
	}

	override fun getMaxSelectedPrefWidth(): Float {
		refreshFontIfStale()
		return super.getMaxSelectedPrefWidth()
	}

	override fun draw(batch: Batch, parentAlpha: Float) {
		super.draw(batch, parentAlpha)
		val drawable = if (dropdownOpenValue.peek()) chevronUp else chevronDown
		drawable.draw(
			batch,
			x + width - CHEVRON_RIGHT_PAD - CHEVRON_SIZE,
			y + (height - CHEVRON_SIZE) * 0.5f,
			CHEVRON_SIZE.toFloat(),
			CHEVRON_SIZE.toFloat(),
		)
	}

	override fun setMetaFocused(focused: Boolean) {
		focusStyle.setFocused(focused)
	}

	/** Re-fetches the font into the (cloned) box + dropdown-list styles after a UI-scale change. */
	override fun refreshFont() {
		val font = fontProvider.getFont(fontSize, FontType.REGULAR)
		fontTracker.markFresh()
		focusStyle.refreshFont(font)
		invalidateHierarchy()
	}

	private fun refreshFontIfStale() {
		// The SelectBox constructor measures the widget before its popup and Meta styles exist.
		if (fontReady) fontTracker.refreshIfStale(this)
	}

	/** Self-heal on (re)attach: a box that was detached during a UI-scale change holds a disposed font. */
	override fun setStage(stage: Stage?) {
		if (stage == null && dropdownOpenValue.peek()) hideScrollPane()
		super.setStage(stage)
		if (stage != null) refreshFontIfStale()
	}

	override fun showScrollPane() {
		refreshFontIfStale()
		super.showScrollPane()
		val popup = scrollPane
		if (popup.stage == null || !popup.list.isTouchable || releaseNavigation != null) return
		releaseNavigation = uiControlHelper.focusTransientControls(popup, useHelperFocus = false, onBack = ::hideScrollPane)
		dropdownOpenValue.value = true
	}

	override fun onShow(scrollPane: Actor, below: Boolean) {
		super.onShow(scrollPane, below)
		// Scene2D has already chosen the side and placed the popup flush against the field. Use spare
		// space first, then shorten a stage-constrained popup without cutting into its last full row.
		val popup = this.scrollPane
		val spare = (if (below) popup.y else popup.stage.height - popup.top).coerceAtLeast(0f)
		val gap = minOf(MetaSpacing.XS, spare + (popup.scrollHeight - list.itemHeight).coerceAtLeast(0f))
		popup.y += if (below) -minOf(spare, gap) else gap
		if (spare < gap) {
			popup.height -= gap - spare
			popup.validate()
			revealSelectedRow()
		}
	}

	private fun revealSelectedRow() {
		val popup = scrollPane
		val index = list.selectedIndex
		if (!popup.isScrollY || index < 0) return
		val rowHeight = list.itemHeight
		val top = list.height - (list.style.background?.topHeight ?: 0f) - index * rowHeight
		popup.revealBounds(0f, top - rowHeight, list.width, top)
	}

	override fun onHide(scrollPane: Actor?) {
		super.onHide(scrollPane)
		finishClosing()
	}

	private fun finishClosing() {
		val release = releaseNavigation
		releaseNavigation = null
		release?.invoke()
		dropdownOpenValue.value = false
	}

	override fun setSelected(item: T?) {
		super.setSelected(item)
		selectedValue.value = selected
	}

	override fun setSelectedIndex(index: Int) {
		super.setSelectedIndex(index)
		selectedValue.value = selected
	}

	private companion object {
		const val CHEVRON_SIZE = 18
		const val CHEVRON_RIGHT_PAD = 8f
		const val CHEVRON_RESERVED_WIDTH = 30f
	}
}
