package de.fatox.meta.ui.tabs

import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.ui.Table
import de.fatox.meta.api.MetaInputProcessor

import de.fatox.meta.camera.ArcCamControl
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.Disposable
import de.fatox.meta.shader.MetaSceneHandle
import de.fatox.meta.ui.MetaEditorUI
import de.fatox.meta.ui.MetaType
import de.fatox.meta.ui.bindVisible
import de.fatox.meta.ui.components.MetaFlexAlign
import de.fatox.meta.ui.components.MetaLabel
import de.fatox.meta.ui.components.MetaStack
import de.fatox.meta.ui.components.MetaTable
import de.fatox.meta.ui.components.SceneWidget
import de.fatox.meta.ui.windows.*

class SceneTab(sceneHandle: MetaSceneHandle) : MetaTab() {
	private val metaInput: MetaInputProcessor by lazyInject()
	private val editorUI: MetaEditorUI by lazyInject()

	private val camControl = ArcCamControl()
	val sceneHandle: MetaSceneHandle
	private val sceneWidget: SceneWidget
	private val table: Table
	private val noComposition = MetaLabel("No composition selected", MetaType.SUBTITLE).apply {
		touchable = Touchable.disabled
	}
	private var noCompositionBinding: Disposable? = null
	override val tabTitle: String get() = sceneHandle.sceneFile.name()
	override val contentTable: Table get() = table

	override fun onShow() {
		noCompositionBinding = noComposition.bindVisible { sceneHandle.shaderCompositionValue() == null }
		metaInput.addScreenInputProcessor(camControl)
		editorUI.metaToolbar.clear()
		editorUI.metaToolbar.addAvailableWindow(AssetDiscovererWindow::class)
		editorUI.metaToolbar.addAvailableWindow(ShaderLibraryWindow::class)
		editorUI.metaToolbar.addAvailableWindow(ShaderComposerWindow::class)
		editorUI.metaToolbar.addAvailableWindow(SceneOptionsWindow::class)
		editorUI.metaToolbar.addAvailableWindow(PrimitivesWindow::class)
	}

	override fun onHide() {
		metaInput.removeScreenInputProcessor(camControl)
		noCompositionBinding?.dispose()
		noCompositionBinding = null
	}

	override fun dispose() {
		sceneWidget.dispose()
	}

	init {
		this.sceneHandle = sceneHandle
		sceneWidget = SceneWidget(sceneHandle)
		table = MetaTable()
		table.add(MetaStack().apply {
			addItem(sceneWidget)
			addItem(noComposition, horizontalAlign = MetaFlexAlign.CENTER, verticalAlign = MetaFlexAlign.CENTER)
		}).grow()
	}
}
