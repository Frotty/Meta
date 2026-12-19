package de.fatox.meta.api

import de.fatox.meta.reactive.onCleanup
import de.fatox.meta.reactive.signal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

internal class ReactiveScreenAdapterTest {
	@Test
	fun `dispose during hide cannot run the hide hook twice`() {
		val events = mutableListOf<String>()
		val screen = object : ReactiveScreenAdapter() {
			override fun onShown() {
				reactiveScope.effect { onCleanup { events.add("scope") } }
			}

			override fun onHidden() {
				events.add("hidden")
				dispose()
			}

			override fun onDisposed() { events.add("disposed") }
		}
		screen.show()
		screen.hide()
		assertEquals(listOf("hidden", "scope", "disposed"), events)
	}

	@Test
	fun `screen bindings are disposed on hide and recreated on show`() {
		val source = signal(0)
		val screen = TestScreen(source)

		screen.show()
		assertEquals(listOf(0), screen.observed)
		source.value = 1
		assertEquals(listOf(0, 1), screen.observed)

		screen.hide()
		source.value = 2
		assertEquals(listOf(0, 1), screen.observed)

		screen.show()
		assertEquals(listOf(0, 1, 2), screen.observed)
		source.value = 3
		assertEquals(listOf(0, 1, 2, 3), screen.observed)
	}

	@Test
	fun `failed show tears down its partial presentation and can be retried`() {
		val source = signal(0)
		val observed = mutableListOf<Int>()
		var shouldFail = true
		var hiddenCount = 0
		val failure = IllegalStateException("show failed")
		val screen = object : ReactiveScreenAdapter() {
			override fun onShown() {
				reactiveScope.effect { observed.add(source()) }
				if (shouldFail) throw failure
			}

			override fun onHidden() {
				hiddenCount++
			}
		}

		assertEquals(failure, assertFailsWith<IllegalStateException> { screen.show() })
		assertEquals(1, hiddenCount)
		source.value = 1
		assertEquals(listOf(0), observed)

		shouldFail = false
		screen.show()
		assertEquals(listOf(0, 1), observed)
		screen.dispose()
	}

	@Test
	fun `dispose calls its final hook even when hiding and scope cleanup fail`() {
		val hiddenFailure = IllegalStateException("hide failed")
		val cleanupFailure = IllegalArgumentException("cleanup failed")
		var disposedCount = 0
		val screen = object : ReactiveScreenAdapter() {
			override fun onShown() {
				reactiveScope.effect { onCleanup { throw cleanupFailure } }
			}

			override fun onHidden() {
				throw hiddenFailure
			}

			override fun onDisposed() {
				disposedCount++
			}
		}
		screen.show()

		val failure = assertFailsWith<IllegalStateException> { screen.dispose() }
		assertEquals(hiddenFailure, failure)
		assertEquals(listOf(cleanupFailure), failure.suppressed.toList())
		assertEquals(1, disposedCount)
		screen.dispose()
		assertEquals(1, disposedCount)
		assertFailsWith<IllegalStateException> { screen.show() }
	}

	@Test
	fun `dispose tears down the active presentation exactly once`() {
		val screen = TestScreen(signal(0))
		screen.show()

		screen.dispose()
		screen.dispose()

		assertEquals(1, screen.hiddenCount)
		assertEquals(1, screen.disposedCount)
		assertTrue(screen.scopeDisposed)
		assertFailsWith<IllegalStateException> { screen.show() }
	}

	private class TestScreen(private val source: de.fatox.meta.reactive.Signal<Int>) : ReactiveScreenAdapter() {
		val observed = mutableListOf<Int>()
		var hiddenCount = 0
		var disposedCount = 0
		val scopeDisposed: Boolean get() = reactiveScope.isDisposed

		override fun onShown() {
			reactiveScope.effect { observed.add(source()) }
		}

		override fun onHidden() {
			hiddenCount++
		}

		override fun onDisposed() {
			disposedCount++
		}
	}
}
