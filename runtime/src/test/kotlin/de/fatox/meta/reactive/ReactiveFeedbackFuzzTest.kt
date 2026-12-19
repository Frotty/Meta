package de.fatox.meta.reactive

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class ReactiveFeedbackFuzzTest {
	private enum class Finish { STOP, SELF_WRITE, DISPOSE_NEXT, RUNAWAY }
	private class Injected : RuntimeException("relay failed", null, true, false)

	@Test
	fun `reentrant writes propagate to the predicted stop and recover on the same ring`() {
		val previous = maxEffectRunsPerFlush
		try {
			forEachReactiveSeed(::exercise)
		} finally {
			maxEffectRunsPerFlush = previous
		}
	}

	private fun exercise(seed: Int) {
		val random = Random(seed.toLong())
		val size = 2 + random.nextInt(6)
		val limit = 2 + random.nextInt(5)
		maxEffectRunsPerFlush = limit
		val cells = Array(size) { intSignal(0) }
		val inputs = Array<ReactiveValue<Int>>(size) { i ->
			if (random.nextBoolean()) computed { cells[i].intValue } else cells[i]
		}
		val handles = arrayOfNulls<Disposable>(size)
		val actual = mutableListOf<Pair<Int, Int>>()
		val expected = IntArray(size)
		val unrelated = intSignal(0)
		var ticks = 0
		val clock = unrelated.subscribe { ticks++ }
		var finish = Finish.STOP
		var stopAt = 0
		var failAt = -1
		var injected = Injected()

		// Each delivery writes to the next cell. Exactly one relay is eligible at a time,
		// so we can predict the entire trace without duplicating the engine's queue.
		fun install(i: Int) {
			handles[i] = inputs[i].subscribe {
				val value = inputs[i]()
				actual.add(i to value)
				check(actual.size <= size * limit) { "Feedback exceeded its per-effect limit" }
				val next = (i + 1) % size
				if (value != stopAt || finish == Finish.RUNAWAY) {
					cells[next].intValue = value + 1
				} else if (finish == Finish.SELF_WRITE) {
					cells[i].intValue = -value
				} else if (finish == Finish.DISPOSE_NEXT) {
					cells[next].intValue = value + 1
					handles[next]!!.dispose()
					handles[next] = null
				}
				if (value == failAt) throw injected
			}
		}

		try {
			for (i in cells.indices) install(i)
			repeat(24) { step ->
				val start = random.nextInt(size)
				// Alternate stress cases with finite cascades on the same, possibly failed graph.
				finish = if (step % 2 == 1) Finish.STOP else Finish.entries[random.nextInt(Finish.entries.size)]
				val runaway = finish == Finish.RUNAWAY
				val length = if (runaway) size * limit else 1 + random.nextInt(size * limit)
				val base = (step + 1) * (size * limit + 1)
				stopAt = base + length - 1
				failAt = if (step % 2 == 0 && random.nextBoolean()) base + random.nextInt(length) else -1
				injected = Injected()
				actual.clear()
				val context = "step=$step start=$start size=$size limit=$limit finish=$finish length=$length failAt=$failAt"
				val error = runCatching {
					batch {
						cells[start].intValue = base
						unrelated.intValue++
					}
				}.exceptionOrNull()
				if (error != null && error !== injected && error !is ReactiveCycleException) {
					throw AssertionError(context, error)
				}
				val cycle = if (failAt >= 0) {
					assertSame(injected, error, context)
					assertEquals(if (runaway) 1 else 0, injected.suppressed.size, context)
					injected.suppressed.firstOrNull()
				} else error
				if (runaway) {
					assertIs<ReactiveCycleException>(cycle, context)
					assertTrue(cycle.suppressed.isEmpty(), context)
				} else {
					assertEquals(null, cycle, context)
				}

				assertEquals(step + 1, ticks, context)
				assertEquals(List(length) { (start + it) % size to base + it }, actual, context)
				for (i in 0 until length) expected[(start + i) % size] = base + i
				val next = (start + length) % size
				if (runaway || finish == Finish.DISPOSE_NEXT) expected[next] = stopAt + 1
				if (finish == Finish.SELF_WRITE) expected[(start + length - 1) % size] = -stopAt
				for (i in cells.indices) assertEquals(expected[i], cells[i].peekInt(), context)
				if (finish == Finish.DISPOSE_NEXT) {
					assertTrue(cells[next].observerList().isEmpty(), context)
					install(next)
				}
			}
		} finally {
			clock.dispose()
			for (handle in handles) handle?.dispose()
		}
		assertTrue(cells.all { it.observerList().isEmpty() })
	}
}
