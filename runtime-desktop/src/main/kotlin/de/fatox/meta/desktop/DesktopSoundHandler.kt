package de.fatox.meta.desktop

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALLwjgl3Audio
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALSound
import de.fatox.meta.api.SoundHandler
import org.lwjgl.openal.ALC10.alcGetCurrentContext

class DesktopSoundHandler : SoundHandler {
	private var audio: OpenALLwjgl3Audio? = null
	private var context = 0L
	private var muffler: OpenALMuffler? = null

	// LWJGL3 can supply a silent Sound when audio is unavailable or disabled.
	override fun duration(sound: Sound): Float = (sound as? OpenALSound)?.duration() ?: 0f

	override fun muffle(sound: Sound, soundId: Long, amount: Float) {
		if (sound !is OpenALSound) return
		val currentAudio = Gdx.audio as? OpenALLwjgl3Audio ?: return
		// A silent backend returns id zero (also a valid first playback) without initializing its
		// source map. An accepted backend can also lose its context before the next callback.
		val currentContext = alcGetCurrentContext()
		if (currentContext == 0L) return
		if (currentAudio !== audio) {
			audio = currentAudio
			context = currentContext
			muffler = null
		} else if (currentContext != context) return
		val source = currentAudio.getSourceId(soundId)
		if (source < 0) return
		val active = muffler ?: OpenALMuffler(currentAudio::getSoundId).also { muffler = it }
		active.muffle(source, amount)
	}

	override fun update() {
		val active = muffler ?: return
		if (Gdx.audio === audio && active.hasSources && alcGetCurrentContext() == context) active.releaseFinished()
	}
}
