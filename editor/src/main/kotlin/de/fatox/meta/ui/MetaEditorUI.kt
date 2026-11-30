package de.fatox.meta.ui

import com.badlogic.gdx.scenes.scene2d.ui.Table
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.extensions.info
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.api.ui.changeScreen
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.reactive.Disposable
import de.fatox.meta.reactive.ReactiveValue
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.screens.MetaEditorScreen
import de.fatox.meta.ui.components.MetaTabbedPane
import de.fatox.meta.ui.tabs.MetaTab
import de.fatox.meta.ui.tabs.WelcomeTab

private val log = MetaLoggerFactory.logger {}

class MetaEditorUI {
	private val uiManager: UIManager by lazyInject()

	lateinit var metaToolbar: EditorMenuBar

	private val tabbedPane = MetaTabbedPane()
	private val tabTable = Table()
	private var shownTab: MetaTab? = null
	private var tabSubscription: Disposable? = null

	fun setup() {
		if (tabSubscription != null) return
		if (!::metaToolbar.isInitialized) {
			val welcomeTab = WelcomeTab()
			metaToolbar = EditorMenuBar()
			log.info { "Toolbar created" }
			addTab(welcomeTab)
		}
		tabSubscription = tabbedPane.activeMetaTabValue.subscribe { showActiveTab() }
		try {
			showActiveTab()
		} catch (failure: Throwable) {
			hide()
			throw failure
		}
	}

	private fun showActiveTab() {
		val tab = tabbedPane.activeMetaTab
		hideTab()
		if (tab == null) {
			uiManager.changeScreen<MetaEditorScreen>()
			metaToolbar.clear()
		} else {
			uiManager.changeTab(tab::class)
			tabTable.add(tab.contentTable).grow()
		}
		apply()
		shownTab = tab
		tab?.onShow()
		uiManager.bringWindowsToFront()
	}

	internal fun hide() {
		tabSubscription?.dispose()
		tabSubscription = null
		try {
			hideTab()
		} finally {
			tabbedPane.layout.remove()
			tabTable.remove()
			if (::metaToolbar.isInitialized) uiManager.setMainMenuBar(null)
		}
	}

	private fun hideTab() {
		try {
			shownTab?.onHide()
		} finally {
			shownTab = null
			tabTable.clearChildren()
		}
	}

	fun apply() {
		uiManager.setMainMenuBar(metaToolbar.menuBar)
		uiManager.addActor(tabbedPane.layout, growX = true, growY = false)
		uiManager.addTable(tabTable, growX = true, growY = true)
	}

	fun addTab(tab: MetaTab) {
		tabbedPane.add(tab)
	}

	private fun getTab(name: String): MetaTab? =
		tabbedPane.tabs.firstOrNull { it.tabTitle.equals(name, ignoreCase = true) }

	val currentTab: MetaTab? get() = tabbedPane.activeMetaTab
	internal val currentTabValue: ReactiveValue<MetaTab?> get() = tabbedPane.activeMetaTabValue

	/**
	 * @return `true` if the focus was successfully gained, `false` otherwise
	 */
	fun tryFocusTab(name: String): Boolean {
		return getTab(name)?.also { tabbedPane.switchTab(it) } != null
	}

	fun tryCloseTab(name: String) {
		getTab(name)?.removeFromTabPane()
	}
}
