package de.fatox.meta.ui.dialogs

import com.badlogic.gdx.scenes.scene2d.ui.Button
import com.badlogic.gdx.utils.Align
import de.fatox.meta.api.lang.LanguageBundle
import de.fatox.meta.api.model.MetaProjectData
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.ui.bindDisabled
import de.fatox.meta.ui.components.MetaFileChooser
import de.fatox.meta.ui.components.MetaInputValidator
import de.fatox.meta.ui.components.MetaTable
import de.fatox.meta.ui.components.MetaTextButton
import de.fatox.meta.ui.components.MetaTooltip
import de.fatox.meta.ui.components.MetaValidTextField
import de.fatox.meta.ui.windows.MetaDialog
import de.fatox.meta.ui.windows.MetaDialog.DialogListener
import de.fatox.meta.util.isValidFolderName

class ProjectWizardDialog : MetaDialog("Project Wizard", true) {
	private val createBtn: MetaTextButton

	private val languageBundle: LanguageBundle by lazyInject()
	private val projectManager: ProjectManager by lazyInject()

	private val location = ProjectLocationField(languageBundle, MetaFileChooser.SELECT_DIRECTORIES)
	private val projectNameTF = MetaValidTextField(languageBundle["newproj.dia.name.tf"], statusLabel)

	init {
		addButton<Button>(MetaTextButton("Cancel"), Align.left, false)
		createBtn = addButton(MetaTextButton("Create"), Align.right, true)
		projectNameTF.addValidator(MetaInputValidator.fromPredicate(languageBundle["newproj.dia.invalid.name"]) {
			it.isValidFolderName()
		})
		MetaTooltip.attach(projectNameTF.description, languageBundle["newproj.dia.tooltip.name"])

		val form = MetaTable()
		form.defaults().pad(5f)
		form.columnDefaults(0).right().width(LABEL_WIDTH)
		form.columnDefaults(1).left().width(CONTROL_WIDTH)
		form.add(projectNameTF.description).right()
		form.add(projectNameTF.textField).growX().height(FIELD_HEIGHT)
		form.row()
		form.add(location.label).right()
		form.add(location.button).growX().height(BUTTON_HEIGHT)
		contentTable.add(form).top().growX()
		pack()
		dialogListener = DialogListener { any ->
			if (any == true) {
				val metaProjectData = MetaProjectData(projectNameTF.textField.text)
				try {
					projectManager.newProject(checkNotNull(location.file), metaProjectData)
				} catch (failure: IllegalArgumentException) {
					statusLabel.setText(failure.message.orEmpty())
					return@DialogListener
				}
				projectManager.loadProject(projectManager.currentProjectRoot)
			}
			close()
		}
	}

	override fun onShown() {
		super.onShown()
		reactiveScope.bindDisabled(createBtn) {
			location.file == null || !projectNameTF.textField.inputValidValue()
		}
	}

	private companion object {
		const val LABEL_WIDTH = 128f
		const val CONTROL_WIDTH = 190f
		const val FIELD_HEIGHT = 34f
		const val BUTTON_HEIGHT = 30f
	}
}
