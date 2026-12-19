package de.fatox.meta.reactive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class ReactiveLifetimeTest {
	@Test
	fun `refreshing a shared input preserves cancellation order upstream of an unchanged projection`() {
		val source = intSignal(0)
		val tick = intSignal(0)
		val projected = computed { source.intValue }
		val scope = ReactiveScope()
		val shown = mutableListOf<Int>()
		try {
			val view = scope.effect {
				tick.intValue
				tick.intValue // A repeated read must not discard the next dependency either.
				shown.add(projected())
			}
			scope.effect { tick.intValue }
			scope.effect { if (source.intValue == 1) view.dispose() }

			// The close handler is the newest reader of source. Refreshing the view through
			// tick must not re-register the projection ahead of that handler.
			tick.intValue = 1
			source.intValue = 1
			assertEquals(listOf(0, 0), shown)
			assertNoObservers(projected)
		} finally {
			scope.dispose()
		}
	}

	@Test
	fun `a failed refresh drops the unread dependencies while retaining the ones it visited`() {
		val first = intSignal(0)
		val second = intSignal(0)
		val remaining = computed { second.intValue }
		val failure = IllegalStateException("failed after first read")
		val seen = mutableListOf<Int>()
		val binding = effect {
			if (first.intValue == 1) throw failure
			seen.add(remaining())
		}
		try {
			assertSame(failure, assertFailsWith<IllegalStateException> { first.intValue = 1 })
			assertNoObservers(second)
			second.intValue = 2
			first.intValue = 3
			assertEquals(listOf(0, 2), seen)
		} finally {
			binding.dispose()
		}
	}

	@Test
	fun `disposing the owner while checking its second input stops validation immediately`() {
		val source = intSignal(0)
		val other = signal("label")
		val scope = ReactiveScope()
		val projection = computed<Int>(equals = { old, next ->
			scope.dispose()
			old == next
		}) { source.intValue }
		val survivingValues = mutableListOf<Int>()
		val survivor = effect { survivingValues.add(source.intValue) }
		var runs = 0
		var cleanups = 0
		try {
			scope.effect {
				other()
				projection()
				runs++
				onCleanup { cleanups++ }
			}
			source.intValue = 1
			assertTrue(scope.isDisposed)
			assertNoObservers(other)
			assertNoObservers(projection)
			source.intValue = 2
			assertEquals(1, runs)
			assertEquals(1, cleanups)
			assertEquals(listOf(0, 1, 2), survivingValues)
		} finally {
			scope.dispose()
			survivor.dispose()
		}
	}

	@Test
	fun `failed setup preserves the original error and suppresses teardown failure without leaking the chain`() {
		val source = signal(1)
		val derived = computed { source() * 2 }
		val setup = IllegalStateException("setup failed")
		val teardown = IllegalArgumentException("release failed")
		var releases = 0

		val failure = assertFailsWith<IllegalStateException> {
			effect {
				derived()
				onCleanup { throw teardown }
				onCleanup { releases++ }
				throw setup
			}
		}

		assertSame(setup, failure)
		assertSame(teardown, failure.suppressed.single())
		assertEquals(1, releases)
		assertNoObservers(source)
		assertNoObservers(derived)
	}

	@Test
	fun `cleanup belongs only to a running effect even when computing a nested value`() {
		val source = signal(1)
		val released = mutableListOf<String>()
		onCleanup { released.add("outside") }
		val derived = computed {
			onCleanup { released.add("computed") }
			source()
		}
		val view = effect {
			val current = derived()
			untracked { onCleanup { released.add("untracked") } }
			onCleanup { released.add("view $current") }
		}
		source.value = 2
		view.dispose()
		assertEquals(listOf("view 1", "view 2"), released)
	}

	@Test
	fun `disposing a nested scope while queued skips its work and keeps other observers runnable`() {
		val parent = ReactiveScope()
		val child = parent.register(ReactiveScope())
		val source = intSignal(1)
		val derived = computed { source.intValue * 2 }
		val survivingValues = mutableListOf<Int>()
		val survivor = effect { survivingValues.add(derived()) }
		val childValues = mutableListOf<Int>()
		var releases = 0
		child.effect {
			childValues.add(derived())
			onCleanup {
				assertTrue(parent.isDisposed)
				assertTrue(child.isDisposed)
				parent.dispose()
				child.register(Disposable { releases++ })
			}
		}
		try {
			batch {
				source.intValue = 2
				batch {
					assertFalse(parent.isDisposed)
					assertFalse(child.isDisposed)
					parent.dispose()
					assertEquals(1, releases)
					source.intValue = 3
				}
				assertEquals(listOf(2), survivingValues)
			}
			assertEquals(listOf(2), childValues)
			assertEquals(listOf(2, 6), survivingValues)
		} finally {
			parent.dispose()
			survivor.dispose()
		}
		assertNoObservers(source)
	}

	@Test
	fun `final cleanup may publish a state change without rescheduling its own effect`() {
		val open = booleanSignal(true)
		val seen = mutableListOf<Boolean>()
		val observer = effect { seen.add(open.booleanValue) }
		var runs = 0
		val owner = effect {
			open.booleanValue
			runs++
			onCleanup { open.booleanValue = false }
		}
		try {
			owner.dispose()
			assertEquals(listOf(true, false), seen)
			assertEquals(1, runs)
		} finally {
			observer.dispose()
		}
		assertNoObservers(open)
	}

	@Test
	fun `an effect can close itself from cleanup before allocating a replacement`() {
		val source = signal(0)
		val acquired = mutableListOf<Int>()
		lateinit var owner: Disposable
		owner = effect {
			acquired.add(source())
			onCleanup { owner.dispose() }
		}
		source.value = 1
		source.value = 2
		assertEquals(listOf(0), acquired)
		assertNoObservers(source)
	}

	@Test
	fun `self disposal from cleanup drains failing nested resources once and skips the rerun`() {
		val source = signal(0)
		val nestedSource = signal(1)
		val releases = mutableListOf<String>()
		val nestedFailure = IllegalStateException("child release")
		val lastFailure = IllegalArgumentException("last release")
		var runs = 0
		lateinit var owner: Disposable
		owner = effect {
			source()
			runs++
			val nested = effect {
				nestedSource()
				onCleanup {
					releases.add("child")
					throw nestedFailure
				}
			}
			onCleanup {
				releases.add("owner")
				owner.dispose()
			}
			onCleanup { nested.dispose() }
			onCleanup {
				releases.add("last")
				throw lastFailure
			}
		}

		val failure = assertFailsWith<IllegalStateException> { source.value = 1 }
		assertSame(nestedFailure, failure)
		assertSame(lastFailure, failure.suppressed.single())
		owner.dispose()
		source.value = 2
		nestedSource.value = 2
		assertEquals(1, runs)
		assertEquals(listOf("owner", "child", "last"), releases)
		assertNoObservers(source)
		assertNoObservers(nestedSource)
	}

	@Test
	fun `a failed effect switching dependencies releases the old source and retries on the new one`() {
		val switched = signal(false)
		val old = signal(1)
		val replacement = signal(-1)
		val displayed = mutableListOf<Int>()
		val releases = mutableListOf<Int>()
		val view = effect {
			val value = if (switched()) replacement() else old()
			onCleanup { releases.add(value) }
			require(value >= 0)
			displayed.add(value)
		}
		try {
			assertFailsWith<IllegalArgumentException> { switched.value = true }
			assertNoObservers(old)
			old.value = 2
			replacement.value = 3
			assertEquals(listOf(1, 3), displayed)
		} finally {
			view.dispose()
		}
		assertEquals(listOf(1, -1, 3), releases)
		assertNoObservers(replacement)
	}

	@Test
	fun `an attached effect cleans up both the previous value and the fallback after a failed read`() {
		val input = signal("42")
		val parsed = computed { input().toInt() }
		val displayed = mutableListOf<Int?>()
		val released = mutableListOf<Int?>()
		val view = effect {
			val current = try { parsed() } catch (_: NumberFormatException) { null }
			displayed.add(current)
			onCleanup { released.add(current) }
		}
		try {
			input.value = ""
			input.value = "42"
			assertEquals(listOf(42, null, 42), displayed)
			assertEquals(listOf(42, null), released)
		} finally {
			view.dispose()
		}
		assertEquals(displayed, released)
		assertNoObservers(input)
	}

	@Test
	fun `a fallback computed can switch dependencies after an upstream failure`() {
		val input = signal("42")
		val parsed = computed { input().toInt() }
		val fallback = signal(0)
		val selected = computed { try { parsed() } catch (_: NumberFormatException) { fallback() } }
		val displayed = mutableListOf<Int>()
		val view = effect { displayed.add(selected()) }
		try {
			input.value = ""
			fallback.value = 7
			input.value = "42"
			fallback.value = 8
			assertEquals(listOf(42, 0, 7, 42), displayed)
			assertNoObservers(fallback)
		} finally {
			view.dispose()
		}
	}

	@Test
	fun `a surviving view retries when a computed selector breaks a temporary cycle`() {
		val selection = signal("default")
		val follow = computed { selection() == "linked" }
		lateinit var second: ReactiveValue<Int>
		val first = computed { if (follow()) second() else 0 }
		second = computed { first() + 1 }
		val displayed = mutableListOf<Int?>()
		val survivor = effect {
			displayed.add(try { second() } catch (_: ReactiveCycleException) { null })
		}
		val sibling = effect { first() }
		try {
			assertFailsWith<ReactiveCycleException> { selection.value = "linked" }
			sibling.dispose()
			selection.value = "default"
			assertEquals(listOf(1, null, 1), displayed)
		} finally {
			sibling.dispose()
			survivor.dispose()
		}
		assertNoObservers(selection)
	}

	@Test
	fun `a cycle through a dormant dependency releases both computations when the view closes`() {
		val follow = signal(false)
		lateinit var second: ReactiveValue<Int>
		val first = computed { if (follow()) second() else 0 }
		second = computed { first() + 1 }
		// Prime the opposite dependency while neither computation is observed.
		assertEquals(1, second())
		val view = effect { first() }
		try {
			assertFailsWith<ReactiveCycleException> { follow.value = true }
		} finally {
			view.dispose()
		}
		assertNoObservers(follow)
		assertNoObservers(first)
		assertNoObservers(second)
		follow.value = false
		assertEquals(1, second())
	}

	private fun assertNoObservers(source: ReactiveValue<*>) {
		assertTrue(source.observerList().isEmpty(), "A source retained a detached observer")
	}
}
