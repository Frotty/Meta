package de.fatox.meta.reactive

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

internal class ReactiveFailureFuzzTest {
	private open class Injected(val site: String) : RuntimeException(site, null, true, false)
	private class Rejected(value: Int) : Injected("input $value")

	// Evaluate only the selected input. Each successful path through the diamond adds 2x and x+1.
	private data class Inputs(val first: Int, val second: Int, val useFirst: Boolean, val fallback: Int) {
		val selected get() = if (useFirst) first else second
		val result get() = if (selected < 0) null else 3 * selected + 1
		val visible get() = result ?: fallback
	}

	@Test
	fun `shared read failures and independent effect errors preserve committed state and recover`() {
		forEachReactiveSeed { seed -> exercise(Random(seed.toLong())) }
	}

	private fun exercise(random: Random) {
		val initial = Inputs(1, 2, true, 0)
		val first = intSignal(initial.first)
		val second = intSignal(initial.second)
		val useFirst = booleanSignal(initial.useFirst)
		val fallback = intSignal(initial.fallback)
		val clock = intSignal(0)
		val checked = computed {
			val value = if (useFirst()) first() else second()
			if (value < 0) throw Rejected(value)
			value
		}
		val doubled = computed { checked() * 2 }
		val incremented = computed { checked() + 1 }
		val total = computed { doubled() + incremented() }
		val display = computed { try { total() } catch (_: Rejected) { fallback() } }

		val scope = ReactiveScope()
		val caught = mutableListOf<Int?>()
		val delivered = mutableListOf<Int>()
		val rendered = mutableListOf<Int>()
		val unrelated = mutableListOf<Int>()
		var listenerError: Injected? = null
		var caughtError: Rejected? = null
		try {
			scope.effect("unrelated") { unrelated.add(clock()) }
			scope.effect("listener") { clock(); listenerError?.let { throw it } }
			scope.effect("display") { rendered.add(display()) }
			scope.effect("fallback") {
				caught.add(try { total() } catch (error: Rejected) {
					caughtError = error
					null
				})
			}
			scope.effect("strict") { delivered.add(total()) }

			var before = initial
			for (step in 1..32) {
				// Always end with a known failure and recovery, including seeds with few random faults.
				val next = when (step) {
					31 -> Inputs(-1, -2, !before.useFirst, before.fallback)
					32 -> initial
					else -> Inputs(random.nextInt(6) - 2, random.nextInt(6) - 2, random.nextBoolean(), random.nextInt(5))
				}
				val tickFirst = random.nextBoolean()
				val abort = step < 32 && random.nextInt(4) == 0
				listenerError = if (step < 32 && random.nextInt(3) == 0) Injected("effect") else null
				caughtError = null
				caught.clear()
				delivered.clear()
				rendered.clear()
				unrelated.clear()

				try {
					val errors = mutableListOf<Injected>()
					fun record(error: Throwable) {
						if (error !is Injected) throw error
						check(error !in errors) { "Repeated failure from ${error.site}" }
						errors.add(error)
						for (suppressed in error.suppressed) record(suppressed)
					}
					try {
						batch {
							if (tickFirst) clock.intValue = step
							first.intValue = next.first
							second.intValue = next.second
							useFirst.booleanValue = next.useFirst
							fallback.intValue = next.fallback
							if (!tickFirst) clock.intValue = step
							if (abort) throw Injected("batch")
						}
					} catch (error: Injected) {
						record(error)
					}

					// Even a failed batch commits its writes. Unchanged successful projections stay quiet,
					// but a fresh rejection reaches both readers whenever the active input or selector changed.
					val changed = before.selected != next.selected || before.useFirst != next.useFirst
					val reject = changed && next.result == null
					val expectedErrors = buildList {
						if (abort) add("batch")
						if (tickFirst && listenerError != null) add("effect")
						if (reject) add("input ${next.selected}")
						if (!tickFirst && listenerError != null) add("effect")
					}
					assertEquals(expectedErrors, errors.map { it.site }, "Primary and suppressed failures")
					if (reject) assertSame<Injected?>(errors.single { it is Rejected }, caughtError)
					val publish = reject || before.result != next.result
					assertEquals(if (publish) listOf(next.result) else emptyList(), caught, "Catching reader")
					assertEquals(if (publish) listOfNotNull(next.result) else emptyList(), delivered, "Strict reader")
					assertEquals(if (next.visible != before.visible) listOf(next.visible) else emptyList(), rendered, "Display")
					assertEquals(listOf(step), unrelated, "Unrelated work must still flush")
					assertEquals(next.visible, display())
					val direct = try { total() } catch (_: Rejected) { null }
					assertEquals(next.result, direct, "Read after flush")
				} catch (failure: Throwable) {
					throw AssertionError("step=$step $before -> $next tickFirst=$tickFirst abort=$abort listener=$listenerError", failure)
				}
				before = next
			}
		} finally {
			scope.dispose()
		}
	}
}
