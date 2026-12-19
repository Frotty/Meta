package de.fatox.meta.perf

import de.fatox.meta.reactive.BooleanSignal
import de.fatox.meta.reactive.computed
import de.fatox.meta.reactive.effect
import de.fatox.meta.reactive.observerList
import de.fatox.meta.test.AllocationProbe
import de.fatox.meta.ui.responsive.MetaResponsiveQuery
import de.fatox.meta.ui.responsive.MetaResponsiveState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class ReactiveBudgetTest {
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
