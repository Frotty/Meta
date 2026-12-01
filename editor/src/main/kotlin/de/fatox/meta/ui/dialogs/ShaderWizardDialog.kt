package de.fatox.meta.ui.dialogs

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Align
import de.fatox.meta.api.model.GLShaderData
import de.fatox.meta.ide.ProjectManager
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.shader.MetaShaderLibrary
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.bindDisabled
import de.fatox.meta.ui.components.AssetSelectButton
import de.fatox.meta.ui.components.MetaInputValidator
import de.fatox.meta.ui.components.MetaTable
import de.fatox.meta.ui.components.MetaTextButton
import de.fatox.meta.ui.components.MetaValidTextField
import de.fatox.meta.ui.windows.MetaDialog
import de.fatox.meta.ui.windows.MetaDialog.DialogListener

class ShaderWizardDialog : MetaDialog("Shader Wizard", true) {
	private val shaderLibrary: MetaShaderLibrary by lazyInject()
	private val projectManager: ProjectManager by lazyInject()

	private val createBtn: MetaTextButton
	private val shaderNameTF: MetaValidTextField = MetaValidTextField("Shader name:", statusLabel)
	private lateinit var vertexSelect: AssetSelectButton
	private lateinit var fragmentSelect: AssetSelectButton
	private var sourceProject: FileHandle? = null

	private fun setupTable() {
		val visTable = MetaTable()
		visTable.defaults().pad(MetaSpacing.XS)
		visTable.add(shaderNameTF.description).growX()
		visTable.add(shaderNameTF.textField).growX()
		visTable.row()
		vertexSelect = AssetSelectButton("Vertex Shader")
		visTable.add(vertexSelect.table).colspan(2).growX()
		visTable.row()
		fragmentSelect = AssetSelectButton("Fragment Shader")
		visTable.add(fragmentSelect.table).colspan(2).growX()
		visTable.row()
		contentTable.add(visTable).top().growX()
	}

	init {
		addButton<MetaTextButton>(MetaTextButton("Cancel"), Align.left, false)
		createBtn = addButton(MetaTextButton("Create"), Align.right, true)
		shaderNameTF.addValidator(MetaInputValidator.required("Invalid Shader name"))
		setDefaultSize(300f, 450f)
		setupTable()
		dialogListener = DialogListener { any ->
			if (any == true) {
				val vertFile = projectManager.relativize(vertexSelect.file!!)
				val fragFile = projectManager.relativize(fragmentSelect.file!!)
				val shaderData = GLShaderData(shaderNameTF.textField.text, vertFile, fragFile)
				try {
					if (shaderLibrary.newShader(shaderData) == null) {
						statusLabel.setText("The selected shader sources could not be opened")
						return@DialogListener
					}
				} catch (failure: IllegalArgumentException) {
					statusLabel.setText(failure.message.orEmpty())
					return@DialogListener
				}
			}
			close()
		}
	}

	override fun onShown() {
		super.onShown()
		val root = projectManager.currentProjectRoot
		if (sourceProject != root) {
			sourceProject = root
			vertexSelect.clearSelection()
			fragmentSelect.clearSelection()
		}
		reactiveScope.bindDisabled(createBtn) {
			!shaderNameTF.textField.inputValidValue() || !vertexSelect.hasFile() || !fragmentSelect.hasFile()
		}
	}

	override fun onHidden() {
		vertexSelect.cancelSelection()
		fragmentSelect.cancelSelection()
		super.onHidden()
	}
}
