package de.fatox.meta.perf

import de.fatox.meta.reactive.BooleanSignal
import de.fatox.meta.reactive.ReactiveScope
import de.fatox.meta.reactive.booleanSignal
import de.fatox.meta.reactive.computed
import de.fatox.meta.reactive.effect
import de.fatox.meta.reactive.intSignal
import de.fatox.meta.reactive.observerList
import de.fatox.meta.test.AllocationProbe
import de.fatox.meta.ui.responsive.MetaResponsiveQuery
import de.fatox.meta.ui.responsive.MetaResponsiveState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class ReactiveBudgetTest {
	@Test
	fun `a warmed diamond with a reentrant write delivers every change without allocating`() {
		assumeTrue(AllocationProbe.isSupported)
		val score = intSignal(1000)
		val odd = computed { score.intValue and 1 == 1 }
		val high = computed { score.intValue > 1000 }
		val unlocked = computed { odd() and high() } // Read both branches on every update.
		val enabled = booleanSignal(false)
		val scope = ReactiveScope()
		var deliveries = 0
		try {
			scope.effect { enabled.booleanValue = unlocked() }
			scope.subscribe(enabled) { deliveries++ }
			val warmup = 300
			val iterations = 50
			val bytes = AllocationProbe.measure(warmup, iterations) {
				score.intValue = 1001
				score.intValue = 1000
			}
			assertEquals(2 * (warmup + iterations), deliveries)
			assertEquals(0L, bytes)
		} finally {
			scope.dispose()
		}
	}

	@Test
	fun `resizing after view churn keeps a single active query and allocates nothing`() {
		assumeTrue(AllocationProbe.isSupported)
		val screen = MetaResponsiveState()
		val query = MetaResponsiveQuery(minWidth = 1280f)
		// Track the underlying source directly so a retained query cannot hide behind an unchanged result.
		val revision = screen.javaClass.getDeclaredField("sizeRevision").apply { isAccessible = true }
			.get(screen) as BooleanSignal
		val observers = revision.observerList()
		val wide = screen.matches(query)
		val compact = computed { !wide() }
		var changes = 0
		val active = effect { compact(); changes++ }
		try {
			repeat(1000) {
				val transient = screen.matches(query)
				effect { transient() }.dispose()
			}
			assertEquals(1, observers.size)
			val warmup = 300
			val iterations = 50
			val bytes = AllocationProbe.measure(warmup, iterations) {
				screen.resize(1280f, 720f)
				screen.resize(1279f, 720f)
			}
			assertEquals(1 + 2 * (warmup + iterations), changes)
			assertEquals(0L, bytes)
		} finally {
			active.dispose()
		}
		assertEquals(0, observers.size)
	}
}
