package de.fatox.meta.ui.components

import com.badlogic.gdx.scenes.scene2d.ui.Table
import de.fatox.meta.reactive.subscribe
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.tabs.MetaTab
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class MetaTabbedPaneTest {
	@BeforeEach
	fun setup() = MetaHeadlessUi.install()

	@AfterEach
	fun teardown() = MetaHeadlessUi.dispose()

	@Test
	fun `closing an active tab switches presentation before disposing the old tab`() {
		val events = mutableListOf<String>()
		val pane = MetaTabbedPane()
		val old = tab("Old") { events.add("dispose") }
		val next = tab("Next")
		pane.add(old)
		pane.add(next)
		val subscription = pane.activeMetaTabValue.subscribe { events.add("switch") }
		try {
			pane.remove(old)
			assertSame(next, pane.activeMetaTab)
			assertEquals(listOf("switch", "dispose"), events)
		} finally {
			subscription.dispose()
		}
	}

	@Test
	fun `a failed tab disposal cannot leave an already removed tab active`() {
		val pane = MetaTabbedPane()
		val old = tab("Old") { error("Failed to dispose") }
		val next = tab("Next")
		pane.add(old)
		pane.add(next)
		assertFailsWith<IllegalStateException> { pane.remove(old) }
		assertSame(next, pane.activeMetaTab)
		assertEquals(1, pane.tabs.size)
	}

	@Test
	fun `listeners can remove themselves without skipping another listener`() {
		val events = mutableListOf<String>()
		val pane = MetaTabbedPane()
		pane.add(tab("Old"))
		val next = tab("Next")
		pane.add(next)
		pane.addListener(object : MetaTabbedPaneAdapter() {
			override fun switchedMetaTab(tab: MetaTab) {
				pane.removeListener(this)
				events.add("first")
			}
		})
		pane.addListener(object : MetaTabbedPaneAdapter() {
			override fun switchedMetaTab(tab: MetaTab) {
				events.add("second")
			}
		})

		pane.switchTab(next)
		assertEquals(listOf("first", "second"), events)
	}

	private fun tab(title: String, onDispose: () -> Unit = {}) = object : MetaTab() {
		override val tabTitle = title
		override val contentTable = Table()
		override fun dispose() = onDispose()
	}
}
