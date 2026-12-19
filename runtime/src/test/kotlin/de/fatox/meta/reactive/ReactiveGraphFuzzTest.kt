package de.fatox.meta.reactive

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals

internal class ReactiveGraphFuzzTest {
	private enum class Op { ADD, DIFFERENCE, PARITY, CHOOSE }
	private data class Rule(val op: Op, val left: Int, val right: Int = 0, val gate: Int = 0)

	@Test
	fun `lazy graph and subscriptions agree with eager evaluation across writes and lifetimes`() {
		val start = System.getProperty("reactive.fuzz.start", "0").toInt()
		val count = System.getProperty("reactive.fuzz.seeds", "256").toInt()
		require(count > 0)
		repeat(count) { exercise(start + it) }
	}

	private fun exercise(seed: Int) {
		val random = Random(seed.toLong())
		val inputs = listOf(intSignal(0) { a, b -> a / 2 == b / 2 }, signal(0), intSignal(0), signal(0))
		// Start with a shared sum feeding both the condition and a branch. Every new edge
		// points backwards so the reference model can evaluate the entire DAG in one pass.
		val rules = mutableListOf(
			Rule(Op.ADD, 0, 1),
			Rule(Op.PARITY, 4),
			Rule(Op.DIFFERENCE, 4, 2),
			Rule(Op.CHOOSE, 6, 3, gate = 5),
		)
		repeat(4 + random.nextInt(9)) {
			val bound = inputs.size + rules.size
			val op = Op.entries[random.nextInt(Op.entries.size)]
			rules.add(Rule(op, random.nextInt(bound), random.nextInt(bound), random.nextInt(bound)))
		}

		val graph = mutableListOf<ReactiveValue<Int>>()
		graph.addAll(inputs)
		for (rule in rules) {
			graph.add(computed {
				when (rule.op) {
					Op.ADD -> graph[rule.left]() + graph[rule.right]()
					Op.DIFFERENCE -> graph[rule.left]() - graph[rule.right]()
					Op.PARITY -> graph[rule.left]() and 1
					Op.CHOOSE -> if (graph[rule.gate]() and 1 == 0) graph[rule.left]() else graph[rule.right]()
				}
			})
		}

		val model = IntArray(graph.size)
		fun evaluate() {
			for ((offset, rule) in rules.withIndex()) {
				val left = model[rule.left]
				val right = model[rule.right]
				model[inputs.size + offset] = when (rule.op) {
					Op.ADD -> left + right
					Op.DIFFERENCE -> left - right
					Op.PARITY -> Math.floorMod(left, 2)
					Op.CHOOSE -> if (model[rule.gate] % 2 == 0) left else right
				}
			}
		}

		fun write() {
			val index = random.nextInt(inputs.size)
			val next = random.nextInt(8)
			if (index != 0 || model[index] / 2 != next / 2) model[index] = next
			inputs[index].value = next
		}

		val handles = arrayOfNulls<Disposable>(graph.size)
		val deliveries = Array(graph.size) { mutableListOf<Int>() }
		val observers = graph.map { it.observerList() }
		val readers = IntArray(graph.size)

		// Output values alone cannot detect a leak. Work backwards from live subscriptions
		// using the model's selected branches, counting each direct dependency once.
		fun checkSubscriptions() {
			for (i in readers.indices) readers[i] = if (handles[i] == null) 0 else 1
			for (i in graph.lastIndex downTo inputs.size) {
				if (readers[i] == 0) continue
				val rule = rules[i - inputs.size]
				val first = if (rule.op == Op.CHOOSE) rule.gate else rule.left
				val second = when (rule.op) {
					Op.ADD, Op.DIFFERENCE -> rule.right
					Op.PARITY -> first
					Op.CHOOSE -> if (model[rule.gate] % 2 == 0) rule.left else rule.right
				}
				readers[first]++
				if (first != second) readers[second]++
			}
			for (i in readers.indices) {
				check(readers[i] == observers[i].size) {
					"Node $i has ${observers[i].size} observers, expected ${readers[i]}"
				}
			}
		}

		fun toggle(index: Int) {
			val existing = handles[index]
			if (existing != null) {
				existing.dispose()
				handles[index] = null
				return
			}
			// A later subscription to the same node must never hide a stale callback.
			var disposed = false
			val subscription = graph[index].subscribe {
				check(!disposed) { "Disposed subscription called for node $index" }
				deliveries[index].add(graph[index]())
			}
			handles[index] = Disposable {
				disposed = true
				subscription.dispose()
			}
		}

		var step = -1
		try {
			toggle(5)
			toggle(7)
			toggle(graph.lastIndex)
			repeat(250) {
				step = it
				val before = model.copyOf()
				val probe = inputs.size + random.nextInt(rules.size)
				when (random.nextInt(10)) {
					in 0..3 -> write()
					in 4..6 -> batch {
						write()
						batch { repeat(2 + random.nextInt(3)) { write() } }
						check(deliveries.all { it.isEmpty() }) { "Inner batch flushed subscriptions" }
						write()
					}
					7, 8 -> toggle(probe)
					else -> for (i in handles.indices) if (handles[i] != null) toggle(i)
				}
				evaluate()
				for (i in inputs.size until graph.size) {
					val changed = handles[i] != null && model[i] != before[i]
					val expected = if (changed) listOf(model[i]) else emptyList()
					assertEquals(expected, deliveries[i], "Deliveries for node $i")
					deliveries[i].clear()
				}
				// Leave most nodes unread for several writes, then check every dormant chain.
				assertEquals(model[probe], graph[probe](), "Read of node $probe")
				if (step % 20 == 19) {
					for (i in graph.indices) assertEquals(model[i], graph[i](), "Read of node $i")
				}
				checkSubscriptions()
			}
			for (i in handles.indices) if (handles[i] != null) toggle(i)
			checkSubscriptions()
		} catch (failure: Throwable) {
			throw AssertionError("seed=$seed step=$step rules=$rules", failure)
		} finally {
			for (handle in handles) handle?.dispose()
		}
	}
}
