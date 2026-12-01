package de.fatox.meta.ui.components

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.scenes.scene2d.Group
import com.badlogic.gdx.scenes.scene2d.InputEvent
import com.badlogic.gdx.scenes.scene2d.ui.Window
import com.badlogic.gdx.scenes.scene2d.utils.ClickListener
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.api.ui.showWindow
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.Disposable
import de.fatox.meta.reactive.Signal
import de.fatox.meta.reactive.signal
import de.fatox.meta.ui.windows.AssetDiscovererWindow

class AssetSelectButton {
	val table = MetaTable()
	private lateinit var selectAssetButton: MetaTextButton
	private lateinit var assetNameLabel: MetaTextField
	private var name: String? = null
	val fileValue: Signal<FileHandle?> = signal(null)
	var file: FileHandle? = null
		private set(value) {
			field = value
			fileValue.value = value
		}
	private var selectListener: AssetDiscovererWindow.SelectListener? = null
	private var selectionRequest: Disposable? = null

	private val uiManager: UIManager by lazyInject()

	constructor(selectedAsset: FileHandle) {
		this.name = selectedAsset.name()
		this.file = selectedAsset
		setup()
		assetNameLabel.text = name
	}

	constructor(name: String) {
		this.name = name
		setup()
		assetNameLabel.text = "Select " + name
	}

	private fun setup() {
		selectAssetButton = MetaTextButton("...")
		selectAssetButton.addListener(object : ClickListener() {
			override fun clicked(event: InputEvent, x: Float, y: Float) {
				cancelSelection()
				uiManager.showWindow<AssetDiscovererWindow> {
					selectionRequest = requestSelection { selected: FileHandle? ->
						selectionRequest = null
						this@AssetSelectButton.file = selected
						selectListener?.onSelect(selected)
						updateLabel()
						// Bring window to Front
						var table: Group? = this@AssetSelectButton.table
						while (table != null && table !is Window) {
							table = table.parent
						}
						if (table != null) {
							table.toFront()
						}

					}
				}
			}
		})
		assetNameLabel = MetaTextField()
		assetNameLabel.isDisabled = true
		assetNameLabel.isFocusBorderEnabled = false
		table.add(assetNameLabel).growX()
		table.add(selectAssetButton).padLeft(2f)
	}

	fun hasFile(): Boolean {
		return fileValue()?.exists() == true
	}

	internal fun cancelSelection() {
		selectionRequest?.dispose()
		selectionRequest = null
	}

	internal fun clearSelection() {
		cancelSelection()
		file = null
		updateLabel()
	}

	private fun updateLabel() {
		assetNameLabel.text = file?.let { "$name: ${it.name()}" } ?: "Select $name"
	}

	fun setSelectListener(selectListener: AssetDiscovererWindow.SelectListener) {
		this.selectListener = selectListener
	}
}
