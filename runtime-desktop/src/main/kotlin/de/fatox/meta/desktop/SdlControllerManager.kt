package de.fatox.meta.desktop

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.LifecycleListener
import com.badlogic.gdx.controllers.Controller
import com.badlogic.gdx.controllers.ControllerListener
import com.badlogic.gdx.controllers.ControllerManager
import com.badlogic.gdx.controllers.ControllerMapping
import com.badlogic.gdx.controllers.ControllerMapping.UNDEFINED
import com.badlogic.gdx.controllers.ControllerPowerLevel
import com.badlogic.gdx.utils.Array
import com.badlogic.gdx.utils.IntMap
import com.badlogic.gdx.utils.SnapshotArray
import de.fatox.meta.input.MetaGamepad
import de.fatox.meta.ui.components.MetaPadFamily
import org.lwjgl.sdl.SDLError.SDL_GetError
import org.lwjgl.sdl.SDLEvents.SDL_EVENT_GAMEPAD_ADDED
import org.lwjgl.sdl.SDLEvents.SDL_EVENT_GAMEPAD_AXIS_MOTION
import org.lwjgl.sdl.SDLEvents.SDL_EVENT_GAMEPAD_BUTTON_DOWN
import org.lwjgl.sdl.SDLEvents.SDL_EVENT_GAMEPAD_BUTTON_UP
import org.lwjgl.sdl.SDLEvents.SDL_EVENT_GAMEPAD_REMAPPED
import org.lwjgl.sdl.SDLEvents.SDL_EVENT_GAMEPAD_REMOVED
import org.lwjgl.sdl.SDLEvents.SDL_EVENT_GAMEPAD_STEAM_HANDLE_UPDATED
import org.lwjgl.sdl.SDLEvents.SDL_PollEvent
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_AXIS_COUNT
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_AXIS_LEFTX
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_AXIS_LEFTY
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_AXIS_RIGHTX
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_AXIS_RIGHTY
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_BACK
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_COUNT
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_DPAD_DOWN
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_DPAD_LEFT
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_DPAD_RIGHT
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_DPAD_UP
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_EAST
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_LEFT_SHOULDER
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_LEFT_STICK
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_NORTH
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_RIGHT_STICK
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_SOUTH
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_START
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_BUTTON_WEST
import org.lwjgl.sdl.SDLGamepad.SDL_CloseGamepad
import org.lwjgl.sdl.SDLGamepad.SDL_GamepadConnected
import org.lwjgl.sdl.SDLGamepad.SDL_GetGamepadAxis
import org.lwjgl.sdl.SDLGamepad.SDL_GetGamepadButton
import org.lwjgl.sdl.SDLGamepad.SDL_GetGamepadName
import org.lwjgl.sdl.SDLGamepad.SDL_GetGamepadPlayerIndex
import org.lwjgl.sdl.SDLGamepad.SDL_GetGamepadPowerInfo
import org.lwjgl.sdl.SDLGamepad.SDL_GetGamepadProperties
import org.lwjgl.sdl.SDLGamepad.SDL_GetGamepadType
import org.lwjgl.sdl.SDLGamepad.SDL_GetGamepads
import org.lwjgl.sdl.SDLGamepad.SDL_OpenGamepad
import org.lwjgl.sdl.SDLGamepad.SDL_PROP_GAMEPAD_CAP_RUMBLE_BOOLEAN
import org.lwjgl.sdl.SDLGamepad.SDL_RumbleGamepad
import org.lwjgl.sdl.SDLGamepad.SDL_SetGamepadPlayerIndex
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_GAMECUBE
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_JOYCON_LEFT
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_JOYCON_PAIR
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_JOYCON_RIGHT
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_PRO
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_PS3
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_PS4
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_PS5
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_XBOX360
import org.lwjgl.sdl.SDLGamepad.SDL_GAMEPAD_TYPE_XBOXONE
import org.lwjgl.sdl.SDLInit.SDL_INIT_GAMEPAD
import org.lwjgl.sdl.SDLInit.SDL_InitSubSystem
import org.lwjgl.sdl.SDLInit.SDL_QuitSubSystem
import org.lwjgl.sdl.SDLPower.SDL_POWERSTATE_CHARGED
import org.lwjgl.sdl.SDLPower.SDL_POWERSTATE_CHARGING
import org.lwjgl.sdl.SDLPower.SDL_POWERSTATE_NO_BATTERY
import org.lwjgl.sdl.SDLPower.SDL_POWERSTATE_ON_BATTERY
import org.lwjgl.sdl.SDLProperties.SDL_GetBooleanProperty
import org.lwjgl.sdl.SDLStdinc.SDL_free
import org.lwjgl.sdl.SDLVersion.SDL_GetVersion
import org.lwjgl.sdl.SDL_Event
import org.lwjgl.system.MemoryStack
import kotlin.math.roundToInt

/**
 * Gamepads through SDL3, with its current controller database, hot plugging and rumble.
 *
 * Button and axis codes are SDL's own, the same on every platform. Loaded by name through [MetaDesktopControllers]
 * on the application thread.
 */
class SdlControllerManager : ControllerManager, LifecycleListener, Runnable {
	private val app = Gdx.app
	private val gamepads = Array<Controller>()
	private val devicesById = IntMap<SdlGamepad>()
	private val globalListeners = SnapshotArray<ControllerListener> { arrayOfNulls<ControllerListener>(it) }
	private var current: Controller? = null
	private val event = initialize()
	// All these views point into the same reusable SDL event union.
	private val deviceEvent = event?.gdevice()
	private val buttonEvent = event?.gbutton()
	private val axisEvent = event?.gaxis()
	private var disposed = false

	init {
		if (event != null) {
			val ids = sdlOr(null) { SDL_GetGamepads() }
			if (ids != null) {
				try {
					for (index in 0 until ids.remaining()) connect(ids[index])
				} finally {
					sdlOr(Unit) { SDL_free(ids) }
				}
			}
			app.addLifecycleListener(this)
			app.postRunnable(this)
		}
	}

	private fun initialize(): SDL_Event? = sdlOr(null) {
		if (SDL_InitSubSystem(SDL_INIT_GAMEPAD)) {
			app.log("Controllers", "$version gamepad backend")
			SDL_Event.malloc()
		} else {
			app.error("Controllers", "Could not initialize SDL3: ${SDL_GetError()}")
			null
		}
	}

	override fun getControllers(): Array<Controller> = gamepads
	override fun getCurrentController(): Controller? = current
	override fun getListeners(): Array<ControllerListener> = globalListeners
	override fun addListener(listener: ControllerListener) = globalListeners.add(listener)
	override fun removeListener(listener: ControllerListener) { globalListeners.removeValue(listener, true) }
	override fun clearListeners() = globalListeners.clear()

	override fun run() {
		val events = event ?: return
		if (disposed) return
		while (pollEvent(events)) {
			when (events.type()) {
				SDL_EVENT_GAMEPAD_ADDED -> connect(checkNotNull(deviceEvent).which())
				SDL_EVENT_GAMEPAD_REMOVED -> disconnect(checkNotNull(deviceEvent).which())
				SDL_EVENT_GAMEPAD_REMAPPED, SDL_EVENT_GAMEPAD_STEAM_HANDLE_UPDATED ->
					devicesById.get(checkNotNull(deviceEvent).which())?.refresh()
				SDL_EVENT_GAMEPAD_BUTTON_DOWN, SDL_EVENT_GAMEPAD_BUTTON_UP -> {
					val button = checkNotNull(buttonEvent)
					val pad = devicesById.get(button.which()) ?: continue
					val code = button.button().toInt()
					if (code !in pad.buttons.indices) continue
					val down = button.down()
					pad.buttons[code] = down
					if (down) current = pad
					if (!pad.listeners.dispatch { if (down) it.buttonDown(pad, code) else it.buttonUp(pad, code) }) {
						globalListeners.dispatch { if (down) it.buttonDown(pad, code) else it.buttonUp(pad, code) }
					}
				}
				SDL_EVENT_GAMEPAD_AXIS_MOTION -> {
					val axis = checkNotNull(axisEvent)
					val pad = devicesById.get(axis.which()) ?: continue
					val code = axis.axis().toInt()
					if (code !in pad.axes.indices) continue
					val value = normalizedAxis(axis.value())
					pad.axes[code] = value
					if (kotlin.math.abs(value) > 0.5f) current = pad
					if (!pad.listeners.dispatch { it.axisMoved(pad, code, value) }) {
						globalListeners.dispatch { it.axisMoved(pad, code, value) }
					}
				}
			}
		}
		if (!disposed) app.postRunnable(this)
	}

	private fun pollEvent(events: SDL_Event): Boolean {
		val polled = sdlOr(null) { SDL_PollEvent(events) }
		if (polled != null) return polled
		while (gamepads.size > 0) disconnect((gamepads.peek() as SdlGamepad).instanceId)
		dispose()
		return false
	}

	private fun connect(id: Int) {
		if (devicesById.containsKey(id)) return
		val handle = sdlOr(0L) { SDL_OpenGamepad(id) }
		if (handle == 0L) {
			app.error("Controllers", "Could not open SDL3 gamepad: ${sdlOr(null) { SDL_GetError() }.orEmpty()}")
			return
		}
		val pad = SdlGamepad(id, handle)
		devicesById.put(id, pad)
		gamepads.add(pad)
		globalListeners.dispatch { it.connected(pad); false }
	}

	private fun disconnect(id: Int) {
		val pad = devicesById.remove(id) ?: return
		gamepads.removeValue(pad, true)
		if (current === pad) current = null
		pad.close()
		pad.listeners.dispatch { it.disconnected(pad); false }
		globalListeners.dispatch { it.disconnected(pad); false }
	}

	override fun pause() = Unit
	override fun resume() = Unit

	override fun dispose() {
		if (disposed || event == null) return
		disposed = true
		for (index in 0 until gamepads.size) (gamepads[index] as SdlGamepad).close()
		gamepads.clear()
		devicesById.clear()
		globalListeners.clear()
		current = null
		event.free()
		sdlOr(Unit) { SDL_QuitSubSystem(SDL_INIT_GAMEPAD) }
	}

	companion object {
		val version: String
			get() = try {
				val version = SDL_GetVersion()
				"SDL ${version / 1_000_000}.${version / 1_000 % 1_000}.${version % 1_000}"
			} catch (_: LinkageError) {
				"SDL unavailable"
			}
	}
}

private class SdlGamepad(val instanceId: Int, private var handle: Long) : Controller, MetaGamepad {
	val listeners = SnapshotArray<ControllerListener> { arrayOfNulls<ControllerListener>(it) }
	val buttons = BooleanArray(SDL_GAMEPAD_BUTTON_COUNT)
	val axes = FloatArray(SDL_GAMEPAD_AXIS_COUNT)
	private var model = "Unknown gamepad"
	private val uniqueId = "SDL3:$instanceId"
	private var rumbleEnd = 0L
	override var padFamily: MetaPadFamily? = null
		private set

	init { refresh() }

	fun refresh() = sdlOr(Unit) {
		model = SDL_GetGamepadName(handle)?.takeIf(String::isNotBlank) ?: "Unknown gamepad"
		padFamily = sdlPadFamily(SDL_GetGamepadType(handle))
		for (code in buttons.indices) buttons[code] = SDL_GetGamepadButton(handle, code)
		for (code in axes.indices) axes[code] = normalizedAxis(SDL_GetGamepadAxis(handle, code))
	}

	override fun getName(): String = model
	override fun getUniqueId(): String = uniqueId
	override fun getMapping(): ControllerMapping = GAMEPAD_MAPPING
	override fun getMinButtonIndex(): Int = 0
	override fun getMaxButtonIndex(): Int = buttons.lastIndex
	override fun getAxisCount(): Int = axes.size
	override fun isConnected(): Boolean = handle != 0L && SDL_GamepadConnected(handle)
	override fun getButton(buttonCode: Int): Boolean = buttonCode in buttons.indices && buttons[buttonCode]
	override fun getAxis(axisCode: Int): Float = if (axisCode in axes.indices) axes[axisCode] else 0f

	override fun supportsPlayerIndex(): Boolean = handle != 0L
	override fun getPlayerIndex(): Int = if (handle == 0L) Controller.PLAYER_IDX_UNSET else SDL_GetGamepadPlayerIndex(handle)
	override fun setPlayerIndex(index: Int) { if (handle != 0L) SDL_SetGamepadPlayerIndex(handle, index) }

	override fun canVibrate(): Boolean = handle != 0L &&
		SDL_GetBooleanProperty(SDL_GetGamepadProperties(handle), SDL_PROP_GAMEPAD_CAP_RUMBLE_BOOLEAN, false)

	override fun isVibrating(): Boolean = handle != 0L && System.nanoTime() < rumbleEnd

	override fun startVibration(duration: Int, strength: Float) = rumble(strength, strength, duration)

	override fun rumble(heavy: Float, light: Float, milliseconds: Int) {
		if (handle == 0L) return
		val duration = milliseconds.coerceAtLeast(0)
		if (SDL_RumbleGamepad(handle, motorLevel(heavy), motorLevel(light), duration)) {
			rumbleEnd = System.nanoTime() + duration * 1_000_000L
		}
	}

	override fun cancelVibration() {
		if (handle != 0L) SDL_RumbleGamepad(handle, 0, 0, 0)
		rumbleEnd = 0L
	}

	override fun getPowerLevel(): ControllerPowerLevel {
		if (handle == 0L) return ControllerPowerLevel.POWER_UNKNOWN
		return MemoryStack.stackPush().use { stack ->
			val percent = stack.ints(-1)
			when (SDL_GetGamepadPowerInfo(handle, percent)) {
				SDL_POWERSTATE_NO_BATTERY -> ControllerPowerLevel.POWER_WIRED
				SDL_POWERSTATE_CHARGED -> ControllerPowerLevel.POWER_FULL
				SDL_POWERSTATE_ON_BATTERY, SDL_POWERSTATE_CHARGING -> when (percent[0]) {
					in 0..5 -> ControllerPowerLevel.POWER_EMPTY
					in 6..20 -> ControllerPowerLevel.POWER_LOW
					in 21..70 -> ControllerPowerLevel.POWER_MEDIUM
					in 71..100 -> ControllerPowerLevel.POWER_FULL
					else -> ControllerPowerLevel.POWER_UNKNOWN
				}
				else -> ControllerPowerLevel.POWER_UNKNOWN
			}
		}
	}

	override fun addListener(listener: ControllerListener) = listeners.add(listener)
	override fun removeListener(listener: ControllerListener) { listeners.removeValue(listener, true) }

	fun close() {
		sdlOr(Unit) { SDL_CloseGamepad(handle) }
		handle = 0L
		buttons.fill(false)
		axes.fill(0f)
		rumbleEnd = 0L
	}
}

private inline fun <T> sdlOr(fallback: T, action: () -> T): T = try {
	action()
} catch (error: RuntimeException) {
	Gdx.app.error("Controllers", "SDL3 call failed", error)
	fallback
} catch (error: LinkageError) {
	Gdx.app.error("Controllers", "SDL3 library call is unavailable", error)
	fallback
}

internal fun sdlPadFamily(type: Int): MetaPadFamily? = when (type) {
	SDL_GAMEPAD_TYPE_XBOX360, SDL_GAMEPAD_TYPE_XBOXONE -> MetaPadFamily.XBOX
	SDL_GAMEPAD_TYPE_PS3, SDL_GAMEPAD_TYPE_PS4, SDL_GAMEPAD_TYPE_PS5 -> MetaPadFamily.PLAYSTATION
	SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_PRO, SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_JOYCON_LEFT,
	SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_JOYCON_RIGHT, SDL_GAMEPAD_TYPE_NINTENDO_SWITCH_JOYCON_PAIR -> MetaPadFamily.NINTENDO
	SDL_GAMEPAD_TYPE_GAMECUBE -> MetaPadFamily.GENERIC
	else -> null
}

private inline fun SnapshotArray<ControllerListener>.dispatch(call: (ControllerListener) -> Boolean): Boolean {
	val snapshot = begin()
	val count = size
	try {
		for (index in 0 until count) {
			if (call(snapshot[index])) return true
		}
		return false
	} finally {
		end()
	}
}

/** SDL reads the motor levels as unsigned 16-bit values. */
internal fun motorLevel(strength: Float): Short = (strength.coerceIn(0f, 1f) * 65535f).roundToInt().toShort()

internal fun normalizedAxis(value: Short): Float = if (value < 0) value / 32768f else value / 32767f

private val GAMEPAD_MAPPING = object : ControllerMapping(
	SDL_GAMEPAD_AXIS_LEFTX, SDL_GAMEPAD_AXIS_LEFTY, SDL_GAMEPAD_AXIS_RIGHTX, SDL_GAMEPAD_AXIS_RIGHTY,
	SDL_GAMEPAD_BUTTON_SOUTH, SDL_GAMEPAD_BUTTON_EAST, SDL_GAMEPAD_BUTTON_WEST, SDL_GAMEPAD_BUTTON_NORTH,
	SDL_GAMEPAD_BUTTON_BACK, SDL_GAMEPAD_BUTTON_START,
	SDL_GAMEPAD_BUTTON_LEFT_SHOULDER, UNDEFINED, SDL_GAMEPAD_BUTTON_RIGHT_SHOULDER, UNDEFINED,
	SDL_GAMEPAD_BUTTON_DPAD_UP, SDL_GAMEPAD_BUTTON_DPAD_DOWN, SDL_GAMEPAD_BUTTON_DPAD_LEFT,
	SDL_GAMEPAD_BUTTON_DPAD_RIGHT, SDL_GAMEPAD_BUTTON_LEFT_STICK, SDL_GAMEPAD_BUTTON_RIGHT_STICK,
) {}
