package de.fatox.meta.desktop

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALLwjgl3Audio
import com.badlogic.gdx.backends.lwjgl3.audio.OpenALSound
import org.junit.jupiter.api.Test
import org.lwjgl.openal.ALC10.alcGetCurrentContext
import kotlin.test.assertEquals

internal class DesktopSoundHandlerTest {
	@Test
	fun `muffling silent playback without an output device skips source lookup`() {
		val previous = Gdx.audio
		val audio = OpenALLwjgl3Audio()
		try {
			Gdx.audio = audio
			assertEquals(0L, alcGetCurrentContext())
			val handler = DesktopSoundHandler()
			val sound = OpenALSound(audio)
			val id = sound.play(1f, 1f, 0f)
			assertEquals(0L, id)
			handler.muffle(sound, id, 0f)
			handler.muffle(sound, sound.loop(), 1f)
			handler.update()
		} finally {
			Gdx.audio = previous
			audio.dispose()
		}
	}
}
