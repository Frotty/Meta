package de.fatox.meta.reactive

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class ReactiveDisposalFuzzTest {
	private enum class Action {
		UPDATE, FAIL_BODY, FAIL_CLEANUP, CLOSE_SELF, CLOSE_DURING_CLEANUP,
		CANCEL_SCOPE, CANCEL_PEER, REPLACE_PEER, CLOSE_DURING_COMPARISON,
	}

	private data class Trace(
		val acquired: MutableList<Int> = mutableListOf(),
		val released: MutableList<Int> = mutableListOf(),
		val peer: MutableList<Int> = mutableListOf(),
		val survivor: MutableList<Int> = mutableListOf(),
	)

	@Test
	fun `reentrant updates release each resource once and only deliver to live subscriptions`() {
		forEachReactiveSeed { seed -> exercise(Random(seed.toLong())) }
	}

	private fun exercise(random: Random) {
		val tick = intSignal(0)
		val inbox = intSignal(0)
		val writes = intSignal(0)
		val actual = Trace()
		val expected = Trace()
		val survivor = writes.subscribe { actual.survivor.add(writes.peekInt()) }
		val failure = IllegalStateException("injected failure")
		var action = Action.UPDATE

		fun open(): ReactiveScope {
			val scope = ReactiveScope()
			val initial = tick.peekInt()
			// Stress cancellation while the owner is validating its sources, before cleanup or
			// the next body can run. Application comparators should normally stay pure.
			val projected = computed<Int>(equals = { old, next ->
				if (action == Action.CLOSE_DURING_COMPARISON) scope.dispose()
				old == next
			}) { tick.intValue }
			fun listen() = scope.subscribe(inbox) { actual.peer.add(inbox.peekInt()) }
			var peer = listen()
			lateinit var owner: Disposable
			owner = scope.effect("owner") {
				val value = projected()
				actual.acquired.add(value)
				onCleanup {
					actual.released.add(value)
					writes.updateInt { it + 1 }
					if (action == Action.CLOSE_DURING_CLEANUP) scope.dispose()
					if (action == Action.FAIL_CLEANUP) throw failure
				}
				if (value != initial) {
					writes.updateInt { it + 1 }
					when (action) {
						Action.FAIL_BODY -> throw failure
						Action.CLOSE_SELF -> owner.dispose()
						Action.CANCEL_PEER -> peer.dispose()
						Action.REPLACE_PEER -> {
							peer.dispose()
							peer = listen()
						}
						else -> Unit
					}
				}
			}
			return scope
		}

		var scope: ReactiveScope? = null
		var reopen = true
		var resource: Int? = null
		var peerLive = false
		var updates = 0
		fun checkTrace(context: String) {
			// Each cleanup and each non-initial acquisition writes once. The survivor sees
			// only the final total, even if a self-disposal released two resources this turn.
			val total = expected.released.size + updates
			if (total > 0 && total != expected.survivor.lastOrNull()) expected.survivor.add(total)
			assertEquals(expected, actual, context)
			assertEquals(if (reopen) 0 else 1, tick.observerList().size, context)
			assertEquals(if (peerLive) 1 else 0, inbox.observerList().size, context)
		}

		try {
			for (step in 1..32) {
				if (reopen) {
					scope?.dispose()
					scope = open()
					resource = step - 1
					expected.acquired.add(step - 1)
					peerLive = true
				}
				action = Action.entries[random.nextInt(Action.entries.size)]
				val context = "step=$step action=$action resource=$resource peerLive=$peerLive"
				val error = runCatching {
					batch {
						// Distinct writes establish queue order independently of subscription order.
						tick.intValue = step
						inbox.intValue = step
						if (action == Action.CANCEL_SCOPE) checkNotNull(scope).dispose()
					}
				}.exceptionOrNull()
				if (error != null && error !== failure) throw AssertionError(context, error)

				// A failed cleanup consumes the old resource and skips acquisition. A failed
				// body already registered its replacement, so that one still needs releasing.
				val cleanupFailed = resource != null && action == Action.FAIL_CLEANUP
				val closed = action == Action.CANCEL_SCOPE || action == Action.CLOSE_DURING_COMPARISON ||
					(resource != null && action == Action.CLOSE_DURING_CLEANUP)
				val acquired = !closed && !cleanupFailed
				resource?.let(expected.released::add)
				if (acquired) {
					expected.acquired.add(step)
					updates++
				}
				if (action == Action.CLOSE_SELF) expected.released.add(step)
				reopen = closed || action == Action.CLOSE_SELF
				resource = if (acquired && !reopen) step else null

				if (closed || action == Action.CANCEL_PEER || action == Action.REPLACE_PEER) peerLive = false
				if (peerLive) expected.peer.add(step)
				if (action == Action.REPLACE_PEER) peerLive = true
				assertSame(if (cleanupFailed || action == Action.FAIL_BODY) failure else null, error, context)
				assertEquals(closed, scope?.isDisposed, context)
				checkTrace(context)
			}
			action = Action.UPDATE
			scope?.dispose()
			resource?.let(expected.released::add)
			reopen = true
			peerLive = false
			tick.intValue = 33
			inbox.intValue = 33
			checkTrace("after teardown")
			assertEquals(expected.acquired, actual.released)
		} finally {
			action = Action.UPDATE
			scope?.dispose()
			survivor.dispose()
		}
		assertTrue(writes.observerList().isEmpty())
	}
}
