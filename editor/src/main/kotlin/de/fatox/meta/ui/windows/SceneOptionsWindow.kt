package de.fatox.meta.ui.windows

import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.onChange
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.ide.SceneManager
import de.fatox.meta.ide.selectComposition
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.shader.MetaShaderComposer
import de.fatox.meta.shader.ShaderComposition
import de.fatox.meta.ui.MetaEditorUI
import de.fatox.meta.ui.MetaType
import de.fatox.meta.ui.components.MetaLabel
import de.fatox.meta.ui.components.MetaSelectBox
import de.fatox.meta.ui.tabs.SceneTab

class SceneOptionsWindow : MetaWindow("Scene Options", true, true) {
	private val editorUI: MetaEditorUI by lazyInject()
	private val projectManager: ProjectManager by lazyInject()
	private val shaderComposer: MetaShaderComposer by lazyInject()
	private val sceneManager: SceneManager by lazyInject()

	private val compositionSelectBox = MetaSelectBox<CompositionChoice>()
	private var updatingOptions = false

	private class CompositionChoice(val composition: ShaderComposition?) {
		override fun toString(): String = composition?.data?.name ?: "None"
	}

	init {
		contentTable.add(MetaLabel("Scene Composition", MetaType.BODY))
		contentTable.row()
		contentTable.add(compositionSelectBox).growX()
		compositionSelectBox.onChange {
			if (updatingOptions) return@onChange
			val scene = (editorUI.currentTab as? SceneTab)?.sceneHandle ?: return@onChange
			val choice = compositionSelectBox.selected ?: return@onChange
			sceneManager.selectComposition(scene, choice.composition, projectManager)
		}
	}

	override fun onShown() {
		super.onShown()
		reactiveScope.effect("editor scene composition options") {
			val scene = (editorUI.currentTabValue.value as? SceneTab)?.sceneHandle
			val activeComposition = scene?.shaderCompositionValue?.value
			shaderComposer.changes.value
			val options = Array<CompositionChoice>()
			val noComposition = CompositionChoice(null)
			options.add(noComposition)
			var active = noComposition
			val compositions = shaderComposer.compositions
			for (index in 0 until compositions.size) {
				val composition = compositions[index]
				val option = CompositionChoice(composition)
				options.add(option)
				if (composition === activeComposition) active = option
			}
			updatingOptions = true
			try {
				compositionSelectBox.items = options
				compositionSelectBox.selected = active
			} finally {
				updatingOptions = false
			}
		}
	}
}
