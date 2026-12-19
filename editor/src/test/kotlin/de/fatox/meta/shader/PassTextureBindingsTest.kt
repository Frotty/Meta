package de.fatox.meta.shader

import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.utils.Array
import de.fatox.meta.test.AllocationProbe
import de.fatox.meta.test.MetaHeadlessUi
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class PassTextureBindingsTest {
	@Test
	fun `pass uniforms reuse names and always bind the current attachments`() {
		MetaHeadlessUi.install()
		try {
			val bindings = PassTextureBindings()
			val first = Texture(1, 1, Pixmap.Format.RGBA8888)
			val second = Texture(2, 2, Pixmap.Format.RGBA8888)
			try {
				val textures = Array.with(first, second)
				val names = mutableListOf<String>()
				bindings.bind(1, textures) { name, _ -> names.add(name) }
				assertEquals(listOf("s_pass1_0", "s_pass1_1"), names)
				textures.removeIndex(0)
				var calls = 0
				bindings.bind(1, textures) { name, texture ->
					assertSame(names[0], name)
					assertSame(second, texture)
					calls++
				}
				assertEquals(1, calls)
				if (AllocationProbe.isSupported) {
					assertEquals(0L, AllocationProbe.measure {
						bindings.bind(1, textures) { _, _ -> calls++ }
					})
				}
			} finally {
				second.dispose()
				first.dispose()
			}
		} finally {
			MetaHeadlessUi.dispose()
		}
	}
}
