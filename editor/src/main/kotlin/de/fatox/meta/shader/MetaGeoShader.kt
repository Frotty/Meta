package de.fatox.meta.shader

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.graphics.*
import com.badlogic.gdx.graphics.g3d.Attributes
import com.badlogic.gdx.graphics.g3d.Renderable
import com.badlogic.gdx.graphics.g3d.attributes.ColorAttribute
import com.badlogic.gdx.graphics.g3d.attributes.TextureAttribute
import com.badlogic.gdx.graphics.g3d.utils.RenderContext
import com.badlogic.gdx.math.Vector3
import de.fatox.meta.api.AssetProvider
import de.fatox.meta.api.get
import de.fatox.meta.api.graphics.GLShaderHandle
import de.fatox.meta.api.graphics.MetaGLShader
import de.fatox.meta.injection.MetaInject.Companion.lazyInject
import de.fatox.meta.shader.UniformAssignments.assignCameraUniforms
import de.fatox.meta.shader.UniformAssignments.assignRenderableUniforms

/** Renders scene geometry into a composition pass. */
class MetaGeoShader(shaderHandle: GLShaderHandle) : MetaGLShader(shaderHandle) {
	private lateinit var camera: Camera
	private lateinit var context: RenderContext
	private var u_diffuseColor: Int = -1
	private var s_diffuseTex: Int = -1
	private var s_normalTex: Int = -1

	private var whiteTex: Texture? = null
	private lateinit var emptyNormals: Texture

	private val assetProvider: AssetProvider by lazyInject()

	override fun init() {
		if (whiteTex != null) return
		u_diffuseColor = shaderProgram.getUniformLocation("u_diffuseColor")
		s_diffuseTex = shaderProgram.getUniformLocation("s_diffuseTex")
		s_normalTex = shaderProgram.getUniformLocation("s_normalTex")
		emptyNormals = assetProvider["models/empty_n.png"]

		val pixmap = Pixmap(1, 1, Pixmap.Format.RGB888)
		try {
			pixmap.drawPixel(0, 0, Color.WHITE.toIntBits())
			whiteTex = Texture(pixmap)
		} finally {
			pixmap.dispose()
		}
	}

	override fun begin(camera: Camera, context: RenderContext) {
		this.camera = camera
		this.context = context
		shaderProgram.bind()

		shaderProgram.assignCameraUniforms(camera)

		Gdx.gl.glEnable(GL20.GL_DEPTH_TEST)
	}

	private fun Attributes.getTexture(type: Long): Texture? {
		return get(TextureAttribute::class.java, type)?.textureDescription?.texture
	}

	override fun render(renderable: Renderable) {
		shaderProgram.assignRenderableUniforms(camera, renderable)

		val diffuseTex = renderable.material.getTexture(TextureAttribute.Diffuse) ?: checkNotNull(whiteTex)
		shaderProgram.setUniformi(s_diffuseTex, context.textureBinder.bind(diffuseTex))
		val normalTex = renderable.material.getTexture(TextureAttribute.Normal) ?: emptyNormals
		shaderProgram.setUniformi(s_normalTex, context.textureBinder.bind(normalTex))

		if (renderable.material.has(ColorAttribute.Diffuse)) {
			val col = renderable.material.get(ColorAttribute.Diffuse) as ColorAttribute
			shaderProgram.setUniformf(u_diffuseColor, col.color.r, col.color.g, col.color.b)
		} else {
			tempV.set(1f, 1f, 1f)
			shaderProgram.setUniformf(u_diffuseColor, tempV)
		}

		renderable.meshPart.render(shaderProgram)
	}

	override fun dispose() {
		try {
			super.dispose()
		} finally {
			val texture = whiteTex
			whiteTex = null
			texture?.dispose()
		}
	}

	companion object {
		private val tempV = Vector3()
	}
}
