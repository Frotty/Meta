package de.fatox.meta

/** Run every teardown step, preserving the original failure and the order of later failures. */
internal class Cleanup(private var failure: Throwable? = null) {
	inline operator fun invoke(action: () -> Unit) {
		try {
			action()
		} catch (error: Throwable) {
			val first = failure
			if (first == null) failure = error
			else if (error !== first) first.addSuppressed(error)
		}
	}

	fun rethrow() {
		failure?.let { throw it }
	}
}
