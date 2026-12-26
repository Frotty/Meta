package de.fatox.meta.ui.dialogs

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.onClick
import de.fatox.meta.api.lang.LanguageBundle
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.signal
import de.fatox.meta.ui.components.MetaFileChooser
import de.fatox.meta.ui.components.MetaFileChooserAdapter
import de.fatox.meta.ui.components.MetaFileTypeFilter
import de.fatox.meta.ui.components.MetaLabel
import de.fatox.meta.ui.components.MetaTextButton
import de.fatox.meta.ui.components.MetaTooltip
import de.fatox.meta.util.truncate

internal class ProjectLocationField(
	language: LanguageBundle,
	private val mode: MetaFileChooser.SelectionMode,
	private val accept: (FileHandle) -> Boolean = { true },
) : MetaFileChooserAdapter() {
	private val chooser: MetaFileChooser by lazyInject("open")
	private val selectFile = mode == MetaFileChooser.SELECT_FILES
	private val selection = signal<FileHandle?>(null)
	val file: FileHandle? get() = selection()

	val label = MetaLabel(language["newproj.dia.project.root"], 14)
	val button = MetaTextButton(language[if (selectFile) "newproj.dia.select.project" else "newproj.dia.select.folder"])

	init {
		MetaTooltip.attach(label, language["newproj.dia.tooltip.location"])
		button.onClick { showChooser() }
	}

	private fun showChooser() {
		chooser.selectionMode = mode
		if (selectFile) {
			chooser.setFileTypeFilter(MetaFileTypeFilter(false).apply { addRule("Meta Project File", "json") })
		}
		chooser.setListener(this)
		val stage = button.stage
		stage.addActor(chooser)
		if (selectFile) stage.keyboardFocus = chooser
		chooser.fadeIn()
	}

	override fun selected(file: Array<FileHandle>) {
		val choice = if (file.size == 1) file[0] else null
		selection.value = choice?.takeIf(accept)
		if (choice != null) button.setText(choice.pathWithoutExtension().truncate(if (selectFile) 30 else 20))
	}
}
