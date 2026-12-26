package de.fatox.meta.ui.dialogs

import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.utils.Align
import de.fatox.meta.api.lang.LanguageBundle
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.ui.bindDisabled
import de.fatox.meta.ui.components.MetaFileChooser
import de.fatox.meta.ui.components.MetaTable
import de.fatox.meta.ui.components.MetaTextButton
import de.fatox.meta.ui.windows.MetaDialog
import de.fatox.meta.ui.windows.MetaDialog.DialogListener

class OpenProjectDialog : MetaDialog("Open Project", true) {
	private val languageBundle: LanguageBundle by lazyInject()
	private val projectManager: ProjectManager by lazyInject()

	private val location = ProjectLocationField(languageBundle, MetaFileChooser.SELECT_FILES) {
		projectManager.verifyProjectFile(it)
	}
	private val openBtn: MetaTextButton

	init {
		setDefaultSize(450f, 200f)
		addButton<Button>(MetaTextButton("Cancel"), Align.left, false)
		openBtn = addButton(MetaTextButton("Open"), Align.left, true)
		val form = MetaTable()
		form.defaults().pad(4f)
		form.add(location.label).growX()
		form.add(location.button).growX()
		form.row()
		contentTable.add(form).top().growX()
		dialogListener = DialogListener { any ->
			if (any == true) {
				projectManager.loadProject(checkNotNull(location.file))
			}
			close()
		}
	}

	override fun onShown() {
		super.onShown()
		reactiveScope.bindDisabled(openBtn) { location.file == null }
	}
}
