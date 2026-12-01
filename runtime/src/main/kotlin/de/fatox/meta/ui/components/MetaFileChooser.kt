package de.fatox.meta.ui.components

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.scenes.scene2d.Stage
import com.badlogic.gdx.scenes.scene2d.Touchable
import com.badlogic.gdx.scenes.scene2d.actions.Actions
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.onClick
import de.fatox.meta.injection.MetaInject.Companion.injectOrNull
import de.fatox.meta.reactive.Signal
import de.fatox.meta.reactive.signal
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.ui.MetaColor
import de.fatox.meta.ui.MetaControlSize
import de.fatox.meta.ui.MetaSelectionEvent
import de.fatox.meta.ui.MetaSpacing
import de.fatox.meta.ui.MetaType
import de.fatox.meta.ui.UiControlHelper
import de.fatox.meta.ui.windows.MetaWindow

/** Meta-owned file chooser with no platform toolkit or VisUI dependency. */
class MetaFileChooser(val mode: Mode) : MetaWindow(
	if (mode == Mode.OPEN) "Open" else "Save",
	resizable = true,
	closeButton = true,
) {
	enum class Mode { OPEN, SAVE }
	enum class SelectionMode { FILES, DIRECTORIES }

	val selectionModeValue: Signal<SelectionMode> = signal(SelectionMode.FILES)
	var selectionMode: SelectionMode
		get() = selectionModeValue.peek()
		set(value) { selectionModeValue.value = value }
	val directoryValue: Signal<FileHandle> = signal(defaultDirectory())
	val selectedFileValue: Signal<FileHandle?> = signal(null)
	val fileTypeFilterValue: Signal<MetaFileTypeFilter?> = signal(null)
	private var listener: MetaFileChooserAdapter? = null
	private var uiHelper: UiControlHelper? = null
	private var releaseNavigation: (() -> Unit)? = null
	private var closing = false
	private val pathLabel = MetaLabel("", MetaType.CAPTION, MetaColor.TEXT_MUTED)
	private val entries = MetaFlexBox(
		direction = MetaFlexDirection.COLUMN,
		mainGap = MetaSpacing.XXS,
		align = MetaFlexAlign.STRETCH,
	)
	private val nameField = MetaTextField("", MetaType.BODY, placeholder = "File name")
	@Suppress("unused")
	private val directoryBinding = directoryValue.subscribe {
		selectedFileValue.value = null
		refreshEntries()
	}
	@Suppress("unused")
	private val filterBinding = fileTypeFilterValue.subscribe {
		val selected = selectedFileValue.peek()
		if (selected != null && !selected.isDirectory && fileTypeFilterValue.peek()?.accepts(selected) == false) {
			selectedFileValue.value = null
		}
		refreshEntries()
	}

	init {
		setDefaultSize(DEFAULT_WIDTH, DEFAULT_HEIGHT)
		contentTable.defaults().growX()
		val top = MetaFlexBox(mainGap = MetaSpacing.SM, align = MetaFlexAlign.CENTER).apply {
			addItem(MetaImageButton("ri-arrow-up-line", MetaControlSize.COMPACT.iconSize)
				.onClick { navigate(directoryValue.peek().parent()) },
				basisWidth = MetaControlSize.COMPACT.iconTarget,
				basisHeight = MetaControlSize.COMPACT.iconTarget,
				shrink = 0f)
			addItem(pathLabel, grow = 1f, minWidth = 0f)
		}
		contentTable.add(top).padBottom(MetaSpacing.SM).row()
		contentTable.add(MetaScrollPane(entries)).grow().row()
		if (mode == Mode.SAVE) contentTable.add(nameField).height(MetaControlSize.STANDARD.height)
			.padTop(MetaSpacing.SM).row()
		val actions = MetaFlexBox(
			mainGap = MetaSpacing.SM,
			justify = MetaFlexJustify.END,
			align = MetaFlexAlign.CENTER,
		).apply {
			addItem(MetaTextButton("Cancel").onClick { close() }, shrink = 0f)
			addItem(MetaTextButton(if (mode == Mode.OPEN) "Open" else "Save").onClick { confirmSelection() }, shrink = 0f)
		}
		contentTable.add(actions).right().padTop(MetaSpacing.SM)
		refreshEntries()
	}

	fun setDirectory(directory: FileHandle) {
		navigate(directory)
	}

	fun setFileTypeFilter(filter: MetaFileTypeFilter?) {
		fileTypeFilterValue.value = filter
	}

	fun setListener(listener: MetaFileChooserAdapter?) {
		this.listener = listener
	}

	fun fadeIn(): MetaFileChooser {
		clearActions()
		closing = false
		touchable = Touchable.enabled
		if (stage != null && releaseNavigation == null) acquireFocus()
		color.a = 0f
		addAction(Actions.fadeIn(0.15f))
		return this
	}

	fun fadeOut(): MetaFileChooser {
		if (closing) return this
		closing = true
		touchable = Touchable.disabled
		releaseFocus()
		clearActions()
		addAction(Actions.sequence(Actions.fadeOut(0.12f), Actions.removeActor()))
		return this
	}

	override fun close() {
		if (closing) return
		fadeOut()
		listener?.canceled()
	}

	override fun setStage(stage: Stage?) {
		val previous = this.stage
		if (stage == null) releaseFocus()
		super.setStage(stage)
		if (stage != null && previous !== stage) {
			centerWindow()
			acquireFocus()
		}
	}

	private fun acquireFocus() {
		uiHelper = injectOrNull<UiControlHelper>()
		releaseNavigation = uiHelper?.focusTransientControls(this, firstEntry(), onBack = ::close)
	}

	private fun releaseFocus() {
		releaseNavigation?.invoke()
		releaseNavigation = null
		uiHelper = null
	}

	private fun firstEntry() = if (entries.children.size > 0) entries.children[0] else null

	private fun navigate(next: FileHandle) {
		if (!next.exists() || !next.isDirectory) return
		directoryValue.value = next
	}

	private fun refreshEntries() {
		val directory = directoryValue.peek()
		pathLabel.setText(directory.path())
		val helper = uiHelper
		val focusWasInEntries = stage != null && helper?.selectedActor?.isDescendantOf(entries) == true
		entries.clearChildren()
		val listed = directory.list().sortedWith(compareBy<FileHandle>({ !it.isDirectory }, { it.name().lowercase() }))
		for (index in listed.indices) {
			val entry = listed[index]
			if (!entry.isDirectory && fileTypeFilterValue.peek()?.accepts(entry) == false) continue
			val row = MetaIconTextButton(entry.name(), if (entry.isDirectory) "ri-folder-line" else "ri-file-line",
				size = MetaType.BODY, iconSize = 18).apply { left() }
			row.addListener(object : ClickListener() {
				override fun clicked(event: com.badlogic.gdx.scenes.scene2d.InputEvent, x: Float, y: Float) {
					if (entry.isDirectory && (tapCount >= 2 || event is MetaSelectionEvent)) {
						navigate(entry)
						return
					}
					selectedFileValue.value = entry
					if (!entry.isDirectory) nameField.setText(entry.name())
				}
			})
			entries.addItem(row, basisHeight = MetaControlSize.STANDARD.height,
				minHeight = MetaControlSize.STANDARD.height, shrink = 0f)
		}
		entries.invalidateHierarchy()
		if (focusWasInEntries) helper.focusFirstIn(this, firstEntry())
	}

	private fun confirmSelection() {
		if (closing) return
		val directory = directoryValue.peek()
		val selected = selectedFileValue.peek()
		val choice = when {
			selectionMode == SelectionMode.DIRECTORIES -> selected?.takeIf { it.isDirectory } ?: directory
			mode == Mode.SAVE && nameField.text.isNotBlank() -> directory.child(nameField.text.trim())
			else -> selected?.takeIf { it.exists() && !it.isDirectory && fileTypeFilterValue.peek()?.accepts(it) != false }
		} ?: return
		fadeOut()
		listener?.selected(Array.with(choice))
	}

	companion object {
		val OPEN = Mode.OPEN
		val SAVE = Mode.SAVE
		val SELECT_FILES = SelectionMode.FILES
		val SELECT_DIRECTORIES = SelectionMode.DIRECTORIES
		private var defaultPrefsName = "de.fatox.meta"

		fun setDefaultPrefsName(name: String) {
			defaultPrefsName = name
		}

		private fun defaultDirectory(): FileHandle = Gdx.files.absolute(System.getProperty("user.home", "."))
		private const val DEFAULT_WIDTH = 720f
		private const val DEFAULT_HEIGHT = 520f
	}
}

open class MetaFileChooserAdapter {
	open fun selected(file: Array<FileHandle>) = Unit
	open fun canceled() = Unit
}

class MetaFileTypeFilter(private val allTypesAllowed: Boolean) {
	private val extensions = com.badlogic.gdx.utils.ObjectSet<String>()

	fun addRule(description: String, vararg extensions: String) {
		for (index in extensions.indices) {
			this.extensions.add(extensions[index].lowercase().trimStart('.'))
		}
	}

	internal fun accepts(file: FileHandle): Boolean = allTypesAllowed || extensions.size == 0 ||
		extensions.contains(file.extension().lowercase())
}
