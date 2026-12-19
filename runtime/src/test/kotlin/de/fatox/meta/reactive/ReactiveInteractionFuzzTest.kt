package de.fatox.meta.reactive

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class ReactiveInteractionFuzzTest {
	private class Fault(val site: String) : RuntimeException(site, null, true, false)

	// A ring has either one exit or none. Walking to the exit adds one per edge.
	// Negative inputs fail at the exit. A closed ring never reads the input.
	private data class Frame(val exit: Int, val input: Int) {
		val failure get() = when {
			exit < 0 -> "cycle"
			input < 0 -> "input $input"
			else -> null
		}

		fun result(start: Int, size: Int) = when {
			exit < 0 -> -1
			input < 0 -> -2
			else -> input + (exit - start + size) % size
		}
	}

	private fun failures(error: Throwable?) = buildList {
		fun record(cause: Throwable) {
			add(when (cause) {
				is Fault -> cause.site
				is ReactiveCycleException -> if ("survivor" in cause.message.orEmpty()) "limit" else "cycle"
				else -> throw cause
			})
			for (suppressed in cause.suppressed) record(suppressed)
		}
		if (error != null) record(error)
	}

	@Test
	fun `failed readers can close and repair a cycle while feedback is still flushing`() {
		val previous = maxEffectRunsPerFlush
		try {
			forEachReactiveSeed { exercise(Random(it.toLong())) }
		} finally {
			maxEffectRunsPerFlush = previous
		}
	}

	private fun exercise(random: Random) {
		val size = 2 + random.nextInt(5)
		val limit = 3 + random.nextInt(4)
		maxEffectRunsPerFlush = limit
		val exit = intSignal(0)
		val input = intSignal(0)
		val advance = intSignal(0)
		val selectors = Array(size) { i -> computed { exit.intValue == i } }
		val nodes = mutableListOf<ReactiveValue<Int>>()
		repeat(size) { i ->
			nodes.add(computed {
				if (selectors[i]()) {
					val value = input.intValue
					if (value < 0) throw Fault("input $value")
					value
				} else nodes[(i + 1) % size]() + 1
			})
		}
		fun publish(frame: Frame) {
			exit.intValue = frame.exit
			input.intValue = frame.input
		}

		val start = random.nextInt(size)
		val displayed = mutableListOf<Int>()
		var active = false
		val survivor = effect("survivor") {
			displayed.add(try { nodes[start]() } catch (_: ReactiveCycleException) {
				-1
			} catch (_: Fault) {
				-2
			})
			// Queue the next edit behind both readers, even if the strict one threw.
			if (active) advance.updateInt { it + 1 }
		}
		try {
			repeat(12) { step ->
				// Every seed starts with both kinds of cycle, a cleanup that edits the ring
				// and throws, and a rejected input. Then vary their positions and combinations.
				val peer = random.nextInt(size)
				val count = if (step == 0) limit + 1 else 3 + random.nextInt(limit - 1)
				val closeAt = if (step == 0) 0 else random.nextInt(count - 1)
				val inCleanup = step == 0 || random.nextBoolean()
				val failCleanup = step == 0 || random.nextBoolean()
				val failRelay = random.nextInt(count + 1)
				val abort = random.nextBoolean()
				val base = (step + 1) * 100
				val frames = mutableListOf<Frame>()
				repeat(count) { i ->
					// Consecutive closed rings have no observable change. Every other edit
					// gets a disjoint range so the survivor must acknowledge it exactly once.
					val cycle = if (step == 0) i == 0 else frames.lastOrNull()?.exit != -1 && random.nextBoolean()
					val reject = if (step == 0) i == 1 else random.nextBoolean()
					val value = base + i * 10
					frames.add(Frame(if (cycle) -1 else random.nextInt(size), if (reject) -value else value))
				}
				val owner = ReactiveScope()
				val delivered = mutableListOf<Int>()
				val released = mutableListOf<Int>()
				var runs = 0
				var index = 0
				owner.effect("strict") {
					val id = runs++
					onCleanup {
						released.add(id)
						if (owner.isDisposed && active) {
							if (inCleanup) publish(frames[closeAt + 1])
							if (failCleanup) throw Fault("cleanup")
						}
					}
					delivered.add(nodes[peer]())
				}
				val relay = advance.subscribe {
					val current = index++
					if (index < count && (current != closeAt || !inCleanup)) publish(frames[index])
					// Either the cleanup makes the next edit or we cancel an already queued reader.
					if (current == closeAt) owner.dispose()
					if (current == failRelay) throw Fault("relay")
				}
				try {
					displayed.clear()
					delivered.clear()
					active = true
					val error = runCatching {
						batch {
							publish(frames.first())
							if (abort) throw Fault("batch")
						}
					}.exceptionOrNull()
					active = false
					val expected = buildList {
						if (abort) add("batch")
						for (i in 0 until minOf(count, limit)) {
							if (i <= closeAt) frames[i].failure?.let { add(it) }
							if (i == closeAt && failCleanup) add("cleanup")
							else if (i == failRelay) add("relay")
						}
						if (count > limit) add("limit")
					}
					assertEquals(expected, failures(error), "Primary and suppressed failures")
					assertEquals(frames.last(), Frame(exit.peekInt(), input.peekInt()), "Final committed edit")
					assertEquals(frames.take(limit).map { it.result(start, size) }, displayed, "Survivor")
					assertEquals(frames.take(closeAt + 1).filter { it.failure == null }.map { it.result(peer, size) }, delivered)
					assertTrue(owner.isDisposed)
					assertEquals((0..(closeAt + 1)).toList(), released, "Release the initial and each updated binding once")
					assertEquals(minOf(count, limit), index, "Feedback deliveries")

					// A tripped run limit leaves one committed edit. Recover without pulling the graph
					// ourselves first, so a stale or disconnected survivor cannot pass by accident.
					val recovery = Frame(random.nextInt(size), base + 90)
					displayed.clear()
					batch { publish(recovery) }
					assertEquals(listOf(recovery.result(start, size)), displayed, "Recovery")
					for (i in nodes.indices) assertEquals(recovery.result(i, size), nodes[i]())
				} catch (failure: Throwable) {
					throw AssertionError("step=$step start=$start peer=$peer limit=$limit frames=$frames " +
						"close=$closeAt inCleanup=$inCleanup failCleanup=$failCleanup failRelay=$failRelay abort=$abort", failure)
				} finally {
					active = false
					relay.dispose()
					owner.dispose()
				}
			}
		} finally {
			survivor.dispose()
		}
		for (value in listOf(input, exit, advance) + selectors + nodes) assertTrue(value.observerList().isEmpty())
	}
}
