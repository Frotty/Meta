package de.fatox.meta.reactive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class ReactivePropagationTest {
	@Test
	fun `a comparison that breaks a cycle updates a selector checked earlier in the same pass`() {
		val follow = booleanSignal(true)
		val tick = intSignal(0)
		val parity = computed<Int>(equals = { old, next ->
			follow.booleanValue = false
			old == next
		}) { tick.intValue % 2 }
		val selector = computed {
			val enabled = follow.booleanValue
			parity()
			enabled
		}
		lateinit var last: ReactiveValue<Int>
		val first = computed { if (selector()) last() else 7 }
		last = computed { first() + 1 }
		val seen = mutableListOf<Int?>()
		val survivor = effect {
			seen.add(try { last() } catch (_: ReactiveCycleException) { null })
		}
		try {
			tick.intValue = 2
			assertEquals(listOf(null, 8), seen)
			assertEquals(8, last())
		} finally {
			survivor.dispose()
		}
	}

	@Test
	fun `an effect requeued during comparison sees changes exactly once in either read order`() {
		for (readCounterFirst in listOf(false, true)) checkReentrantComparison(readCounterFirst)
	}

	private fun checkReentrantComparison(readCounterFirst: Boolean) {
		val source = intSignal(0)
		val comparisons = intSignal(0)
		// Stress the queue with a reentrant comparator. Ordinary comparators should be pure.
		val projection = computed<Int>(equals = { old, next ->
			comparisons.updateInt { it + 1 }
			old == next
		}) { source.intValue % 2 }
		val seen = mutableListOf<Pair<Int, Int>>()
		val binding = effect {
			if (readCounterFirst) {
				val count = comparisons.intValue
				seen.add(projection() to count)
			} else {
				seen.add(projection() to comparisons.intValue)
			}
		}
		try {
			source.intValue = 1
			source.intValue = 3 // The projection stays equal, but its comparison changed another input.
			source.intValue = 4
			assertEquals(listOf(0 to 0, 1 to 1, 1 to 2, 0 to 3), seen, "counter first = $readCounterFirst")
		} finally {
			binding.dispose()
		}
	}

	@Test
	fun `a successful batch propagates an effect failure after flushing other observers`() {
		val source = signal(0)
		val projected = computed { source() * 2 }
		val failure = IllegalStateException("render failed")
		val seen = mutableListOf<Int>()
		val scope = ReactiveScope()
		try {
			scope.effect { seen.add(projected()) }
			scope.effect { if (projected() == 4) throw failure }
			val thrown = assertFailsWith<IllegalStateException> {
				batch {
					source.value = 1
					source.value = 2
					assertEquals(listOf(0), seen)
				}
			}
			assertSame(failure, thrown)
			assertEquals(listOf(0, 4), seen)
			source.value = 3
			assertEquals(listOf(0, 4, 6), seen)
		} finally {
			scope.dispose()
		}
	}

	@Test
	fun `catching an inner batch error leaves the outer flush deferred`() {
		val first = signal(1)
		val second = intSignal(2)
		val total = computed { first() + second.intValue }
		val seen = mutableListOf<Int>()
		val binding = effect { seen.add(total()) }
		try {
			batch {
				first.value = 10
				assertFailsWith<IllegalStateException> {
					batch {
						second.intValue = 20
						error("inner batch stopped")
					}
				}
				assertEquals(30, total(), "The inner writes are already committed")
				assertEquals(listOf(3), seen)
				first.value = 11
			}
			assertEquals(listOf(3, 31), seen)
			second.intValue = 21
			assertEquals(listOf(3, 31, 32), seen)
		} finally {
			binding.dispose()
		}
	}

	@Test
	fun `writes from a subscriber during a flush reach a shared projection together`() {
		val request = intSignal(1)
		val width = intSignal(2)
		val height = intSignal(3)
		val area = computed { width.intValue * height.intValue }
		val summary = computed { "${width.intValue}x${height.intValue}=${area()}" }
		val seen = mutableListOf<String>()
		val scope = ReactiveScope()
		try {
			scope.effect { seen.add(summary()) }
			scope.subscribe(request) {
				width.intValue = 2 * request.intValue
				height.intValue = 3 * request.intValue
			}
			batch {
				request.intValue = 2
				request.intValue = 3
			}
			assertEquals(listOf("2x3=6", "6x9=54"), seen)
			request.intValue = 4
			assertEquals(listOf("2x3=6", "6x9=54", "8x12=96"), seen)
		} finally {
			scope.dispose()
		}
	}

	@Test
	fun `normalizing a computed input does not silence the next external change`() {
		val source = intSignal(1)
		val doubled = computed { source.intValue * 2 }
		val label = computed { doubled().toString() }
		val seen = mutableListOf<String>()
		val binding = effect("normalize") {
			val text = label()
			seen.add(text)
			if (text == "0") source.intValue = 1
		}
		try {
			source.intValue = 0
			assertEquals(1, source.peekInt())
			assertEquals(listOf("2", "0"), seen, "The correction must not re-enter the running binding")
			source.intValue = 3
			assertEquals(listOf("2", "0", "6"), seen)
		} finally {
			binding.dispose()
		}
	}

	@Test
	fun `a dormant branch can become active without notifying an unchanged projection`() {
		val first = signal("a")
		val second = signal("b")
		val useFirst = booleanSignal(true)
		val firstLabel = computed { first().uppercase() }
		val secondLabel = computed { second().uppercase() }
		val selected = computed { if (useFirst()) firstLabel() else secondLabel() }
		assertEquals("B", secondLabel())
		val seen = mutableListOf<String>()
		val binding = effect { seen.add(selected()) }
		try {
			batch {
				second.value = "a"
				useFirst.booleanValue = false
				assertEquals("A", selected())
				first.value = "obsolete"
			}
			assertEquals(listOf("A"), seen)
			batch {
				second.value = "c"
				first.value = "d"
			}
			assertEquals(listOf("A", "C"), seen)
			first.value = "ignored"
			assertEquals(listOf("A", "C"), seen)
		} finally {
			binding.dispose()
		}
	}

	@Test
	fun `a cycle through computed values can resume on the same graph after breaking the loop`() {
		val previousLimit = maxEffectRunsPerFlush
		val scope = ReactiveScope()
		val left = intSignal(0)
		val right = intSignal(0)
		val leftValue = computed { left.intValue }
		val rightValue = computed { right.intValue }
		var feedback = false
		var observed = 0
		try {
			maxEffectRunsPerFlush = 5
			scope.effect("forward") { right.intValue = leftValue() + 1 }
			scope.effect("feedback") {
				observed = rightValue()
				if (feedback) left.intValue = observed + 1
			}
			feedback = true
			val failure = assertFailsWith<ReactiveCycleException> { left.intValue = 1 }
			assertTrue(failure.message.orEmpty().contains("forward"))
			feedback = false
			left.intValue = 100
			assertEquals(101, observed)
		} finally {
			maxEffectRunsPerFlush = previousLimit
			scope.dispose()
		}
	}

	@Test
	fun `switching the direction of a dormant dependency is safe and a real cycle can recover`() {
		val leftDependsOnRight = signal(false)
		val rightDependsOnLeft = signal(true)
		lateinit var right: ReactiveValue<Int>
		val left = computed { if (leftDependsOnRight()) right() + 1 else 1 }
		right = computed { if (rightDependsOnLeft()) left() + 1 else 10 }
		assertEquals(2, right())
		batch {
			leftDependsOnRight.value = true
			rightDependsOnLeft.value = false
		}
		val seen = mutableListOf<Int>()
		val binding = effect { seen.add(left()) }
		try {
			assertEquals(listOf(11), seen)
			assertFailsWith<ReactiveCycleException> { rightDependsOnLeft.value = true }
			assertEquals(listOf(11), seen)
			leftDependsOnRight.value = false
			assertEquals(listOf(11, 1), seen)
			assertEquals(2, right())
		} finally {
			binding.dispose()
		}
	}
}
