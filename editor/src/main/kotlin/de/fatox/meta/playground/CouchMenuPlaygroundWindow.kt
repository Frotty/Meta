package de.fatox.meta.playground

import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Image
import de.fatox.meta.api.extensions.onClick
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.ReactiveScope
import de.fatox.meta.ui.MetaButtonTier
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaType
import de.fatox.meta.ui.UiControlHelper
import de.fatox.meta.ui.bindVisible
import de.fatox.meta.ui.components.MetaFlexAlign
import de.fatox.meta.ui.components.MetaFlexBox
import de.fatox.meta.ui.components.MetaTextButton
import de.fatox.meta.ui.windows.MetaWindow

class CouchMenuPlaygroundWindow : MetaWindow("Couch menu rows", resizable = true, closeButton = true) {
	private val controls: UiControlHelper by lazyInject()
	private val play = row("Play", MetaType.DISPLAY, 72f)
	private val settings = row("Settings", MetaType.HEADING, 54f)

	init {
		setDefaultSize(420f, 230f)
		contentTable.top().pad(MetaSpacing.MD)
		contentTable.add(play).growX().row()
		contentTable.add(settings).growX().padTop(MetaSpacing.XS)
	}

	override fun onShown() {
		play.bindFocus(reactiveScope, controls)
		settings.bindFocus(reactiveScope, controls)
	}

	internal fun focusMenu() {
		controls.focusFirstIn(this, play.button)
	}

	private fun row(text: String, textSize: Int, rowHeight: Float) = CouchMenuPlaygroundRow(text, textSize, rowHeight)
		.apply { button.onClick { uiManager.showToast("Selected $text") } }
}

internal class CouchMenuPlaygroundRow(text: String, textSize: Int, rowHeight: Float) :
	MetaFlexBox(align = MetaFlexAlign.STRETCH, mainGap = MetaSpacing.SM) {
	val button = MetaTextButton(text, textSize, tier = MetaButtonTier.TERTIARY).apply { left() }
	val marker = Image(MetaSkin.skin().getDrawable(MetaSkin.COLOR_FILL)).apply {
		touchable = Touchable.disabled
		color.set(MetaColor.ACCENT)
		isVisible = false
	}

	init {
		addItem(marker, basisWidth = MetaSpacing.XS)
		addItem(button, basisHeight = rowHeight, grow = 1f)
	}

	fun bindFocus(scope: ReactiveScope, controls: UiControlHelper) {
		scope.bindVisible(marker) { controls.focusedActor() === button }
	}
}
