package de.fatox.meta.reactive

import de.fatox.meta.concurrent.MetaThreads

/**
 * A tiny, dependency-free fine-grained reactivity core - `signal` / `computed` / `effect` / `batch` / `untracked`
 * - in the spirit of SolidJS / Angular & Preact signals. It exists so the client can have ONE ground truth for a
 * piece of state and let consumers (UI labels, lists) update themselves when it changes, instead of every screen
 * manually re-querying and rebuilding.
 *
 * Semantics:
 *  - **Automatic dependency tracking.** Reading a [signal]/[computed] while a [computed] or [effect] is running
 *    subscribes that observer to it. No manual subscribe/unsubscribe.
 *  - **Lazy computed.** A [computed] only recomputes when read (or pulled by a running effect) *and* a dependency
 *    actually changed. Unobserved computeds cost nothing.
 *  - **Glitch-free.** Uses two-level invalidation (CHECK = "a dependency *might* have changed", DIRTY = "definitely
 *    changed") so a diamond `a -> {b, c} -> d` recomputes `d` once, never with a half-updated input, and an effect
 *    never runs for a derived value that re-evaluated to the same result.
 *  - **Batched effects.** Effects run synchronously after the triggering write; wrap multiple writes in [batch] to
 *    flush dependent effects once.
 *  - **Cycle-safe.** A run-away feedback loop between effects (A writes a signal that re-triggers B which writes a
 *    signal that re-triggers A...) is capped per flush: see [maxEffectRunsPerFlush] / [ReactiveCycleException].
 *    Two milder cases never run away at all: a loop in which *nothing actually changes* is impossible by
 *    construction (an effect only re-runs when a source's value really changed), and an effect that writes a
 *    signal it reads itself does not re-trigger *itself* mid-run (it is already marked dirty), so it converges.
 *
 * **Lifecycle & disposal:** there is no GC-driven teardown. A live [effect] is kept alive (and keeps the actors it
 * captures alive) by the signals it observes, so it runs until you [Disposable.dispose] it. Anything created for a
 * *transient* owner (a screen, a window that is recreated, a temporary view) MUST be disposed with that owner -
 * register it in a [ReactiveScope] and dispose the scope on the owner's teardown (`Screen.dispose`, window close,
 * etc.). Effects that live for the whole app (e.g. on a DI singleton) can simply never be disposed.
 *
 * **Threading:** NOT thread-safe - drive it from one thread (in this app, the libGDX GL/render thread). Setting a
 * signal runs its dependent effects synchronously on the calling thread, so as long as writes happen on the GL
 * thread (e.g. `RestHandler` already dispatches its callbacks there) effects may safely mutate scene2d UI.
 */

/** Read-only reactive value. Reading [value] (or invoking it) inside a [computed]/[effect] subscribes to it. */
interface ReactiveValue<out T> {
	val value: T
	operator fun invoke(): T = value
}

/** A writable reactive cell. */
interface Signal<T> : ReactiveValue<T> {
	override var value: T

	/** Read the current value WITHOUT subscribing the running observer (same as [untracked] for one read). */
	fun peek(): T

	/** Atomically set based on the current value, e.g. `count.update { it + 1 }`. */
	fun update(transform: (T) -> T) {
		value = transform(peek())
	}
}

/** Primitive equality policy for [BooleanSignal]. */
fun interface BooleanEquality {
	fun areEqual(current: Boolean, next: Boolean): Boolean
}

/** Primitive update operation for [BooleanSignal]. */
fun interface BooleanTransform {
	fun apply(value: Boolean): Boolean
}

/** Boolean-specialized [Signal]. Use its specialized members outside generic compatibility boundaries. */
interface BooleanSignal : Signal<Boolean> {
	var booleanValue: Boolean
	override var value: Boolean
		get() = booleanValue
		set(value) { booleanValue = value }
	override operator fun invoke(): Boolean = booleanValue
	override fun peek(): Boolean = peekBoolean()
	fun peekBoolean(): Boolean
	fun updateBoolean(transform: BooleanTransform) {
		booleanValue = transform.apply(peekBoolean())
	}
}

/** Primitive equality policy for [IntSignal]. */
fun interface IntEquality {
	fun areEqual(current: Int, next: Int): Boolean
}

/** Primitive update operation for [IntSignal]. */
fun interface IntTransform {
	fun apply(value: Int): Int
}

/** Int-specialized [Signal]. Use its specialized members outside generic compatibility boundaries. */
interface IntSignal : Signal<Int> {
	var intValue: Int
	override var value: Int
		get() = intValue
		set(value) { intValue = value }
	override operator fun invoke(): Int = intValue
	override fun peek(): Int = peekInt()
	fun peekInt(): Int
	fun updateInt(transform: IntTransform) {
		intValue = transform.apply(peekInt())
	}
}

/** Primitive equality policy for [LongSignal]. */
fun interface LongEquality {
	fun areEqual(current: Long, next: Long): Boolean
}

/** Primitive update operation for [LongSignal]. */
fun interface LongTransform {
	fun apply(value: Long): Long
}

/** Long-specialized [Signal]. Use its specialized members outside generic compatibility boundaries. */
interface LongSignal : Signal<Long> {
	var longValue: Long
	override var value: Long
		get() = longValue
		set(value) { longValue = value }
	override operator fun invoke(): Long = longValue
	override fun peek(): Long = peekLong()
	fun peekLong(): Long
	fun updateLong(transform: LongTransform) {
		longValue = transform.apply(peekLong())
	}
}

/** Primitive equality used by [FloatSignal], avoiding the boxing of `(Float, Float) -> Boolean`. */
fun interface FloatEquality {
	fun areEqual(current: Float, next: Float): Boolean
}

/** Primitive transform used by [FloatSignal.updateFloat], avoiding a boxed `Function1<Float, Float>` call. */
fun interface FloatTransform {
	fun apply(value: Float): Float
}

/**
 * A float-specialized [Signal]. Use [floatValue], [peekFloat], and [updateFloat] in allocation-sensitive code.
 *
 * The inherited [value] and [peek] members preserve interoperability with APIs accepting `Signal<Float>`, but that
 * generic route necessarily boxes on the JVM. The specialized members keep storage, comparison, reads, and writes
 * primitive while retaining the same dependency tracking, batching, cycle detection, and effect semantics.
 */
interface FloatSignal : Signal<Float> {
	var floatValue: Float

	override var value: Float
		get() = floatValue
		set(value) {
			floatValue = value
		}

	override operator fun invoke(): Float = floatValue
	override fun peek(): Float = peekFloat()

	/** Read the current primitive value without subscribing the running observer. */
	fun peekFloat(): Float

	/** Atomically update through a primitive SAM. */
	fun updateFloat(transform: FloatTransform) {
		floatValue = transform.apply(peekFloat())
	}
}

/** Primitive equality policy for [DoubleSignal]. */
fun interface DoubleEquality {
	fun areEqual(current: Double, next: Double): Boolean
}

/** Primitive update operation for [DoubleSignal]. */
fun interface DoubleTransform {
	fun apply(value: Double): Double
}

/** Double-specialized [Signal]. Use its specialized members outside generic compatibility boundaries. */
interface DoubleSignal : Signal<Double> {
	var doubleValue: Double
	override var value: Double
		get() = doubleValue
		set(value) { doubleValue = value }
	override operator fun invoke(): Double = doubleValue
	override fun peek(): Double = peekDouble()
	fun peekDouble(): Double
	fun updateDouble(transform: DoubleTransform) {
		doubleValue = transform.apply(peekDouble())
	}
}

/** Handle returned by [effect]; call [dispose] to stop it and release its subscriptions. */
fun interface Disposable {
	fun dispose()
}

/** Creates a writable [Signal] with the given [initial] value. [equals] decides whether a write is a real change. */
fun <T> signal(initial: T, equals: (T, T) -> Boolean = { a, b -> a == b }): Signal<T> = SignalNode(initial, equals)

/** Creates a boolean-specialized writable signal with exact equality. */
fun booleanSignal(initial: Boolean): BooleanSignal = BooleanSignalNode(initial, EXACT_BOOLEAN_EQUALITY)
/** Creates a boolean-specialized writable signal with custom primitive equality. */
fun booleanSignal(initial: Boolean, equals: BooleanEquality): BooleanSignal = BooleanSignalNode(initial, equals)

/** Creates an int-specialized writable signal with exact equality. */
fun intSignal(initial: Int): IntSignal = IntSignalNode(initial, EXACT_INT_EQUALITY)
/** Creates an int-specialized writable signal with custom primitive equality. */
fun intSignal(initial: Int, equals: IntEquality): IntSignal = IntSignalNode(initial, equals)

/** Creates a long-specialized writable signal with exact equality. */
fun longSignal(initial: Long): LongSignal = LongSignalNode(initial, EXACT_LONG_EQUALITY)
/** Creates a long-specialized writable signal with custom primitive equality. */
fun longSignal(initial: Long, equals: LongEquality): LongSignal = LongSignalNode(initial, equals)

/** Creates a float-specialized writable signal with exact primitive equality. */
fun floatSignal(initial: Float): FloatSignal = FloatSignalNode(initial, EXACT_FLOAT_EQUALITY)

/** Creates a float-specialized writable signal using the supplied allocation-free primitive equality. */
fun floatSignal(initial: Float, equals: FloatEquality): FloatSignal = FloatSignalNode(initial, equals)

/** Creates a double-specialized writable signal with exact bit equality. */
fun doubleSignal(initial: Double): DoubleSignal = DoubleSignalNode(initial, EXACT_DOUBLE_EQUALITY)
/** Creates a double-specialized writable signal with custom primitive equality. */
fun doubleSignal(initial: Double, equals: DoubleEquality): DoubleSignal = DoubleSignalNode(initial, equals)

/**
 * Creates a lazily evaluated, memoized derived value. Keep [compute] pure.
 * Readers of the same failed evaluation see the same exception at their read site, so they can
 * choose a fallback. A subsequent change lets the computation retry even after a dependency cycle.
 */
fun <T> computed(equals: (T, T) -> Boolean = { a, b -> a == b }, compute: () -> T): ReactiveValue<T> =
	ComputedNode(compute, equals)

/**
 * Runs [run] immediately, tracking every signal/computed it reads, then re-runs it whenever any of those change.
 * Use [onCleanup] inside [run] to release resources (listeners, actors) before each re-run and on [dispose].
 *
 * @param name optional label used only in diagnostics (e.g. the [ReactiveCycleException] message). Free to omit.
 */
fun effect(name: String? = null, run: () -> Unit): Disposable {
	val node = EffectNode(run, name)
	try {
		node.runInitial()
	} catch (failure: Throwable) {
		try {
			node.dispose()
		} catch (disposeFailure: Throwable) {
			collectFailure(failure, disposeFailure)
		}
		throw failure
	}
	return node
}

/**
 * Registers an untracked callback to run before the current [effect] re-runs and when it is disposed.
 * Runs immediately if that effect already disposed itself during this invocation. No-op outside an effect.
 */
fun onCleanup(block: () -> Unit) {
	(currentObserver as? EffectNode)?.addCleanup(block)
}

/** Defers dependent-effect execution until [block] returns, so a burst of writes flushes effects once. */
fun <T> batch(block: () -> T): T {
	batchDepth++
	var thrown: Throwable? = null
	try {
		return block()
	} catch (t: Throwable) {
		thrown = t
		throw t
	} finally {
		batchDepth--
		if (batchDepth == 0) flushBatch(thrown)
	}
}

// Both normal and exceptional exits commit their writes. Preserve the block's failure
// as the primary exception if flushing those writes also fails.
private fun flushBatch(blockFailure: Throwable?) {
	try {
		flushEffects()
	} catch (flushError: Throwable) {
		if (blockFailure == null) throw flushError
		collectFailure(blockFailure, flushError)
	}
}

/** Runs [block] without subscribing the currently-running observer to anything read inside it. */
fun <T> untracked(block: () -> T): T {
	val prev = currentObserver
	currentObserver = null
	try {
		return block()
	} finally {
		currentObserver = prev
	}
}

/**
 * Subscribes [block] to this reactive value, running it on every change AFTER the current one (NOT immediately).
 * This is the listener/observer shape - register once, get called whenever the value changes - implemented on top
 * of [effect]. Returns a [Disposable] to unsubscribe.
 */
fun ReactiveValue<*>.subscribe(block: () -> Unit): Disposable {
	var primed = false
	return effect {
		value // read to subscribe
		// The callback runs untracked so signals it happens to read don't become extra triggers.
		if (primed) untracked(block) else primed = true
	}
}

fun BooleanSignal.subscribe(block: () -> Unit): Disposable {
	var primed = false
	return effect {
		booleanValue
		if (primed) untracked(block) else primed = true
	}
}

fun IntSignal.subscribe(block: () -> Unit): Disposable {
	var primed = false
	return effect {
		intValue
		if (primed) untracked(block) else primed = true
	}
}

fun LongSignal.subscribe(block: () -> Unit): Disposable {
	var primed = false
	return effect {
		longValue
		if (primed) untracked(block) else primed = true
	}
}

/** Primitive [FloatSignal] subscription that tracks [FloatSignal.floatValue] without boxing the observed read. */
fun FloatSignal.subscribe(block: () -> Unit): Disposable {
	var primed = false
	return effect {
		floatValue
		if (primed) untracked(block) else primed = true
	}
}

fun DoubleSignal.subscribe(block: () -> Unit): Disposable {
	var primed = false
	return effect {
		doubleValue
		if (primed) untracked(block) else primed = true
	}
}

/**
 * Thrown by a signal write (from inside [flushEffects]) when a single effect runs more than [maxEffectRunsPerFlush]
 * times during one synchronous flush - the signature of a feedback loop between effects. It is a normal exception,
 * so a game can catch it at its top-level loop / `RestHandler` callback and recover (log, reset state, show a toast)
 * instead of freezing. The offending effect's [effect] name is included when one was supplied.
 */
class ReactiveCycleException(message: String) : RuntimeException(message)

/**
 * Safety cap: the maximum number of times any one effect may execute within a single flush before a
 * [ReactiveCycleException] is raised. Generous by default - a healthy effect runs once (occasionally a few times) per
 * flush - so hitting it means a genuine cycle. Tune per game if you have a legitimate deep cascade.
 */
var maxEffectRunsPerFlush: Int = 1000

/**
 * Owns a set of [Disposable]s (effects, [subscribe]s, nested scopes) and tears them all down together. Use one per
 * transient lifecycle - a `Screen`, a recreated window, a view - and call [dispose] from that owner's teardown so its
 * effects stop running and release the actors they captured. Mirrors Angular's "effects die with their context".
 *
 * Registering after the scope is already disposed immediately disposes the newcomer, so late async wiring is safe.
 */
class ReactiveScope : Disposable {
	private val disposables = ArrayList<Disposable>()
	private var disposed = false

	/** True once [dispose] has run; a disposed scope immediately disposes anything newly [register]ed. */
	val isDisposed: Boolean get() = disposed

	/** Registers [disposable] for later teardown and returns it. */
	fun <D : Disposable> register(disposable: D): D {
		if (disposed) disposable.dispose() else disposables.add(disposable)
		return disposable
	}

	/** Creates an [effect] owned by this scope. */
	fun effect(name: String? = null, run: () -> Unit): Disposable = register(de.fatox.meta.reactive.effect(name, run))

	/** [subscribe]s to [value] within this scope. */
	fun subscribe(value: ReactiveValue<*>, block: () -> Unit): Disposable = register(value.subscribe(block))

	fun subscribe(value: BooleanSignal, block: () -> Unit): Disposable = register(value.subscribe(block))
	fun subscribe(value: IntSignal, block: () -> Unit): Disposable = register(value.subscribe(block))
	fun subscribe(value: LongSignal, block: () -> Unit): Disposable = register(value.subscribe(block))
	/** Primitive [FloatSignal] subscription owned by this scope. */
	fun subscribe(value: FloatSignal, block: () -> Unit): Disposable = register(value.subscribe(block))
	fun subscribe(value: DoubleSignal, block: () -> Unit): Disposable = register(value.subscribe(block))

	override fun dispose() {
		if (disposed) return
		disposed = true
		// Dispose in reverse so dependents tear down before the things they depend on.
		var failure: Throwable? = null
		for (i in disposables.indices.reversed()) {
			try {
				disposables[i].dispose()
			} catch (error: Throwable) {
				failure = collectFailure(failure, error)
			}
		}
		disposables.clear()
		failure?.let { throw it }
	}
}

// ---------------------------------------------------------------------------------------------------------------
// Internals
// ---------------------------------------------------------------------------------------------------------------

private enum class NodeState { CLEAN, CHECK, DIRTY }

private var currentObserver: ReactiveObserver? = null
private var batchDepth = 0
private val pendingEffects = ArrayDeque<EffectNode>()
private var flushing = false

/** Monotonic id of the current flush; effects use it to reset their per-flush run counter (see cycle detection). */
private var flushId = 0
// Dormant computeds have no upstream subscriptions. A write makes their next read check source versions.
private var writeRevision = 0L

private fun collectFailure(first: Throwable?, next: Throwable): Throwable {
	if (first == null) return next
	if (first !== next) first.addSuppressed(next)
	return first
}

/** A plain signal needs a version and its readers, but no dependency lists of its own. */
private abstract class ReactiveNode {
	@JvmField val observers = ArrayList<ReactiveObserver>()
	@JvmField var version = 0

	/** Subscribe the running observer (if any) to this source. */
	fun trackRead() {
		val obs = currentObserver ?: return
		if (obs === this || obs.disposed) return
		// During a run the recorded versions count the inputs read so far. Reuse an
		// unchanged prefix instead of detaching and reattaching a whole computed chain.
		val index = obs.sourceVersions.size
		if (index < obs.sources.size && obs.sources[index] === this) {
			// A shared source notifies its most recently subscribed reader first.
			// Preserve that order without disturbing the rest of the dependency chain.
			if (observers.size > 1 && obs.isLive) {
				observers.remove(obs)
				observers.add(obs)
			}
			obs.sourceVersions.add(version)
			return
		}
		for (i in 0 until index) if (obs.sources[i] === this) return
		obs.discardUnusedSources()
		obs.sources.add(this)
		obs.sourceVersions.add(version)
		if (obs.isLive) addObserver(obs)
	}

	private fun addObserver(observer: ReactiveObserver) {
		observers.add(observer)
		if (this is ComputedNode<*> && observers.size == 1) {
			for (i in sources.indices) sources[i].addObserver(this)
		}
	}

	fun removeObserver(observer: ReactiveObserver) {
		if (observers.remove(observer) && this is ComputedNode<*> && observers.isEmpty()) {
			for (i in sources.indices) sources[i].removeObserver(this)
		}
	}

	/** Tell observers this source changed ([NodeState.DIRTY]) or might have ([NodeState.CHECK]). */
	fun notifyObservers(newState: NodeState) {
		// Invalidation only sets flags and queues work. No user code or subscription changes until the flush.
		for (i in observers.size - 1 downTo 0) observers[i].markStale(newState)
	}

	protected fun publishChange() {
		writeRevision++
		version++
		notifyObservers(NodeState.DIRTY)
		if (batchDepth == 0) flushEffects()
	}

	/** Plain signals are always current. */
	open fun updateIfNecessary() {}
}

/** Only effects and computeds can track dependencies and receive invalidations. */
private abstract class ReactiveObserver : ReactiveNode() {
	@JvmField val sources = ArrayList<ReactiveNode>()
	@JvmField val sourceVersions = com.badlogic.gdx.utils.IntArray(4)
	@JvmField var state = NodeState.CLEAN
	@JvmField var disposed = false

	// Only effects keep a graph live. Dormant computeds retain inputs for memoization without
	// letting long-lived signals keep every transient computed that ever read them.
	val isLive: Boolean get() = this is EffectNode || observers.isNotEmpty()

	fun discardUnusedSources() {
		// A branch change or a throw can end a run before it visits the old suffix.
		while (sources.size > sourceVersions.size) {
			val source = sources.removeAt(sources.lastIndex)
			if (isLive) source.removeObserver(this)
		}
	}

	fun markStale(newState: NodeState) {
		if (state.ordinal < newState.ordinal) state = newState
		// onStale runs even when the state did not upgrade: an effect can be stale-but-unqueued (e.g. after its
		// body threw during a flush) and must be able to re-enqueue itself on the next source change.
		onStale()
	}

	/** ComputedNode propagates CHECK downstream once per write. EffectNode queues itself once per run. */
	protected abstract fun onStale()

	/** Pull each source up to date, then report whether any actually changed since we last read it. */
	protected fun anySourceChanged(): Boolean {
		for (i in sources.indices) {
			val source = sources[i]
			// A conditional dependency may have changed direction. Only a read from the new
			// computation can establish a cycle. Never follow an old edge back into this check.
			if (source is ComputedNode<*> && source.updating) return true
			source.updateIfNecessary()
			// A user callback during the refresh can dispose the effect and clear both lists.
			if (disposed) return false
			if (source.version != sourceVersions[i]) return true
		}
		return false
	}

	protected fun <T> runTracked(body: () -> T): T {
		sourceVersions.clear()
		val prev = currentObserver
		currentObserver = this
		try {
			return body()
		} finally {
			currentObserver = prev
			discardUnusedSources()
		}
	}
}

private class SignalNode<T>(initial: T, private val equals: (T, T) -> Boolean) : ReactiveNode(), Signal<T> {
	private var current: T = initial

	override var value: T
		get() {
			trackRead()
			return current
		}
		set(newValue) {
			// Before the equality check, not inside it: reading `current` to compare is itself the race, and a
			// write that happens to match must still be reported rather than passing silently.
			MetaThreads.assertMain("write a signal")
			if (equals(current, newValue)) return
			current = newValue
			publishChange()
		}

	override fun peek(): T = current
}

private val EXACT_BOOLEAN_EQUALITY = BooleanEquality { current, next -> current == next }

private class BooleanSignalNode(initial: Boolean, private val equals: BooleanEquality) : ReactiveNode(), BooleanSignal {
	private var current = initial
	override var booleanValue: Boolean
		get() {
			trackRead()
			return current
		}
		set(newValue) {
			MetaThreads.assertMain("write a signal")
			if (equals.areEqual(current, newValue)) return
			current = newValue
			publishChange()
		}
	override fun peekBoolean(): Boolean = current
}

private val EXACT_INT_EQUALITY = IntEquality { current, next -> current == next }

private class IntSignalNode(initial: Int, private val equals: IntEquality) : ReactiveNode(), IntSignal {
	private var current = initial
	override var intValue: Int
		get() {
			trackRead()
			return current
		}
		set(newValue) {
			MetaThreads.assertMain("write a signal")
			if (equals.areEqual(current, newValue)) return
			current = newValue
			publishChange()
		}
	override fun peekInt(): Int = current
}

private val EXACT_LONG_EQUALITY = LongEquality { current, next -> current == next }

private class LongSignalNode(initial: Long, private val equals: LongEquality) : ReactiveNode(), LongSignal {
	private var current = initial
	override var longValue: Long
		get() {
			trackRead()
			return current
		}
		set(newValue) {
			MetaThreads.assertMain("write a signal")
			if (equals.areEqual(current, newValue)) return
			current = newValue
			publishChange()
		}
	override fun peekLong(): Long = current
}

private val EXACT_FLOAT_EQUALITY = FloatEquality { current, next -> current.toBits() == next.toBits() }

private class FloatSignalNode(initial: Float, private val equals: FloatEquality) : ReactiveNode(), FloatSignal {
	private var current = initial

	override var floatValue: Float
		get() {
			trackRead()
			return current
		}
		set(newValue) {
			MetaThreads.assertMain("write a signal")
			if (equals.areEqual(current, newValue)) return
			current = newValue
			publishChange()
		}

	override fun peekFloat(): Float = current
}

private val EXACT_DOUBLE_EQUALITY = DoubleEquality { current, next -> current.toBits() == next.toBits() }

private class DoubleSignalNode(initial: Double, private val equals: DoubleEquality) : ReactiveNode(), DoubleSignal {
	private var current = initial
	override var doubleValue: Double
		get() {
			trackRead()
			return current
		}
		set(newValue) {
			MetaThreads.assertMain("write a signal")
			if (equals.areEqual(current, newValue)) return
			current = newValue
			publishChange()
		}
	override fun peekDouble(): Double = current
}

private val UNSET = Any()
// Only the active evaluation path. The deque's storage is reused across reads.
private val evaluating = ArrayDeque<ComputedNode<*>>()

private class ComputedNode<T>(
	private val compute: () -> T,
	private val equals: (T, T) -> Boolean,
) : ReactiveObserver(), ReactiveValue<T> {
	private var frame = -1
	val updating: Boolean get() = frame >= 0
	private var notifiedRevision = -1L
	private var failure: Throwable? = null
	private var checkedRevision = -1L
	private var cached: Any? = UNSET

	init {
		state = NodeState.DIRTY // first read forces a compute
	}

	override val value: T
		get() {
			if (updating) {
				trackCycleInputs()
				throw ReactiveCycleException("Reactive cycle detected while evaluating a computed value")
			}
			updateIfNecessary()
			// Record the final version even on failure. Throw here, inside the caller's read,
			// so an effect or computed can select a fallback during an update just as on its first run.
			trackRead()
			failure?.let { throw it }
			@Suppress("UNCHECKED_CAST")
			return cached as T
		}

	// Attaching the recursive edge would make the cycle keep itself alive after disposal.
	// Instead watch the inputs that selected this path, including selectors in intermediate
	// frames. Any of them can break the cycle after the original view has gone away.
	private fun trackCycleInputs() {
		val visited = HashSet<ReactiveNode>()
		fun visit(node: ReactiveNode) {
			if (!visited.add(node)) return
			if (node is ComputedNode<*>) {
				// An active computation may still hold old sources it hasn't read this time.
				for (i in 0 until node.sourceVersions.size) visit(node.sources[i])
			} else {
				node.trackRead()
			}
		}
		for (i in frame until evaluating.size) visit(evaluating[i])
	}

	override fun onStale() {
		// Suppress duplicate paths through a diamond, but let a later write reach an effect
		// that skipped its own invalidation while it was running.
		if (notifiedRevision == writeRevision) return
		notifiedRevision = writeRevision
		notifyObservers(NodeState.CHECK)
	}

	override fun updateIfNecessary() {
		if (state == NodeState.CLEAN && (observers.isNotEmpty() || checkedRevision == writeRevision)) return
		// Share a failed evaluation across all dependents of this write. A subsequent change
		// retries it, including a change that breaks a temporary dependency cycle.
		if (failure != null && checkedRevision == writeRevision) return
		frame = evaluating.size
		evaluating.addLast(this)
		try {
			// A source's equality callback can change an earlier input during validation.
			// Recompute from the committed inputs instead of caching a now-stale check.
			val revision = writeRevision
			if (state == NodeState.DIRTY || anySourceChanged() || revision != writeRevision) recompute()
			else state = NodeState.CLEAN
			failure = null
		} catch (error: Throwable) {
			state = NodeState.DIRTY
			failure = error
			cached = UNSET
			version++
		} finally {
			checkedRevision = writeRevision
			evaluating.removeLast()
			frame = -1
		}
	}

	private fun recompute() {
		val next = runTracked(compute)
		@Suppress("UNCHECKED_CAST")
		if (cached === UNSET || !equals(cached as T, next)) {
			cached = next
			version++ // observers compare against this to know we really changed
		}
		state = NodeState.CLEAN
	}
}

private class EffectNode(private val run: () -> Unit, private val name: String?) : ReactiveObserver(), Disposable {
	private val cleanups = ArrayDeque<() -> Unit>()

	/** True while this effect sits in [pendingEffects] - tracked explicitly so it is never enqueued twice. */
	@JvmField var queued = false

	/** True while [execute] runs the body; a mid-run self-write must not reschedule the running effect. */
	private var running = false

	// Cycle detection: how many times this effect has executed within the current flush ([flushId]).
	private var lastFlushId = -1
	private var runsThisFlush = 0

	fun runInitial() {
		state = NodeState.DIRTY
		execute()
	}

	fun addCleanup(block: () -> Unit) {
		if (disposed) untracked(block) else cleanups.add(block)
	}

	override fun onStale() {
		if (!queued && !running && !disposed) {
			queued = true
			pendingEffects.addLast(this)
		}
	}

	override fun updateIfNecessary() {
		if (disposed || state == NodeState.CLEAN) return
		if (state == NodeState.DIRTY || anySourceChanged()) {
			execute()
		} else if (!queued) {
			// A comparison can invalidate an input we already checked. Leave that new
			// invalidation for its queued pass even when this projection stayed equal.
			state = NodeState.CLEAN
		}
	}

	private fun execute() {
		guardAgainstCycle()
		running = true
		try {
			runCleanups()
			if (!disposed) runTracked(run)
		} finally {
			running = false
			// Reset even when the body threw, so the effect stays runnable: the next change to a source it did
			// read re-marks it stale and onStale re-enqueues it, instead of wedging it DIRTY-but-unqueued forever.
			state = NodeState.CLEAN
		}
	}

	/** Trips when this effect keeps re-executing within one flush - i.e. it is part of a feedback loop. */
	private fun guardAgainstCycle() {
		if (lastFlushId != flushId) {
			lastFlushId = flushId
			runsThisFlush = 0
		}
		if (++runsThisFlush > maxEffectRunsPerFlush) {
			throw ReactiveCycleException(
				"Reactive cycle detected: effect '${name ?: "<anonymous>"}' ran $runsThisFlush times in a single " +
					"flush (limit maxEffectRunsPerFlush=$maxEffectRunsPerFlush). Two or more effects are likely " +
					"writing signals that re-trigger one another. Name your effects to identify the culprit.",
			)
		}
	}

	private fun runCleanups() {
		var failure: Throwable? = null
		while (cleanups.isNotEmpty()) {
			try {
				untracked(cleanups.removeFirst())
			} catch (error: Throwable) {
				failure = collectFailure(failure, error)
			}
		}
		failure?.let { throw it }
	}

	override fun dispose() {
		if (disposed) return
		disposed = true
		try {
			runCleanups()
		} finally {
			sourceVersions.clear()
			discardUnusedSources()
			if (queued) {
				queued = false
				pendingEffects.remove(this)
			}
		}
	}
}

private fun flushEffects() {
	if (flushing) return // a write inside an effect just queues more work; the loop below drains it
	flushing = true
	flushId++ // new flush: effects reset their per-flush run counters on first execution
	var thrown: Throwable? = null
	try {
		while (pendingEffects.isNotEmpty()) {
			val next = pendingEffects.removeFirst()
			next.queued = false
			try {
				next.updateIfNecessary()
			} catch (t: Throwable) {
				// One bad effect must not wedge the innocent ones queued behind it: keep draining, remember the
				// first failure and rethrow it afterwards (later ones ride along as suppressed). A tripped cycle
				// cannot spin here - its guard rethrows without running the body, and its peers are capped too.
				thrown = collectFailure(thrown, t)
			}
		}
	} finally {
		flushing = false
	}
	thrown?.let { throw it }
}
