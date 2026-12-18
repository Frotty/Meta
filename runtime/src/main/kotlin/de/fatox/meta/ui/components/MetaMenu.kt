package de.fatox.meta.ui.components

import com.badlogic.gdx.math.Vector2
import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.InputListener
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.ui.Cell
import com.badlogic.gdx.scenes.scene2d.ui.Image
import com.badlogic.gdx.scenes.scene2d.ui.Table
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.scenes.scene2d.utils.Drawable
import com.badlogic.gdx.utils.Align
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.cursorPointer
import de.fatox.meta.injection.MetaInject.Companion.injectOrNull
import de.fatox.meta.reactive.Signal
import de.fatox.meta.reactive.signal
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaFocusable
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaType
import de.fatox.meta.ui.UiControlHelper

/** Scene2d-native menu coordinator. Exactly one menu owns the active state. */
class MetaMenuBar {
	val table: Table = MetaTable().apply {
		background = MetaSkin.skin().getDrawable("meta.menu.bar")
		pad(MetaSpacing.XS, MetaSpacing.SM, MetaSpacing.XS, MetaSpacing.SM)
		defaults().padRight(MetaSpacing.XS)
		left()
	}
	val activeMenuValue: Signal<MetaMenu?> = signal(null)
	private val menus = Array<MetaMenu>()

	fun addMenu(menu: MetaMenu) {
		if (menus.contains(menu, true)) return
		menus.add(menu)
		menu.attach(this)
		table.add(menu.openButton)
	}

	fun removeMenu(menu: MetaMenu): Boolean {
		if (!menus.removeValue(menu, true)) return false
		if (activeMenuValue.peek() === menu) closeMenu()
		table.removeActor(menu.openButton)
		menu.attach(null)
		return true
	}

	fun closeMenu() {
		setActiveMenu(null)
	}

	internal fun toggle(menu: MetaMenu) {
		setActiveMenu(if (activeMenuValue.peek() === menu) null else menu)
	}

	internal fun switchOnHover(menu: MetaMenu) {
		if (activeMenuValue.peek() != null && activeMenuValue.peek() !== menu) setActiveMenu(menu)
	}

	private fun setActiveMenu(menu: MetaMenu?) {
		val previous = activeMenuValue.peek()
		if (previous === menu) return
		previous?.hidePopup()
		activeMenuValue.value = menu
		menu?.showBelowButton()
	}
}

/** Popup menu usable both from a [MetaMenuBar] and as a context menu through [showMenu]. */
class MetaMenu @JvmOverloads constructor(
	val title: String,
	fontSize: Int = MetaType.BODY,
) : MetaTable() {
	internal val openButton: MenuHeaderButton = object : MenuHeaderButton(title, fontSize) {
		override fun setStage(stage: Stage?) {
			super.setStage(stage)
			if (stage == null && menuBar?.activeMenuValue?.peek() === this@MetaMenu) hidePopup()
		}
	}.apply {
		addListener(object : InputListener() {
			override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int): Boolean {
				if (pointer != 0 || button != 0) return false
				menuBar?.toggle(this@MetaMenu)
				event.stop()
				return true
			}

			override fun enter(event: InputEvent, x: Float, y: Float, pointer: Int, fromActor: Actor?) {
				if (pointer == -1) menuBar?.switchOnHover(this@MetaMenu)
			}
		})
	}
	val openValue: Signal<Boolean> = signal(false)
	private var menuBar: MetaMenuBar? = null
	private var shownStage: Stage? = null
	private var releaseNavigation: (() -> Unit)? = null
	private val anchorPosition = Vector2()
	private val buttonPosition = Vector2()
	private var anchorButton: Actor? = null
	private var stageWidth = 0f
	private var stageHeight = 0f
	private var overflow: Overflow? = null
	private class Overflow {
		val rows = MetaTable()
		val pane = MetaScrollPane(rows).apply { setScrollingDisabled(true, false) }
	}

	private val outsideListener = object : InputListener() {
		override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, button: Int): Boolean {
			if (!event.target.isDescendantOf(this@MetaMenu) && !event.target.isDescendantOf(anchorButton ?: openButton)) {
				menuBar?.closeMenu() ?: hidePopup()
			}
			return false
		}
	}

	init {
		background = MetaSkin.skin().getDrawable(MetaSkin.DROPDOWN)
		pad(MetaSpacing.XS)
		defaults().growX()
		touchable = Touchable.enabled
	}

	fun addItem(item: MetaMenuItem) {
		item.owner = this
		addRow(item)
	}

	/** A labeled toggle stays open so several options can be changed together. */
	fun addItem(toggle: MetaCheckBox) {
		addRow(toggle)
	}

	fun addSeparator() {
		addRow(MetaSeparator())
	}

	private fun addRow(actor: Actor) {
		(overflow?.rows ?: this).addMenuRow(actor)
		if (shownStage == null) pack() else repackPopup()
	}

	private fun Table.addMenuRow(actor: Actor) {
		if (actor is MetaCheckBox) {
			add(actor).minWidth(0f).growX().pad(MetaSpacing.XS, MetaSpacing.SM, MetaSpacing.XS, MetaSpacing.SM).row()
		} else if (actor is MetaSeparator) {
			add(actor).height(1f).fillX()
				.padLeft(SEPARATOR_INSET).padRight(SEPARATOR_INSET)
				.padTop(MetaSpacing.XXS).padBottom(MetaSpacing.XXS).row()
		} else {
			add(actor).minWidth(0f).growX().row()
		}
	}

	fun showMenu(stage: Stage, x: Float, y: Float) {
		showPopup(stage, x, y)
	}

	internal fun attach(bar: MetaMenuBar?) {
		menuBar = bar
		if (bar == null) hidePopup()
	}

	internal fun showBelowButton(button: Actor = openButton) {
		val stage = button.stage ?: return
		button.localToStageCoordinates(anchorPosition.set(0f, 0f))
		showPopup(stage, anchorPosition.x, anchorPosition.y, button)
	}

	private fun showPopup(stage: Stage, anchorX: Float, anchorY: Float, button: Actor? = null) {
		// Repositioning this menu must not clear the bar's active-menu ownership. Losing that ownership here meant
		// every subsequent header click opened another popup without closing the previous one.
		clearPopupPresentation()
		super.remove()
		anchorPosition.set(anchorX, anchorY)
		anchorButton = button
		shownStage = stage
		stage.addActor(this)
		repackPopup()
		stage.root.addCaptureListener(outsideListener)
		openValue.value = true
		openButton.active = true
		toFront()
		releaseNavigation = injectOrNull<UiControlHelper>()?.focusTransientControls(this, onBack = ::closeFromItem)
	}

	override fun act(delta: Float) {
		super.act(delta)
		val stage = shownStage ?: return
		val button = anchorButton
		button?.localToStageCoordinates(buttonPosition.setZero())
		if (stage.width != stageWidth || stage.height != stageHeight ||
			button != null && buttonPosition != anchorPosition) {
			if (button != null) anchorPosition.set(buttonPosition)
			repackPopup()
		}
	}

	internal fun repackPopup() {
		val stage = stage ?: return
		if (shownStage !== stage) return
		stageWidth = stage.width
		stageHeight = stage.height
		val naturalHeight = overflow?.let { it.rows.prefHeight + padTop + padBottom } ?: prefHeight
		val below = anchorPosition.y.coerceIn(0f, stageHeight)
		val above = (stageHeight - below - (anchorButton?.height ?: 0f)).coerceAtLeast(0f)
		val openDown = naturalHeight <= below || below >= above
		val available = if (openDown) below else above
		if (naturalHeight > available && overflow == null) {
			val region = Overflow()
			moveRows(this, region.rows)
			add(region.pane).minSize(0f).grow()
			overflow = region
		} else if (naturalHeight <= available) {
			restoreRows()
		}
		val naturalWidth = overflow?.let {
			val style = it.pane.style
			val bar = maxOf(style.vScroll?.minWidth ?: 0f, style.vScrollKnob?.minWidth ?: 0f)
			it.rows.prefWidth + MetaSpacing.SM + bar + padLeft + padRight
		} ?: prefWidth
		setSize(minOf(stageWidth, naturalWidth), minOf(naturalHeight, available))
		setPosition(anchorPosition.x.coerceIn(0f, stageWidth - width), if (openDown) below - height else stageHeight - above)
		validate()
		if (overflow != null) {
			val selected = injectOrNull<UiControlHelper>()?.selectedActor
			if (selected != null && selected.isDescendantOf(this)) selected.scrollIntoView(buttonPosition)
		}
	}

	// Keep the menu itself as the stage popup and navigation root. Only change the rows' parent
	// when crossing the overflow threshold, preserving item identity, listeners and shortcuts.
	private fun moveRows(from: Table, to: Table) {
		val children = from.children
		val count = children.size
		val snapshot = children.begin()
		try {
			from.clearChildren()
			for (i in 0 until count) to.addMenuRow(snapshot[i])
		} finally {
			children.end()
		}
	}

	private fun restoreRows() {
		val region = overflow ?: return
		overflow = null
		clearChildren()
		moveRows(region.rows, this)
	}

	override fun clearChildren(unfocus: Boolean) {
		overflow = null
		super.clearChildren(unfocus)
	}

	internal fun hidePopup() {
		clearPopupState()
		super.remove()
	}

	override fun remove(): Boolean {
		clearPopupState()
		return super.remove()
	}

	override fun setStage(stage: Stage?) {
		val detached = stage == null && shownStage != null
		super.setStage(stage)
		if (detached) clearPopupState()
	}

	private fun clearPopupState() {
		clearPopupPresentation()
		val bar = menuBar
		if (bar?.activeMenuValue?.peek() === this) bar.activeMenuValue.value = null
	}

	private fun clearPopupPresentation() {
		releaseNavigation?.invoke()
		releaseNavigation = null
		shownStage?.root?.removeCaptureListener(outsideListener)
		shownStage = null
		anchorButton = null
		openValue.value = false
		openButton.active = false
		restoreRows()
	}

	internal fun closeFromItem() {
		menuBar?.closeMenu() ?: hidePopup()
	}

	private fun Actor?.isDescendantOf(ancestor: Actor): Boolean {
		var current = this
		while (current != null) {
			if (current === ancestor) return true
			current = current.parent
		}
		return false
	}

	private companion object {
		const val SEPARATOR_INSET = 3f
	}
}

/** TTF menu entry with an optional Remix icon and input shortcut hint. */
class MetaMenuItem private constructor(
	text: String,
	icon: Drawable?,
	fontSize: Int,
) : Button(menuItemStyle()), MetaFocusable {
	// Draw focus with the row so scrolling clips the highlight along with its label.
	private val focusStyle = MetaButtonFocusStyle(this, style) { base ->
		ButtonStyle(base).apply {
			up = MetaSkin.skin().optional("meta.menu.item.focus", Drawable::class.java) ?: base.down
			over = up
		}
	}

	override fun setMetaFocused(focused: Boolean) = focusStyle.setFocused(focused)

	val disabledValue: Signal<Boolean> = signal(false)
	@Suppress("unused")
	private val disabledBinding = disabledValue.subscribe { setDisabled(disabledValue.peek()) }
	internal var owner: MetaMenu? = null
	private val label = MetaLabel(text, fontSize, MetaColor.TEXT).apply {
		setAlignment(Align.left)
		setEllipsis(true)
	}
	private val shortcutCell: Cell<Actor>
	private var shortcutPrompt: MetaInputPrompt? = null

	/**
	 * Ordered glyphs for the trailing shortcut hint. Set from the owning view's reactive effect to reflect
	 * rebinding or a device change. An empty list hides the hint. Shortcut execution stays with the input owner.
	 */
	var shortcutGlyphs: List<MetaInputGlyph> = emptyList()
		set(value) {
			if (field == value) return
			field = value.toList()
			if (field.isEmpty()) {
				shortcutCell.setActor(null)
				shortcutCell.padRight(0f)
			} else {
				val prompt = shortcutPrompt ?: MetaInputPrompt(emptyList(), "", MetaType.CAPTION).apply {
					touchable = Touchable.disabled
					color.a = if (this@MetaMenuItem.isDisabled) DISABLED_SHORTCUT_ALPHA else 1f
					shortcutPrompt = this
				}
				prompt.setGlyphs(field)
				shortcutCell.setActor(prompt)
				shortcutCell.padRight(MetaSpacing.SM)
			}
			invalidateHierarchy()
			owner?.repackPopup()
		}

	@JvmOverloads
	constructor(text: String, fontSize: Int = MetaType.BODY) : this(text, null, fontSize)

	@JvmOverloads
	constructor(text: String, icon: String, size: Int = 18, fontSize: Int = MetaType.BODY) :
		this(text, MetaIconDrawable(icon, size), fontSize)

	init {
		left()
		if (icon != null) add(Image(icon)).size(icon.minWidth, icon.minHeight).padLeft(MetaSpacing.SM).padRight(MetaSpacing.XS)
		else add().width(MetaSpacing.SM)
		add(label).left().minWidth(0f).growX().padRight(MetaSpacing.SM)
		shortcutCell = add().right()
		cursorPointer()
		addListener(object : ClickListener() {
			override fun clicked(event: InputEvent, x: Float, y: Float) {
				if (!isDisabled) owner?.closeFromItem()
			}
		})
	}

	override fun setDisabled(disabled: Boolean) {
		super.setDisabled(disabled)
		touchable = if (disabled) Touchable.disabled else Touchable.enabled
		disabledValue.value = disabled
		label.color.set(if (disabled) MetaColor.TEXT_DISABLED else MetaColor.TEXT)
		shortcutPrompt?.color?.a = if (disabled) DISABLED_SHORTCUT_ALPHA else 1f
	}

	private companion object {
		const val DISABLED_SHORTCUT_ALPHA = 0.6f

		fun menuItemStyle(): ButtonStyle {
			val skin = MetaSkin.skin()
			return ButtonStyle().apply {
				up = skin.getDrawable("meta.menu.item")
				over = skin.getDrawable("meta.menu.item.over")
				down = skin.getDrawable("meta.menu.item.selected")
				disabled = skin.getDrawable("meta.menu.item")
			}
		}
	}
}

internal open class MenuHeaderButton(text: String, fontSize: Int) : MetaTextButton(text, fontSize) {
	private val normalStyle = headerStyle(false)
	private val activeStyle = headerStyle(true)

	var active: Boolean = false
		set(value) {
			if (field == value) return
			field = value
			installMetaStyle(if (value) activeStyle else normalStyle)
		}

	init {
		pad(0f, MetaSpacing.SM, 0f, MetaSpacing.SM)
		installMetaStyle(normalStyle)
	}

	private companion object {
		fun headerStyle(active: Boolean): Button.ButtonStyle {
			val skin = MetaSkin.skin()
			return Button.ButtonStyle().apply {
				up = skin.getDrawable(if (active) "meta.menu.bar.selected" else "meta.menu.bar.open")
				over = skin.getDrawable(if (active) "meta.menu.bar.selected" else "meta.menu.bar.over")
				down = skin.getDrawable("meta.menu.bar.selected")
			}
		}
	}
}
