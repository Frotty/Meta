package de.fatox.meta.desktop

import de.fatox.meta.ui.components.MetaPadFamily
import org.junit.jupiter.api.Test
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_GAMECUBE
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_JOYCON_PAIR
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_PS5
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_UNKNOWN
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_XBOXONE
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SdlControllerManagerTest {
	@Test
	fun `SDL loads`() {
		assertTrue(MetaDesktopControllers.version.startsWith("SDL 3."), MetaDesktopControllers.version)
	}

	@Test
	fun `known controllers report their family without a name`() {
		assertEquals(MetaPadFamily.PLAYSTATION, sdlPadFamily(SDL_GAMEPAD_TYPE_PS5))
		assertEquals(MetaPadFamily.NINTENDO, sdlPadFamily(SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_JOYCON_PAIR))
		assertEquals(MetaPadFamily.XBOX, sdlPadFamily(SDL_GAMEPAD_TYPE_XBOXONE))
		assertEquals(MetaPadFamily.GENERIC, sdlPadFamily(SDL_GAMEPAD_TYPE_GAMECUBE))
		assertNull(sdlPadFamily(SDL_GAMEPAD_TYPE_UNKNOWN))
	}

	@Test
	fun `axis endpoints stay in the libGDX range`() {
		assertEquals(-1f, normalizedAxis(Short.MIN_VALUE))
		assertEquals(0f, normalizedAxis(0))
		assertEquals(1f, normalizedAxis(Short.MAX_VALUE))
	}

	@Test
	fun `motor levels cover SDL's unsigned range`() {
		assertEquals(0, motorLevel(-1f).toInt() and 0xffff)
		assertEquals(0x8000, motorLevel(0.5f).toInt() and 0xffff)
		assertEquals(0xffff, motorLevel(2f).toInt() and 0xffff)
	}
}
