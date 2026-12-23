package de.fatox.meta.api

import com.badlogic.gdx.audio.Sound

interface SoundHandler {
	fun duration(sound: Sound): Float

	/** Takes the treble off a playing instance. [amount] runs from 0 (natural) to 1 (far away). */
	fun muffle(sound: Sound, soundId: Long, amount: Float) = Unit

	/** Called once per rendered frame, so a backend can clean up after sounds that ended on their own. */
	fun update() = Unit
}

object NoSoundHandler : SoundHandler {
	override fun duration(sound: Sound): Float = 0f
}