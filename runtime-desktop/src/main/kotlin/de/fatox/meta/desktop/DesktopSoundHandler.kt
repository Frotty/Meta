package de.fatox.meta.desktop

import com.badlogic.gdx.audio.Sound
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALSound
import de.fatox.meta.api.SoundHandler

class DesktopSoundHandler : SoundHandler {
	// LWJGL3 can supply a silent Sound when audio is unavailable or disabled.
	override fun duration(sound: Sound): Float = (sound as? OpenALSound)?.duration() ?: 0f
}
