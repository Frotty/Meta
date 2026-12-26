package de.fatox.meta.ui.dialogs

import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Array
import de.fatox.meta.lang.MetaLanguageBundle
import de.fatox.meta.test.MetaHeadlessUi
import de.fatox.meta.ui.components.MetaFileChooser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Test

class ProjectLocationFieldTest {
	@Test
	fun `opening requires one verified file while creating accepts a directory`() {
		MetaHeadlessUi.install()
		try {
			val language = MetaLanguageBundle(FileHandle("../assets/lang/MetagineBundle"))
			val project = FileHandle("project.json")
			val other = FileHandle("other.json")
			val open = ProjectLocationField(language, MetaFileChooser.SELECT_FILES) { it == project }
			val create = ProjectLocationField(language, MetaFileChooser.SELECT_DIRECTORIES)
			open.selected(Array.with(project))
			assertSame(project, open.file)
			open.selected(Array.with(other))
			assertNull(open.file)
			assertEquals("other", open.button.textValue.peek())
			open.selected(Array.with(project, other))
			assertNull(open.file)

			val folder = FileHandle("new-project")
			create.selected(Array.with(folder))
			assertSame(folder, create.file)
			assertEquals("new-project", create.button.textValue.peek())
			assertNull(open.file)
		} finally {
			MetaHeadlessUi.dispose()
		}
	}
}
