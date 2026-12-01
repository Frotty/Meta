package de.fatox.meta.ui.windows

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import com.badlogic.gdx.utils.Array
import de.fatox.meta.api.extensions.onClick
import de.fatox.meta.api.model.AssetDiscovererData
import de.fatox.meta.api.ui.metaGet
import de.fatox.meta.ide.AssetDiscoverer
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.Disposable
import de.fatox.meta.ui.FolderListAdapter
import de.fatox.meta.ui.components.MetaIconTextButton
import de.fatox.meta.ui.components.MetaListView
import de.fatox.meta.ui.components.MetaScrollPane
import de.fatox.meta.ui.components.MetaSeparator
import de.fatox.meta.ui.components.MetaTable

private const val TAG = "adwSettings"

class AssetDiscovererWindow : MetaWindow("Asset Discoverer", true, true) {

	private val assetDiscoverer: AssetDiscoverer by lazyInject()

	private var adapter: FolderListAdapter<FolderModel>? = null
	private var filePane: ScrollPane? = null
	private lateinit var view: MetaListView<FolderModel>
	private val fileViewTable = MetaTable()
	private var listener: SelectListener? = null

	private open class FolderModel(val fileHandle: FileHandle) {
		override fun toString(): String {
			return fileHandle.nameWithoutExtension() + "/"
		}
	}

	private fun loadLastFolder() {
		assetDiscoverer.setRoot("")
		if (!uiManager.metaHas(TAG)) return
		val data = uiManager.metaGet<AssetDiscovererData>(TAG) ?: return
		assetDiscoverer.openChild(data.lastFolder)
	}

	private fun setup() {
		adapter = FolderListAdapter(Array())
		view = MetaListView(adapter!!).apply {
			setItemClickListener {
				assetDiscoverer.openFolder(it.fileHandle)
			}
		}
		contentTable.apply {
			top().left()
			add(fileViewTable).left().grow()
		}
		createFileView()
	}

	private fun createFileView() {
		fileViewTable.left()
		fileViewTable.add(view.mainTable).growY().pad(2f).minWidth(128f)
		fileViewTable.add(MetaSeparator()).width(2f).growY()
		createFilePane()
	}

	private fun createFilePane() {
		top()
		if (assetDiscoverer.currentChildFiles == null) {
			return
		}
		val visTable2 = MetaTable()
		visTable2.defaults().pad(2f)
		visTable2.top()
		visTable2.setSize(((width - 128).toInt()).toFloat(), height - 64)
		visTable2.row().height(78f)
		var counter = 0f
		val childFiles = assetDiscoverer.currentChildFiles!!
		for (index in 0 until childFiles.size) {
			val file = childFiles[index]
			val fileButton =
				MetaIconTextButton(file.name(), "ri-file-text-line", maxWidth = 78, vertical = true)
			fileButton.onClick {
				val selection = listener
				if (selection != null) {
					listener = null
					selection.onSelect(file)
				} else {
					assetDiscoverer.openFile(file)
				}
			}
			visTable2.add(fileButton).top().size(78f, 78f)
			counter += 78f
			if (counter > width - 128) {
				visTable2.row().height(78f)
				counter = 0f
			}
		}
		val pane = filePane
		if (pane == null) {
			filePane = MetaScrollPane(visTable2)
			fileViewTable.add(filePane).growY().top().pad(2f)
		} else {
			pane.actor = visTable2
		}
	}

	private fun refreshFolderView() {
		adapter!!.clear()
		val current = assetDiscoverer.currentFolder
		if (current != null && current != assetDiscoverer.root) {
			adapter!!.add(object : FolderModel(current.parent()) {
				override fun toString(): String {
					return "../"
				}
			})
		}
		val childFolders = assetDiscoverer.currentChildFolders!!
		for (index in 0 until childFolders.size) {
			adapter!!.add(FolderModel(childFolders[index]))
		}
		view.rebuildView()
	}

	fun refresh() {
		createFilePane()
		refreshFolderView()
	}

	override fun onShown() {
		super.onShown()
		reactiveScope.subscribe(assetDiscoverer.changes, ::refresh)
		refresh()
	}

	fun enableSelectionMode(selectListener: SelectListener) {
		requestSelection(selectListener)
	}

	internal fun requestSelection(selectListener: SelectListener): Disposable? {
		val currentStage = stage ?: return null
		toFront()
		currentStage.keyboardFocus = this
		listener = selectListener
		return Disposable { if (listener === selectListener) listener = null }
	}

	override fun onRemovedFromStage() {
		listener = null
		super.onRemovedFromStage()
	}

	fun interface SelectListener {
		fun onSelect(fileHandle: FileHandle?)
	}

	init {
		setSize(500f, 200f)
		setup()
		loadLastFolder()
		refresh()
	}
}
