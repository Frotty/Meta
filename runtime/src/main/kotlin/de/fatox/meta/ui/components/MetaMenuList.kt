package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.Color
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.scenes.scene2d.utils.Disableable
import de.fatox.meta.api.extensions.cursorPointer
import de.fatox.meta.api.graphics.FontType
import de.fatox.meta.injection.MetaInject.Companion.inject
import de.fatox.meta.input.MetaUiAction
import de.fatox.meta.reactive.Disposable
import de.fatox.meta.reactive.ReactiveScope
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.computed
import de.fatox.meta.reactive.untracked
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaFocusable
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaType
import de.fatox.meta.ui.MetaUiActionHandler
import de.fatox.meta.ui.UiControlHelper
import de.fatox.meta.ui.installPressSquish

/** Dimensions in UI units. The marker reserves the same space on every row. */
data class MetaMenuStyle(
	val fontSize: Int = MetaType.HEADING,
	val fontType: FontType = FontType.BOLD,
	val textColor: Color = MetaColor.TEXT,
	val selectedColor: Color = MetaColor.ACCENT,
	val markerWidth: Float = MetaSpacing.XS,
	val markerHeight: Float = fontSize.toFloat(),
	val markerGap: Float = MetaSpacing.SM,
	val rowGap: Float = MetaSpacing.SM,
	val alignment: MetaFlexAlign = MetaFlexAlign.CENTER,
)

/**
 * A vertical game menu. The screen owns [selected] and writes it from [onSelect]. Pointer entry, clicks
 * and directional input share the same cursor. Changing [selected] moves that cursor only when a row
 * already owns focus. [onActivate] receives a row index on click or confirm.
 *
 * [style] can read responsive values. Supply a fresh [marker] per row to use game art. [rowName] assigns
 * stable actor names independent of translated labels. Call [takeFocus] when opening the menu and
 * [releaseFocus] when covering it. Set [confineFocus] to false to keep the surrounding navigation context.
 * Register the list with the owning screen's [ReactiveScope].
 */
open class MetaMenuList(
	private val entries: ReactiveValue<List<String>>,
	private val selected: ReactiveValue<Int>,
	style: () -> MetaMenuStyle = { MetaMenuStyle() },
	private val onSelect: (Int) -> Unit,
	private val onActivate: (Int) -> Unit,
	private val enabled: ReactiveValue<Boolean>? = null,
	private val marker: ((Int) -> Actor)? = null,
	private val rowName: (Int) -> String? = { null },
	private val wrapNavigation: Boolean = true,
	private val confineFocus: Boolean = true,
	private val controls: UiControlHelper = inject(),
) : MetaFlexBox(direction = MetaFlexDirection.COLUMN, align = MetaFlexAlign.STRETCH), Disposable {
	private val appearance = computed(compute = style)
	private var appliedStyle: MetaMenuStyle? = null
	private var bindings: ReactiveScope? = null
	private var reportedRow: MenuRow? = null
	private var disposed = false

	init {
		setTransform(false)
		// A screen can change language or scale during layout before its first stage attachment.
		bind()
	}

	override fun setStage(stage: Stage?) {
		if (stage === this.stage) return
		if (this.stage != null) unbind()
		super.setStage(stage)
		if (stage != null && !disposed && bindings == null) bind()
	}

	private fun bind() {
		val scope = ReactiveScope()
		bindings = scope
		scope.effect("MetaMenuList.rows") {
			val items = entries()
			val current = appearance()
			untracked { updateRows(items, current) }
		}
		scope.effect("MetaMenuList.selection") { applySelection(selected(), enabled?.value != false) }
		scope.subscribe(controls.focusedActor) {
			val focused = controls.focusedActor.value as? MenuRow
			reportedRow = focused?.takeIf { it.parent === this }
			reportedRow?.let { onSelect(it.index) }
		}
	}

	fun rowAt(index: Int): Actor = children[index]

	fun takeFocus() {
		if (children.size > 0) focusRow(untracked { selected() }.coerceIn(0, children.size - 1))
	}

	fun focusRow(index: Int) {
		val row = availableRow(index) ?: return
		if (confineFocus) controls.focusFirstIn(this, row) else controls.selectedActor = row
	}

	fun releaseFocus() = controls.clearFocusIfInside(this)

	/** Activate a visible choice through the same focus and enabled checks as a click. */
	fun activate(index: Int) {
		val row = availableRow(index) ?: return
		controls.focusFromPointer(row)
		// A modal can reject focus, and onSelect can replace the menu synchronously.
		if (controls.selectedActor === row && availableRow(index) === row) onActivate(index)
	}

	private fun availableRow(index: Int): MenuRow? {
		if (disposed || stage == null || index !in 0 until children.size) return null
		val row = children[index] as MenuRow
		return if (row.isDisabled || !row.ascendantsVisible()) null else row
	}

	private fun updateRows(items: List<String>, current: MetaMenuStyle) {
		val previous = appliedStyle
		appliedStyle = current
		mainGap = current.rowGap
		// Equal hit widths keep spatial navigation from skipping a long title between two short ones.
		val placement = when (current.alignment) {
			MetaFlexAlign.CENTER -> MetaFlexJustify.CENTER
			MetaFlexAlign.END -> MetaFlexJustify.END
			else -> MetaFlexJustify.START
		}
		val rebuild = items.size != children.size || previous?.fontType != current.fontType
		val restore = rebuild && controls.selectedActor.parent === this
		if (rebuild) {
			if (restore) releaseFocus()
			clearChildren()
		}
		for (index in items.indices) {
			val row = if (rebuild) MenuRow(index, items[index], current).also { addItem(it) }
				else children[index] as MenuRow
			row.name = rowName(index)
			row.label.setText(items[index])
			if (!rebuild && previous.fontSize != current.fontSize) row.label.setFontSize(current.fontSize)
			row.mainGap = current.markerGap
			row.justify = placement
			row.configure(row.indicator, basisWidth = current.markerWidth, basisHeight = current.markerHeight, shrink = 0f)
			if (marker == null) row.indicator.color.set(current.selectedColor)
		}
		applySelection(selected(), enabled?.value != false)
		if (restore) takeFocus()
	}

	private fun applySelection(active: Int, available: Boolean) {
		val current = appliedStyle ?: return
		for (index in 0 until children.size) {
			val row = children[index] as MenuRow
			row.isDisabled = !available
			row.indicator.isVisible = index == active
			row.label.color.set(if (index == active && available) current.selectedColor else current.textColor)
		}
		if (!available) {
			releaseFocus()
			return
		}
		// A selection derived from focus can change before onSelect receives an incoming pointer or
		// navigation event. Only move a cursor already delivered to the owner, keeping its focus root.
		val cursor = reportedRow ?: return
		if (controls.selectedActor === cursor && cursor.index != active) {
			val next = availableRow(active) ?: return
			controls.selectedActor = next
		}
	}

	private fun unbind() {
		bindings?.dispose()
		bindings = null
		reportedRow = null
		releaseFocus()
	}

	override fun dispose() {
		if (disposed) return
		disposed = true
		unbind()
		for (index in 0 until children.size) (children[index] as MenuRow).isDisabled = true
	}

	private inner class MenuRow(val index: Int, text: String, style: MetaMenuStyle) :
		MetaFlexBox(align = MetaFlexAlign.CENTER), MetaFocusable, MetaUiActionHandler, Disableable {
		val indicator = marker?.invoke(index) ?: Image(MetaSkin.skin().getDrawable(MetaSkin.COLOR_FILL))
		val label = MetaLabel(text, style.fontSize, Color.WHITE, style.fontType)

		init {
			setTransform(false)
			indicator.touchable = Touchable.disabled
			label.touchable = Touchable.disabled
			label.setEllipsis(true)
			addItem(indicator)
			addItem(label, minWidth = 0f)
			cursorPointer()
			installPressSquish { !isDisabled }
			addListener(object : ClickListener() {
				override fun enter(event: InputEvent, x: Float, y: Float, pointer: Int, fromActor: Actor?) {
					if (pointer == -1 && !isDisabled) controls.focusFromPointer(this@MenuRow)
				}

				override fun clicked(event: InputEvent, x: Float, y: Float) {
					if (parent === this@MetaMenuList) activate(index)
				}
			})
		}

		override fun isDisabled(): Boolean = touchable == Touchable.disabled

		override fun setDisabled(disabled: Boolean) {
			touchable = if (disabled) Touchable.disabled else Touchable.enabled
		}

		// The indicator follows the helper's reactive focus even on a renderer without a focus overlay.
		override fun setMetaFocused(focused: Boolean) = Unit

		override fun handleMetaUiAction(action: MetaUiAction): Boolean {
			if (!wrapNavigation || isDisabled || parent !== this@MetaMenuList) return false
			val last = this@MetaMenuList.children.size - 1
			when {
				action == MetaUiAction.NAVIGATE_UP && index == 0 -> focusRow(last)
				action == MetaUiAction.NAVIGATE_DOWN && index == last -> focusRow(0)
				else -> return false
			}
			return true
		}
	}
}
