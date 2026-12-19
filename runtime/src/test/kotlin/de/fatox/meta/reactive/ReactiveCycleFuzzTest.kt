package de.fatox.meta.reactive

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals

internal class ReactiveCycleFuzzTest {
	@Test
	fun `changing dependency cycles recover for attached and dormant readers`() {
		forEachReactiveSeed { seed -> exercise(Random(seed.toLong())) }
	}

	// Each node contributes a different power of two. A terminating path's sum identifies
	// every node it crossed. Encountering a node twice means the read must report a cycle.
	private fun expected(start: Int, links: IntArray): Int? {
		var path = 0
		var node = start
		while (node >= 0) {
			val bit = 1 shl node
			if (path and bit != 0) return null
			path = path or bit
			node = links[node]
		}
		return path
	}

	private fun exercise(random: Random) {
		val size = 3 + random.nextInt(6)
		val links = IntArray(size) { -1 }
		val switches = Array(size) { intSignal(-1) }
		val selectors = Array(size) { i -> computed { switches[i].intValue } }
		val nodes = mutableListOf<ReactiveValue<Int>>()
		repeat(size) { i ->
			nodes.add(computed {
				val next = selectors[i]()
				(1 shl i) + if (next < 0) 0 else nodes[next]()
			})
		}
		fun link(node: Int, next: Int) {
			links[node] = next
			switches[node].intValue = next
		}
		fun read(node: Int): Int? = try {
			nodes[node]()
		} catch (_: ReactiveCycleException) {
			null
		}

		val handles = arrayOfNulls<Disposable>(size)
		val displayed = Array<Int?>(size) { -1 }
		fun toggle(node: Int) {
			val handle = handles[node]
			if (handle != null) {
				handle.dispose()
				handles[node] = null
				return
			}
			displayed[node] = -1
			var disposed = false
			val view = effect("view-$node") {
				check(!disposed) { "Disposed view $node ran again" }
				displayed[node] = read(node)
			}
			handles[node] = Disposable {
				disposed = true
				view.dispose()
			}
		}

		val observers = (switches.toList() + selectors + nodes).map { it.observerList() }
		var step = 0
		fun checkStep(action: String, change: () -> Unit) {
			try {
				change()
				// Check the effects before pulling any cached values ourselves.
				for (i in handles.indices) {
					if (handles[i] != null) assertEquals(expected(i, links), displayed[i], "View $i")
				}
				val probe = random.nextInt(size)
				assertEquals(expected(probe, links), read(probe), "Direct read $probe")
				if (handles.all { it == null }) {
					for (i in nodes.indices) assertEquals(expected(i, links), read(i), "Dormant read $i")
					for (i in observers.indices) check(observers[i].isEmpty()) { "Retained observer at $i" }
				}
			} catch (failure: Throwable) {
				val active = handles.indices.filter { handles[it] != null }
				throw AssertionError("step=$step action=$action links=${links.contentToString()} active=$active", failure)
			}
			step++
		}

		try {
			repeat(3) { round ->
				val order = nodes.indices.toMutableList()
				java.util.Collections.shuffle(order, random)
				checkStep("open chain") {
					batch {
						for (i in order.indices) link(order[i], order.getOrNull(i + 1) ?: -1)
					}
				}
				checkStep("attach") {
					toggle(order.first())
					toggle(order.last())
				}
				checkStep("close ring") { link(order.last(), order.first()) }
				checkStep("detach one") { toggle(if (round == 0) order.first() else order.last()) }
				if (round == 2) {
					checkStep("detach during cycle") { toggle(order.first()) }
					checkStep("reopen during cycle") { toggle(order[1]) }
				}
				checkStep("break ring") { link(random.nextInt(size), -1) }
				repeat(5) {
					val node = random.nextInt(size)
					when (random.nextInt(4)) {
						0 -> checkStep("toggle $node") { toggle(node) }
						1 -> checkStep("rewire pair") {
							batch {
								link(node, random.nextInt(size))
								link(random.nextInt(size), -1)
							}
						}
						else -> checkStep("rewire $node") { link(node, random.nextInt(size)) }
					}
				}
				checkStep("detach all") {
					for (i in handles.indices) if (handles[i] != null) toggle(i)
				}
			}
		} finally {
			for (handle in handles) handle?.dispose()
		}
	}
}
