package de.fatox.meta.perf

import de.fatox.meta.entity.MetaSpatialIndex
import de.fatox.meta.test.AllocationProbe
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

class SpatialIndexBudgetTest {
	@Test
	fun `dense spatial queries retain slot order without allocating sort scratch`() {
		assumeTrue(AllocationProbe.isSupported)
		// Consecutively filed cells produce long descending runs in the intrusive chains.
		val count = 8192
		val index = MetaSpatialIndex(1f)
		index.update(FloatArray(count) { (it / 128 % 8).toFloat() }, FloatArray(count) { (it / 1024).toFloat() }, count)
		val bytes = AllocationProbe.measure(warmup = 300, iterations = 50) {
			var expected = 0
			index.forEachInBounds(0f, 0f, 7f, 7f, 0f) { check(it == expected++) }
			check(expected == count)
		}
		assertEquals(0L, bytes)
	}
}
