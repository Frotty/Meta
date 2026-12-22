package de.fatox.meta

import com.badlogic.gdx.utils.Json
import de.fatox.meta.api.MetaInputProcessor
import de.fatox.meta.api.ui.UIManager
import de.fatox.meta.api.ui.UIRenderer
import de.fatox.meta.injection.MetaInject
import kotlin.test.Test
import kotlin.test.assertNotSame
import kotlin.test.assertSame

class MetaModuleTest {
	@Test
	fun applicationBindingsSurviveDefaultRegistration() {
		// Meta.create runs the application's injection block before installing the module.
		MetaInject.global(clear = true) {
			singleton<UIManager> { error("must stay lazy") }
			singleton<UIRenderer> { error("must stay lazy") }
			singleton<MetaInputProcessor> { error("must stay lazy") }
		}
		try {
			val bindings = MetaInject.singletons.toMap()
			MetaModule.initialize()
			for ((key, factory) in bindings) assertSame(factory, MetaInject.singletons[key], key.toString())
		} finally {
			MetaInject.global(clear = true) {}
		}
	}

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
