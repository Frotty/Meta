package de.fatox.meta.ui.components

import com.badlogic.gdx.scenes.scene2d.Actor
import com.badlogic.gdx.scenes.scene2d.Event
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.scenes.scene2d.utils.ChangeListener
import de.fatox.meta.api.extensions.cursorPointer
import de.fatox.meta.ui.MetaFocusable
import de.fatox.meta.ui.MetaButtonTier
import de.fatox.meta.ui.MetaSkin

/**
 * Meta-styled button surface for custom child layouts. [checkedValue] and [disabledValue] are bidirectional; nested
 * buttons retain ownership of their own presses instead of activating this container.
 */
open class MetaButtonContainer(
	private val tier: MetaButtonTier = MetaButtonTier.SECONDARY,
) :
	Button(MetaSkin.buttonStyle(tier)),
	MetaFocusable {
	private val focusStyle = MetaButtonFocusStyle(this, style, MetaSkin::focusedButtonStyle)
	private val disabledTint = MetaDisabledTint(this)
	private val buttonModel = MetaButtonModel(this, disabledTint)
	private var listRow = false

	val checkedValue = buttonModel.checkedValue
	val disabledValue = buttonModel.disabledValue

	init {
		cursorPointer()
		addListener(object : ChangeListener() {
			override fun changed(event: ChangeEvent, actor: Actor) {
				// Button toggles itself before click handlers run. A list owns its selection, including on repeated
				// activation of the same item. Keep the existing state until the list chooses the next selection.
				if (listRow && actor === this@MetaButtonContainer) isChecked = checkedValue.peek()
				else buttonModel.syncChecked()
			}
		})
	}

	internal fun useListRowStyle() {
		listRow = true
		setProgrammaticChangeEvents(false)
		val row = MetaSkin.skin().optional(MetaSkin.LIST_ROW, ButtonStyle::class.java) ?: return
		// Apply the divider only to standard tertiary rows. Adapters may supply custom artwork or stronger tiers.
		val base = style
		val presentation = when {
			tier == MetaButtonTier.TERTIARY && base === MetaSkin.buttonStyle(tier) -> row
			base.checked != null -> base
			else -> ButtonStyle(base).apply {
				checked = row.checked
				checkedOver = base.checkedOver ?: row.checkedOver
				checkedFocused = base.checkedFocused ?: row.checkedFocused
			}
		}
		focusStyle.install(presentation)
	}

	override fun childrenChanged() {
		super.childrenChanged()
		buttonModel.refreshDisabledAppearance()
	}

	override fun notify(event: Event, capture: Boolean): Boolean {
		if (!capture && event is InputEvent && event.type == InputEvent.Type.touchDown && event.targetsNestedButton(this)) {
			event.stop()
			return event.isCancelled
		}
		return super.notify(event, capture)
	}

	override fun setMetaFocused(focused: Boolean) {
		focusStyle.setFocused(focused)
	}

	override fun setDisabled(isDisabled: Boolean) {
		super.setDisabled(isDisabled)
		buttonModel.syncDisabled()
	}

	override fun setChecked(isChecked: Boolean) {
		super.setChecked(isChecked)
		buttonModel.syncChecked()
	}
}
