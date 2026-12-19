package de.fatox.meta

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.PerspectiveCamera
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.graphics.g3d.utils.ModelBuilder
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.graphics.glutils.ShaderProgram.COLOR_ATTRIBUTE
import com.badlogic.gdx.graphics.glutils.ShaderProgram.POSITION_ATTRIBUTE
import com.badlogic.gdx.graphics.glutils.ShaderProgram.TEXCOORD_ATTRIBUTE
import com.badlogic.gdx.utils.Json
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.GraphicsHandler
import de.fatox.meta.api.MonitorHandler
import de.fatox.meta.api.NoGraphicsHandler
import de.fatox.meta.api.NoMonitorHandler
import de.fatox.meta.api.NoSoundHandler
import de.fatox.meta.api.NoWindowHandler
import de.fatox.meta.api.SoundHandler
import de.fatox.meta.api.WindowHandler
import de.fatox.meta.api.entity.EntityManager
import de.fatox.meta.api.graphics.FontProvider
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.api.ui.FocusRenderer
import de.fatox.meta.api.ui.UIRenderer
import de.fatox.meta.entity.Meta3DEntity
import de.fatox.meta.entity.MetaEntityManager
import de.fatox.meta.graphics.font.FontInfo
import de.fatox.meta.graphics.font.MetaFontProvider
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.input.MetaInput
import de.fatox.meta.input.MetaInputDevices
import de.fatox.meta.input.MetaUiInputBindings
import de.fatox.meta.input.MetaUiInputProfiles
import de.fatox.meta.sound.MetaSoundPlayer
import de.fatox.meta.task.MetaTaskManager
import de.fatox.meta.ui.DefaultFocusRenderer
import de.fatox.meta.ui.MetaUIRenderer
import de.fatox.meta.ui.MetaUiManager
import de.fatox.meta.ui.UiControlHelper
import org.intellij.lang.annotations.Language

object MetaModule {
	/** Android can recreate the application with a fresh graph in the same process. */
	internal fun initialize() {
		MetaInject.global {
			// "default" is putIfAbsent, so these stand in only when nothing supplied a real one. Meta.create()
			// registers the application's handlers before this runs, so a real game never sees these; they exist so
			// engine code can resolve a handler unconditionally instead of testing for an application that may not
			// have one yet.
			singleton<WindowHandler>("default") { NoWindowHandler }
			singleton<MonitorHandler>("default") { NoMonitorHandler }
			singleton<SoundHandler>("default") { NoSoundHandler }
			singleton<GraphicsHandler>("default") { NoGraphicsHandler }
			singleton<FontProvider>("default") { MetaFontProvider() }
			singleton("default") { MetaSoundPlayer() }
			singleton<FocusRenderer>("default") { DefaultFocusRenderer() }
			singleton<UIRenderer>("default") { MetaUIRenderer() }
			singleton<UIManager>("default") { MetaUiManager() }
			singleton("default") { ModelBuilder() }
			singleton("default") { MetaInputDevices() }
			singleton<MetaInputProcessor>("default") { MetaInput(inject()) }
			singleton("default") { MetaUiInputBindings() }
			singleton("default") { MetaUiInputProfiles() }
			singleton<EntityManager<Meta3DEntity>>("default") { MetaEntityManager() }
			singleton("default") { MetaTaskManager() }
			singleton("", "default")
			singleton(Json(), "default")
			singleton("default") { UiControlHelper() }
			singleton("default") { FontInfo() }
			singleton("default") {
				SpriteBatch(1000, inject("spritebatch-shader")).apply { enableBlending() }
			}
			singleton("default") {
				PerspectiveCamera(67f, Gdx.graphics.width.toFloat(), Gdx.graphics.height.toFloat()).apply {
					position.set(0f, 50f, 50f)
					near = 0.1f
					far = 200f
				}
			}
			singleton("spritebatch-shader") {
				@Suppress("SpellCheckingInspection")
				@Language("GLSL") val vertexShader =
					"""
attribute vec4 $POSITION_ATTRIBUTE;
attribute vec4 $COLOR_ATTRIBUTE;
attribute vec2 ${TEXCOORD_ATTRIBUTE}0;
uniform mat4 u_projTrans;
varying vec4 v_color;
varying vec2 v_texCoords;

void main()
{
   v_color = $COLOR_ATTRIBUTE;
   v_color.a = v_color.a * (255.0/254.0);
   v_texCoords = ${TEXCOORD_ATTRIBUTE}0;
   gl_Position =  u_projTrans * $POSITION_ATTRIBUTE;
}
""".trimMargin()

				@Suppress("SpellCheckingInspection")
				@Language("GLSL")
				val fragmentShader =
					"""
#ifdef GL_ES
#define LOWP lowp
precision mediump float;
#else
#define LOWP 
#endif
varying LOWP vec4 v_color;
varying vec2 v_texCoords;
uniform sampler2D u_texture;
void main()
{
	gl_FragColor = v_color * texture2D(u_texture, v_texCoords);
}
""".trimMargin()
				val shader = ShaderProgram(vertexShader, fragmentShader)
				require(shader.isCompiled) { "Error compiling shader: ${shader.log}" }
				shader
			}
		}
	}
}
