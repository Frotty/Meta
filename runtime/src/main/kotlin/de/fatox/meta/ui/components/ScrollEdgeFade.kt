package de.fatox.meta.ui.components

import com.badlogic.gdx.graphics.g2d.Batch
import com.badlogic.gdx.graphics.glutils.ShaderProgram
import com.badlogic.gdx.math.Rectangle
import com.badlogic.gdx.math.Vector3
import com.badlogic.gdx.scenes.scene2d.ui.ScrollPane
import de.fatox.meta.ui.MetaSkin
import de.fatox.meta.ui.MetaSpacing

/** Fades only the clipped children, leaving the background, scrollbar and any surrounding chrome intact. */
internal class ScrollEdgeFade {
	// Capture the pane's own clip before ScissorStack intersects it with any enclosing scissor.
	val clip = Rectangle()
	private val low = Vector3()
	private val high = Vector3()
	private val opaque = FloatArray(4)
	private val scale = FloatArray(4)

	inline fun draw(pane: ScrollPane, batch: Batch, children: () -> Unit) {
		val shader = MetaSkin.scrollFadeShader
		if (shader == null || (pane.maxX <= 0f && pane.maxY <= 0f)) {
			children()
			return
		}
		val previous = batch.shader
		val parent = active
		prepare(pane, batch, if (previous === shader) parent else null)
		// ScrollPane flushes before entering the clip. Nested panes share the shader and change its uniforms.
		batch.shader = shader
		active = this
		try {
			applyTo(shader)
			children()
		} finally {
			active = parent
			batch.flush()
			batch.shader = previous
			if (previous === shader) parent?.applyTo(shader)
		}
	}

	private fun prepare(pane: ScrollPane, batch: Batch, parent: ScrollEdgeFade?) {
		// Use the same projected space as the vertices, independent of UI scale, viewport offset and HiDPI.
		low.set(clip.x, clip.y, 0f).mul(batch.transformMatrix).prj(batch.projectionMatrix)
		high.set(clip.x + clip.width, clip.y + clip.height, 0f).mul(batch.transformMatrix).prj(batch.projectionMatrix)
		val dx = (high.x - low.x) / clip.width
		val dy = (high.y - low.y) / clip.height
		edge(0, low.x, dx, clip.width, pane.visualScrollX, parent)
		edge(1, low.y, dy, clip.height, pane.maxY - pane.visualScrollY, parent)
		edge(2, -high.x, dx, clip.width, pane.maxX - pane.visualScrollX, parent)
		edge(3, -high.y, dy, clip.height, pane.visualScrollY, parent)
	}

	private fun edge(i: Int, boundary: Float, unit: Float, size: Float, hidden: Float, parent: ScrollEdgeFade?) {
		// Limit the effect in small panes and ease it away as the last few units of overflow disappear.
		val length = fadeLength(size)
		opaque[i] = boundary + unit * minOf(length, hidden)
		scale[i] = if (hidden > 0f && unit > 0f) 1f / (unit * length) else 0f
		// Keep the tighter fade on each side so an inner list cannot punch through its parent's fade.
		if (parent != null && parent.scale[i] > 0f && (scale[i] == 0f || parent.opaque[i] > opaque[i])) {
			opaque[i] = parent.opaque[i]
			scale[i] = parent.scale[i]
		}
	}

	private fun applyTo(shader: ShaderProgram) {
		shader.setUniformf("u_opaque", opaque[0], opaque[1], opaque[2], opaque[3])
		shader.setUniformf("u_scale", scale[0], scale[1], scale[2], scale[3])
	}

	companion object {
		/** Keep at least the middle half of even a short viewport clear for its content. */
		fun fadeLength(viewport: Float): Float = minOf(MetaSpacing.XL, viewport * 0.25f)

		// The GL thread draws one subtree at a time. Restored in finally, including on a failed child draw.
		private var active: ScrollEdgeFade? = null

		fun createShader(): ShaderProgram {
			val program = ShaderProgram(VERTEX, FRAGMENT)
			if (!program.isCompiled) {
				val log = program.log
				program.dispose()
				error("Could not compile scroll fade shader: $log")
			}
			return program
		}

		private const val VERTEX = """
			attribute vec4 a_position;
			attribute vec4 a_color;
			attribute vec2 a_texCoord0;
			uniform mat4 u_projTrans;
			uniform vec4 u_opaque;
			uniform vec4 u_scale;
			varying vec4 v_color;
			varying vec2 v_texCoords;
			varying vec4 v_fade;
			void main() {
				v_color = a_color;
				v_color.a *= 255.0 / 254.0;
				v_texCoords = a_texCoord0;
				gl_Position = u_projTrans * a_position;
				vec2 p = gl_Position.xy / gl_Position.w;
				v_fade = (u_opaque - vec4(p, -p)) * u_scale;
			}
		"""
		private const val FRAGMENT = """
			#ifdef GL_ES
			precision mediump float;
			#endif
			varying vec4 v_color;
			varying vec2 v_texCoords;
			varying vec4 v_fade;
			uniform sampler2D u_texture;
			void main() {
				float edge = max(max(v_fade.x, v_fade.y), max(v_fade.z, v_fade.w));
				gl_FragColor = v_color * texture2D(u_texture, v_texCoords);
				gl_FragColor.a *= 1.0 - smoothstep(0.0, 1.0, edge);
			}
		"""
	}
}
