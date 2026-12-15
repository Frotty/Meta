package de.fatox.meta

import com.badlogic.gdx.utils.Json
import de.fatox.meta.injection.MetaInject
import kotlin.test.Test
import kotlin.test.assertNotSame

class MetaModuleTest {
	@Test
	fun applicationRecreationInstallsFreshServices() {
		fun boot(): Json {
			MetaInject.global(clear = true) {}
			MetaModule.initialize()
			return MetaInject.inject()
		}
		try {
			assertNotSame(boot(), boot())
		} finally {
			MetaInject.global(clear = true) {}
		}
	}
}
