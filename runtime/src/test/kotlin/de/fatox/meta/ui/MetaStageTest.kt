package de.fatox.meta.ui

import com.badlogic.gdx.graphics.g2d.BitmapFont
import com.badlogic.gdx.graphics.g2d.SpriteBatch
import com.badlogic.gdx.scenes.scene2d.ui.Table
import de.fatox.meta.input.MetaInput
import de.fatox.meta.test.MetaHeadlessUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MetaStageTest {
	@Test
	fun `standalone host installs the skin incrementally and detaches input on disposal`() {
		MetaHeadlessUi.install(installSkinDefaults = false)
		try {
			MetaSkin.dispose()
			val batch = SpriteBatch()
			MetaHeadlessUi.own(batch)
			val input = MetaInput.withExternalControllers()
			val ui = MetaStage(batch, input, BitmapFont())
			try {
				assertFalse(ui.prepare(0))
				assertTrue(ui.prepare(Int.MAX_VALUE))
				ui.resize(960, 540, 1.25f)
				val table = Table()
				ui.addTable(table)
				table.validate()
				assertEquals(1200f, table.width)
				assertEquals(675f, table.height)
				assertTrue(MetaSkin.skin().has(MetaSkin.BUTTON, com.badlogic.gdx.scenes.scene2d.ui.Button.ButtonStyle::class.java))
			} finally {
				ui.dispose()
			}
			assertFalse(input.removeGlobalInputProcessor(ui.stage))
		} finally {
			MetaHeadlessUi.dispose()
		}
	}
}
