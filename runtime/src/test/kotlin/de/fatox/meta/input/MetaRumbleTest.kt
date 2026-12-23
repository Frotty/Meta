package de.fatox.meta.input

import com.badlogic.gdx.controllers.Controller
import de.fatox.meta.ui.components.MetaPadFamily
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import kotlin.test.assertEquals

class MetaRumbleTest {
	private val calls = mutableListOf<String>()

	@AfterEach
	fun restoreStrength() {
		MetaRumble.strength = 1f
		calls.clear()
	}

	@Test
	fun `an equally strong pulse on the other motor is not a duplicate`() {
		val pad = pad()
		MetaRumble.pulse(pad, 0.8f, 0f, 500, 0L)
		MetaRumble.pulse(pad, 0f, 0.8f, 100, ms(50))
		assertEquals(listOf("rumble 0.8 0.0 500", "rumble 0.0 0.8 100"), calls)
	}

	@Test
	fun `equal pulses at the same moment reach the controller once`() {
		val pad = pad()
		repeat(9) { MetaRumble.pulse(pad, 0.5f, 0.2f, 150, 0L) }
		MetaRumble.pulse(pad, 0.5f, 0.2f, 150, ms(50))
		assertEquals(listOf("rumble 0.5 0.2 150", "rumble 0.5 0.2 150"), calls)
	}

	@Test
	fun `both motors follow the player's strength`() {
		MetaRumble.strength = 0.5f
		MetaRumble.pulse(pad(), 0.8f, 0.4f, 200, 0L)
		assertEquals(listOf("rumble 0.4 0.2 200"), calls)
	}

	@Test
	fun `strength zero, silent pulses and controllers without rumble stay still`() {
		MetaRumble.pulse(null, 1f, 1f, 200, 0L)
		MetaRumble.pulse(pad(), 0f, 0f, 200, 0L)
		MetaRumble.pulse(pad(), 1f, 1f, 0, 0L)
		MetaRumble.pulse(pad(vibrates = false), 1f, 1f, 200, 0L)
		MetaRumble.strength = 0f
		MetaRumble.pulse(pad(), 1f, 1f, 200, 0L)
		assertEquals(emptyList(), calls)
	}

	@Test
	fun `a weaker pulse waits for a stronger one but not for another controller`() {
		val pad = pad()
		MetaRumble.pulse(pad, 0.8f, 0f, 200, 0L)
		MetaRumble.pulse(pad, 0.2f, 0f, 50, ms(100))
		MetaRumble.pulse(pad(), 0.2f, 0f, 50, ms(100))
		MetaRumble.pulse(pad, 0.9f, 0f, 50, ms(150))
		MetaRumble.pulse(pad, 0.2f, 0f, 50, ms(200))
		assertEquals(listOf("rumble 0.8 0.0 200", "rumble 0.2 0.0 50", "rumble 0.9 0.0 50", "rumble 0.2 0.0 50"), calls)
	}

	@Test
	fun `a plain libGDX controller gets the stronger motor`() {
		MetaRumble.pulse(pad(Controller::class.java), 0.3f, 0.6f, 80, 0L)
		assertEquals(listOf("startVibration 80 0.6"), calls)
	}

	@Test
	fun `the hardware family beats the name except on a Steam Deck`() {
		val devices = MetaInputDevices()
		devices.controllerUsed(pad(name = "Wireless Controller"))
		assertEquals(MetaPadFamily.PLAYSTATION, (devices.activeDevice.value as MetaInputDevice.Gamepad).family)
		devices.controllerUsed(pad(name = "Steam Deck"))
		assertEquals(MetaPadFamily.STEAM, (devices.activeDevice.value as MetaInputDevice.Gamepad).family)
	}

	private fun ms(value: Long) = value * 1_000_000L

	private interface FullPad : Controller, MetaGamepad

	private fun pad(
		type: Class<out Controller> = FullPad::class.java, vibrates: Boolean = true, name: String = "pad",
	): Controller {
		val identity = Any()
		return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(type)) { self, method, args ->
			when (method.name) {
				"canVibrate" -> vibrates
				"getName" -> name
				"getPadFamily" -> MetaPadFamily.PLAYSTATION
				"equals" -> self === args[0]
				"hashCode" -> identity.hashCode()
				"rumble", "startVibration" -> {
					calls += method.name + args.joinToString("") { " $it" }
					null
				}
				else -> error("unused ${method.name}")
			}
		} as Controller
	}
}
