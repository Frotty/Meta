package de.fatox.meta.desktop

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALLwjgl3Audio
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALSound
import de.fatox.meta.api.SoundHandler
import org.lwjgl.openal.ALC10.alcGetCurrentContext

class DesktopSoundHandler : SoundHandler {
	private var audio: OpenALLwjgl3Audio? = null
	private var muffler: OpenALMuffler? = null

	// LWJGL3 can supply a silent Sound when audio is unavailable or disabled.
	override fun duration(sound: Sound): Float = (sound as? OpenALSound)?.duration() ?: 0f

	override fun muffle(sound: Sound, soundId: Long, amount: Float) {
		if (sound !is OpenALSound) return
		val currentAudio = Gdx.audio as? OpenALLwjgl3Audio ?: return
		if (currentAudio !== audio) {
			// Without a device, libGDX returns sound id 0 but never initializes its source map.
			// Zero is also the first valid playback id, so check the context before accepting this backend.
			if (alcGetCurrentContext() == 0L) return
			// Effects belong to the context that created them, and it is gone together with its audio.
			audio = currentAudio
			muffler = null
		}
		val source = currentAudio.getSourceId(soundId)
		if (source < 0) return
		val active = muffler ?: OpenALMuffler(currentAudio::getSoundId).also { muffler = it }
		active.muffle(source, amount)
	}

	override fun update() {
		if (Gdx.audio === audio) muffler?.releaseFinished()
	}
}
