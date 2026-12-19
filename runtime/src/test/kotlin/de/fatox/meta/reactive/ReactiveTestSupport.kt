package de.fatox.meta.reactive

/** Reuse the same seed range for every suite so a failure can be replayed independently. */
internal fun forEachReactiveSeed(exercise: (Int) -> Unit) {
	val start = System.getProperty("reactive.fuzz.start", "0").toInt()
	val count = System.getProperty("reactive.fuzz.seeds", "256").toInt()
	require(count > 0) { "A reactive fuzz run needs at least one seed" }
	repeat(count) { offset ->
		val seed = start + offset
		try {
			exercise(seed)
		} catch (failure: Throwable) {
			throw AssertionError("seed=$seed (-PreactiveFuzzStart=$seed -PreactiveFuzzSeeds=1)", failure)
		}
	}
}

// Inspect the retaining edge directly. Waiting for the GC would make lifetime tests nondeterministic.
internal fun ReactiveValue<*>.observerList(): List<*> =
	javaClass.getField("observers").apply { isAccessible = true }.get(this) as List<*>
