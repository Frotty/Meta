package de.fatox.meta.desktop

import com.badlogic.gdx.Application
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.controllers.Controller
import com.badlogic.gdx.controllers.ControllerAdapter
import org.junit.jupiter.api.Test
import org.lwjgl.sdl.SDLError.SDL_GetError
import org.lwjgl.sdl.SDLJoystick.*
import org.lwjgl.sdl.SDL_VirtualJoystickDesc
import org.lwjgl.system.MemoryStack
import java.lang.reflect.Proxy
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class SdlDisconnectTest {
	@Test
	fun `a removed virtual gamepad releases its native handle and disappears from polling`() {
		val previous = Gdx.app
		// Pump the real manager synchronously, without a window or a physical controller.
		Gdx.app = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Application::class.java)) { _, method, _ ->
			check(method.name in setOf("log", "postRunnable", "addLifecycleListener")) { method.name }
			null
		} as Application
		try {
			val manager = SdlControllerManager()
			try {
				val disconnected = mutableListOf<Controller>()
				manager.addListener(object : ControllerAdapter() {
					override fun disconnected(controller: Controller) {
						disconnected += controller
					}
				})
				MemoryStack.stackPush().use { stack ->
					val desc = SDL_VirtualJoystickDesc.calloc(stack).version(SDL_VirtualJoystickDesc.SIZEOF)
						.type(SDL_JOYSTICK_TYPE_GAMEPAD.toShort()).naxes(6).nbuttons(16).name(stack.UTF8("Meta virtual pad"))
					val id = SDL_AttachVirtualJoystick(desc)
					check(id != 0) { SDL_GetError().orEmpty() }
					try {
						manager.run()
						val pads = manager.controllers
						val pad = (0 until pads.size).map { pads[it] }.single { it.uniqueId == "SDL3:$id" }
						assertTrue(pad.isConnected)
						assertTrue(SDL_DetachVirtualJoystick(id))
						manager.run()
						assertFalse(pad.isConnected)
						assertFalse(pads.contains(pad, true))
						assertEquals(1, disconnected.count { it === pad })
						pad.startVibration(50, 1f)
						assertFalse(pad.isVibrating)
					} finally {
						if (SDL_IsJoystickVirtual(id)) SDL_DetachVirtualJoystick(id)
					}
				}
			} finally {
				manager.dispose()
				manager.run()
			}
		} finally {
			Gdx.app = previous
		}
	}
}
