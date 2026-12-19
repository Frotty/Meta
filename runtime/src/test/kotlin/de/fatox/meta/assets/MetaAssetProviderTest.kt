package de.fatox.meta.assets

import com.badlogic.gdx.Files.FileType
import com.badlogic.gdx.Gdx
import com.badlogic.gdx.assets.loaders.AsynchronousAssetLoader
import com.badlogic.gdx.assets.loaders.FileHandleResolver
import com.badlogic.gdx.assets.loaders.SynchronousAssetLoader
import com.badlogic.gdx.assets.AssetDescriptor
import com.badlogic.gdx.assets.AssetLoaderParameters
import com.badlogic.gdx.assets.AssetManager
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.graphics.Pixmap
import com.badlogic.gdx.graphics.PixmapIO
import com.badlogic.gdx.graphics.Texture
import com.badlogic.gdx.graphics.g2d.TextureAtlas
import com.badlogic.gdx.graphics.g2d.TextureRegion
import com.badlogic.gdx.graphics.g3d.Material
import com.badlogic.gdx.graphics.g3d.Model
import com.badlogic.gdx.utils.GdxRuntimeException
import de.fatox.meta.assets.xpk.XpkProfile
import de.fatox.meta.assets.xpk.XpkWriter
import de.fatox.meta.injection.MetaInject
import de.fatox.meta.test.GdxTestEnvironment
import de.fatox.meta.test.MetaHeadlessUi
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.system.measureTimeMillis

class MetaAssetProviderTest {
	/**
	 * A loose file and a packed entry naming the same asset must be reported, not silently ranked.
	 *
	 * Registration already refuses an overlap between loose files and v1 archives. Resolving loose-versus-v2 with an
	 * `?:` instead would have made one lookup path loud and another quiet about the same mistake, so a stale pack
	 * could serve different bytes depending on which route reached it.
	 */
	@Test
	fun `an asset in both a loose folder and a packed archive is reported`() {
		val root = Files.createTempDirectory("meta-overlap").toFile()
		try {
			val loose = File(root, "assets/data").apply { mkdirs() }
			File(loose, "shared.bin").writeBytes(ByteArray(16) { 1 })

			val profile = XpkProfile.of(
				rootKey = ByteArray(32) { 1 },
				nameHashKey = ByteArray(32) { 2 },
				profileId = 42,
				footerMask = 0x5EED_5EED_5EED_5EEDuL.toLong(),
			)
			MetaInject.global { singleton(profile) }
			try {
				val packs = File(root, "packs").apply { mkdirs() }
				File(packs, "content.xpk").writeBytes(
					XpkWriter(profile).apply { add("data/shared.bin", ByteArray(16) { 2 }) }.build(),
				)

				val provider = MetaAssetProvider()
				assertTrue(provider.loadRawAssetsFromFolder(FileHandle(File(root, "assets"))))
				assertTrue(provider.loadPackedAssetsFromFolder(FileHandle(packs)))

				// Every spelling must reach both sources. While the indexed key folded only slashes and case while
				// the packed one also stripped empty and `.` segments, `./data//shared.bin` missed the index, hit
				// the archive, and returned the packed entry instead of reporting the clash.
				for (spelling in listOf("data/shared.bin", "./data//shared.bin", "Data\\Shared.BIN")) {
					val failure = assertFailsWith<GdxRuntimeException>("spelling '$spelling' should have clashed") {
						provider.getResource(spelling, FileHandle::class.java)
					}
					assertTrue(
						failure.message.orEmpty().contains("packed archive"),
						"the overlap should name both sources, was: ${failure.message}",
					)
				}
				provider.dispose()
			} finally {
				MetaInject.global(clear = true) {}
			}
		} finally {
			root.deleteRecursively()
		}
	}

	@Test
	fun `a rejected loose folder publishes none of its files`(@TempDir directory: File) {
		val root = FileHandle(directory)
		val original = root.child("original").apply { mkdirs() }
		original.child("shared.bin").writeBytes(byteArrayOf(1), false)
		val incoming = root.child("incoming").apply { mkdirs() }
		val extra = incoming.child("extra.bin").apply { writeBytes(byteArrayOf(2), false) }
		val shared = incoming.child("shared.bin").apply { writeBytes(byteArrayOf(3), false) }
		val ordered = object : FileHandle(incoming.file()) {
			override fun list(): kotlin.Array<FileHandle> = arrayOf(extra, shared)
		}
		val provider = MetaAssetProvider()
		try {
			assertTrue(provider.loadRawAssetsFromFolder(original))
			assertFailsWith<GdxRuntimeException> { provider.loadRawAssetsFromFolder(ordered) }
			assertFalse(provider.getResource("extra.bin", FileHandle::class.java).exists())
			assertEquals(1, provider.getResource("shared.bin", FileHandle::class.java).readBytes().single().toInt())
		} finally {
			provider.dispose()
		}
	}

	@Test
	fun `indexing the same pack twice does not introduce an overlap`() {
		val root = FileHandle.tempDirectory("meta-repeat-pack")
		val profile = XpkProfile.of(ByteArray(32) { 1 }, ByteArray(32) { 2 }, 42, 0x5EEDL)
		root.child("content.xpk").writeBytes(XpkWriter(profile).add("data/value.bin", byteArrayOf(42)).build(), false)
		MetaInject.global { singleton(profile) }
		val provider = MetaAssetProvider()
		try {
			assertTrue(provider.loadPackedAssetsFromFolder(root))
			assertTrue(provider.loadPackedAssetsFromFolder(root))
			assertEquals(42, provider.getResource("data/value.bin", FileHandle::class.java).readBytes().single().toInt())
		} finally {
			provider.dispose()
			MetaInject.global(clear = true) {}
			root.deleteDirectory()
		}
	}

	@Test
	fun `texture atlas dependency discovery uses an asynchronous loader`() {
		assertTrue(
			AsynchronousAssetLoader::class.java.isAssignableFrom(MetaTextureAtlasLoader::class.java),
			"Atlas parsing and XPK decompression must not run in AssetManager.update on the render thread",
		)
		assertTrue(
			AsynchronousAssetLoader::class.java.isAssignableFrom(MetaTextureLoader::class.java),
			"Texture decoding and mip generation must stay on AssetManager's worker",
		)
	}

	@Test
	fun `a staged texture becomes ready only after its pixels have uploaded`(@TempDir directory: File) {
		MetaHeadlessUi.install()
		val root = FileHandle(directory)
		val file = root.child("staged.png")
		val provider = MetaAssetProvider()
		try {
			writeStagedTexture(file)
			provider.loadRawAssetsFromFolder(root)
			provider.load(file.name(), Texture::class.java)
			// Stop at the boundary between the libGDX allocation and Meta's incremental pixel upload.
			val manager = assetManagerOf(provider)
			manager.finishLoading()
			assertTrue(manager.isLoaded(file.path(), Texture::class.java))
			assertFalse(provider.isLoaded(file.name(), Texture::class.java))
			assertFalse(provider.update(0))
			assertEquals(512, provider.getResource(file.name(), Texture::class.java).width)
			assertTrue(provider.isLoaded(file.name(), Texture::class.java))
			assertTrue(provider.update(0))
		} finally {
			provider.dispose()
			MetaHeadlessUi.dispose()
		}
	}

	@Test
	fun `disposing during texture decoding also releases uploads produced at shutdown`(@TempDir directory: File) {
		MetaHeadlessUi.install()
		val root = FileHandle(directory)
		val provider = MetaAssetProvider()
		val uploads = MetaAssetProvider::class.java.getDeclaredField("stagedTextureUploads").run {
			isAccessible = true
			get(provider) as StagedTextureUploads
		}
		try {
			try {
				writeStagedTexture(root.child("staged.png"))
				provider.loadRawAssetsFromFolder(root)
				provider.load("staged.png", Texture::class.java)
				// One libGDX update submits the worker. Disposal must now run loadSync to drain that task.
				assertFalse(assetManagerOf(provider).update())
				assertTrue(uploads.isEmpty)
			} finally {
				provider.dispose()
			}
			assertTrue(uploads.isEmpty, "Shutdown left native pixmaps in the upload queue")
		} finally {
			uploads.dispose()
			MetaHeadlessUi.dispose()
		}
	}

	@Test
	fun `a failed blocking load leaves earlier atlas pages usable`(@TempDir directory: File) {
		MetaHeadlessUi.install()
		val root = FileHandle(directory)
		try {
			writeStagedTexture(root.child("sheet.png"))
			root.child("sheet.atlas").writeString("sheet.png\nsize: 512, 512\nmy_frame\n  bounds: 0, 0, 1, 1\n", false)
			for (finishAll in listOf(false, true)) {
				val provider = MetaAssetProvider()
				try {
					provider.loadRawAssetsFromFolder(root)
					provider.load("sheet.atlas", TextureAtlas::class.java)
					provider.load("missing.png", Pixmap::class.java)
					assertFailsWith<GdxRuntimeException> {
						if (finishAll) provider.finish() else provider.getResource("missing.png", Pixmap::class.java)
					}
					assertTrue(provider.isLoaded("sheet.atlas", TextureAtlas::class.java))
					assertTrue(provider.isLoaded("sheet.png", Texture::class.java), "Atlas page still awaiting upload")
					assertEquals(1, provider.loadAnimationFrames("my_frame").size)
					assertTrue(provider.update(0))
				} finally {
					provider.dispose()
				}
			}
		} finally {
			MetaHeadlessUi.dispose()
		}
	}

	@Test
	fun `an atlas loaded while completing another asset exposes its frames on retrieval`(@TempDir directory: File) {
		MetaHeadlessUi.install()
		val root = FileHandle(directory)
		val provider = MetaAssetProvider()
		try {
			val page = Pixmap(4, 4, Pixmap.Format.RGBA8888)
			try {
				PixmapIO.writePNG(root.child("sheet.png"), page)
			} finally {
				page.dispose()
			}
			root.child("sheet.atlas").writeString("sheet.png\nsize: 4, 4\nmy_frame\n  bounds: 0, 0, 1, 1\n", false)
			provider.loadRawAssetsFromFolder(root)
			provider.load("sheet.atlas", TextureAtlas::class.java)
			provider.getResource("meta-icon-error.png", Pixmap::class.java)
			val frame = provider.getResource("my_frame", TextureRegion::class.java)
			val atlas = provider.getResource("sheet.atlas", TextureAtlas::class.java)
			assertEquals(atlas.findRegion("my_frame"), frame)
		} finally {
			provider.dispose()
			MetaHeadlessUi.dispose()
		}
	}

	@Test
	fun `animation frames use the complete atlas names and never pad missing frames`() {
		MetaHeadlessUi.install()
		val root = FileHandle.tempDirectory("meta-animation-atlas")
		val provider = MetaAssetProvider()
		try {
			val page = Pixmap(4, 4, Pixmap.Format.RGBA8888)
			try {
				PixmapIO.writePNG(root.child("sheet.png"), page)
			} finally {
				page.dispose()
			}
			root.child("sheet.atlas").writeString(
				"""
				sheet.png
				size: 4, 4
				Aa
				  bounds: 0, 0, 1, 1
				  index: 0
				Aa
				  bounds: 1, 0, 1, 1
				  index: 1
				BB
				  bounds: 2, 0, 1, 1
				  index: 1
				""".trimIndent(), false,
			)
			provider.loadRawAssetsFromFolder(root)
			provider.getResource("sheet.atlas", TextureAtlas::class.java)

			assertEquals("Aa", (provider.loadAnimationFrames("Aa", 1).first() as TextureAtlas.AtlasRegion).name)
			assertEquals("BB", (provider.loadAnimationFrames("BB", 1).first() as TextureAtlas.AtlasRegion).name)
			assertEquals(2, provider.loadAnimationFrames("Aa", 10).size)
			assertEquals(2, provider.loadAnimationFrames("Aa").size)
			assertEquals(0, (provider.getResource("Aa", TextureRegion::class.java, 0) as TextureAtlas.AtlasRegion).index)
			assertEquals(1, (provider.getResource("Aa", TextureRegion::class.java, 1) as TextureAtlas.AtlasRegion).index)
			assertFailsWith<GdxRuntimeException> { provider.getResource("BB", TextureRegion::class.java, 0) }
		} finally {
			provider.dispose()
			root.deleteDirectory()
			MetaHeadlessUi.dispose()
		}
	}

	@Test
	fun `a failed asset does not keep the queue busy after the remaining assets load`() {
		val provider = MetaAssetProvider()
		val manager = assetManagerOf(provider)
		manager.setLoader(ImmediateAsset::class.java, ImmediateAssetLoader(provider.MetaFileHandleResolver()))
		try {
			provider.load("broken.asset", ImmediateAsset::class.java)
			provider.load("good.asset", ImmediateAsset::class.java)
			assertFailsWith<GdxRuntimeException> { provider.update(1_000) }
			assertTrue(provider.update(1_000))
			assertTrue(provider.update(0))
			assertTrue(provider.isLoaded("good.asset", ImmediateAsset::class.java))
		} finally {
			provider.dispose()
		}
	}

	@Test
	fun `a model without a diffuse texture still finishes loading`() {
		val provider = MetaAssetProvider()
		val manager = assetManagerOf(provider)
		val resolver = provider.MetaFileHandleResolver()
		manager.setLoader(Model::class.java, object : SynchronousAssetLoader<Model, AssetLoaderParameters<Model>>(resolver) {
			override fun getDependencies(fileName: String, file: FileHandle, parameter: AssetLoaderParameters<Model>?) = null
			override fun load(manager: AssetManager, fileName: String, file: FileHandle, parameter: AssetLoaderParameters<Model>?): Model =
				Model().apply { materials.add(Material()) }
		})
		try {
			provider.load("untextured.model", Model::class.java)
			assertTrue(provider.update(1_000))
			assertEquals(1, provider.getResource("untextured.model", Model::class.java).materials.size)
		} finally {
			provider.dispose()
		}
	}

	@Test
	fun `queued assets complete through incremental updates`() {
		val provider = MetaAssetProvider()
		Thread { provider.load("meta-icon-error.png", Pixmap::class.java) }.apply {
			start()
			join()
		}
		assertEquals(0f, provider.progress, "load() must queue rather than finish the asset synchronously")
		assertEquals(false, provider.update(0), "A zero budget must poll without advancing AssetManager")
		assertEquals(0f, provider.progress, "A zero budget must not start queued work")

		var complete = false
		var attempts = 0
		while (!complete && attempts++ < MAX_UPDATE_ATTEMPTS) {
			complete = provider.update(UPDATE_BUDGET_MS)
			if (!complete) Thread.sleep(1)
		}

		assertTrue(complete, "Asset queue did not complete")
		assertEquals(1f, provider.progress)
		provider.getResource("meta-icon-error.png", Pixmap::class.java)
		provider.dispose()
	}

	@Test
	fun `a generous update budget drains multiple completed loading steps`() {
		val provider = MetaAssetProvider()
		val manager = assetManagerOf(provider)
		manager.setLoader(ImmediateAsset::class.java, ImmediateAssetLoader(provider.MetaFileHandleResolver()))
		provider.load("first.asset", ImmediateAsset::class.java)
		provider.load("second.asset", ImmediateAsset::class.java)
		provider.load("third.asset", ImmediateAsset::class.java)

		assertTrue(provider.update(1_000), "The provider should keep advancing work inside the supplied budget")
		provider.dispose()
	}

	@Test
	fun `an unfinished asynchronous loader returns without spinning through the budget`() {
		val started = CountDownLatch(1)
		val release = CountDownLatch(1)
		val provider = MetaAssetProvider()
		val manager = assetManagerOf(provider)
		manager.setLoader(BlockedAsset::class.java, BlockedAssetLoader(provider.MetaFileHandleResolver(), started, release))
		try {
			provider.load("blocked.asset", BlockedAsset::class.java)
			provider.update(1)
			assertTrue(started.await(2, TimeUnit.SECONDS), "The asynchronous loader did not start")

			val elapsed = measureTimeMillis { assertEquals(false, provider.update(500)) }

			assertTrue(elapsed < 100, "A no-progress poll burned ${elapsed}ms of the render-thread budget")
		} finally {
			release.countDown()
			provider.dispose()
		}
	}

	@Test
	fun `lazy retrieval still loads a single unqueued asset`() {
		val provider = MetaAssetProvider()
		provider.getResource("meta-icon-error.png", Pixmap::class.java)
		assertEquals(1f, provider.progress)
		provider.dispose()
	}

	@Test
	fun `queued raw images keep their external source with or without an internal namesake`(@TempDir directory: File) {
		val original = Gdx.files
		val internal = FileHandle(directory.resolve("internal"))
		val external = directory.resolve("external")
		Gdx.files = object : com.badlogic.gdx.Files by original {
			override fun getExternalStoragePath(): String = external.absolutePath
			override fun external(path: String): FileHandle = object : FileHandle(path, FileType.External) {}
			override fun internal(path: String): FileHandle = internal.child(path)
		}
		val image = Pixmap(1, 1, Pixmap.Format.RGBA8888)
		try {
			val folder = Gdx.files.external("textures42")
			val file = folder.child("flower.png")
			val red = 0xff0000ff.toInt()
			image.drawPixel(0, 0, red)
			PixmapIO.writePNG(file, image)
			for (shadow in listOf(false, true)) {
				if (shadow) {
					image.drawPixel(0, 0, 0x00ff00ff)
					PixmapIO.writePNG(internal.child(file.path()), image)
				}
				val provider = MetaAssetProvider()
				try {
					assertTrue(provider.loadRawAssetsFromFolder(folder))
					assertEquals(file, provider.getResource("flower.png", FileHandle::class.java))
					provider.load("flower.png", Pixmap::class.java)
					var attempts = 0
					while (!provider.update(UPDATE_BUDGET_MS) && attempts++ < MAX_UPDATE_ATTEMPTS) Thread.sleep(1)
					assertTrue(provider.isLoaded("flower.png", Pixmap::class.java))
					assertEquals(red, provider.getResource("flower.png", Pixmap::class.java).getPixel(0, 0))
				} finally {
					provider.dispose()
				}
			}
			// A second, explicitly indexed source using the first file's manager key is ambiguous.
			val provider = MetaAssetProvider()
			try {
				assertTrue(provider.loadRawAssetsFromFolder(folder))
				assertFailsWith<GdxRuntimeException> { provider.loadRawAssetsFromFolder(internal) }
				assertEquals(file, provider.getResource(file.path(), FileHandle::class.java))
			} finally {
				provider.dispose()
			}
		} finally {
			image.dispose()
			Gdx.files = original
		}
	}

	@Test
	fun `raw asset lookup ignores filename case and separator style`() {
		val root = FileHandle.tempDirectory("meta-case-assets")
		val font = root.child("Fonts").child("Oxanium-SemiBold.TTF")
		font.parent().mkdirs()
		font.writeString("test", false)
		val provider = MetaAssetProvider()
		try {
			assertTrue(provider.loadRawAssetsFromFolder(root))
			assertTrue(provider.getResource("fonts\\oxanium-semibold.ttf", FileHandle::class.java).exists())
		} finally {
			provider.dispose()
			root.deleteDirectory()
		}
	}

	@Test
	fun `asset lookup keys normalize separators and case without changing the source path`() {
		assertEquals("fonts/montserrat.ttf", assetPathKey("Fonts\\Montserrat.TTF"))
	}

	companion object {
		private const val UPDATE_BUDGET_MS = 1
		private const val MAX_UPDATE_ATTEMPTS = 1_000

		@JvmStatic
		@BeforeAll
		fun initializeGdx() = GdxTestEnvironment.ensure()
	}

	private class BlockedAsset
	private class ImmediateAsset

	private class ImmediateAssetLoader(
		resolver: FileHandleResolver,
	) : SynchronousAssetLoader<ImmediateAsset, AssetLoaderParameters<ImmediateAsset>>(resolver) {
		override fun getDependencies(
			fileName: String,
			file: FileHandle,
			parameter: AssetLoaderParameters<ImmediateAsset>?,
		): com.badlogic.gdx.utils.Array<AssetDescriptor<*>>? = null

		override fun load(
			manager: AssetManager,
			fileName: String,
			file: FileHandle,
			parameter: AssetLoaderParameters<ImmediateAsset>?,
		): ImmediateAsset {
			check(fileName != "broken.asset") { "Fixture asset failed to load" }
			return ImmediateAsset()
		}
	}

	private class BlockedAssetLoader(
		resolver: FileHandleResolver,
		private val started: CountDownLatch,
		private val release: CountDownLatch,
	) : AsynchronousAssetLoader<BlockedAsset, AssetLoaderParameters<BlockedAsset>>(resolver) {
		override fun getDependencies(
			fileName: String,
			file: FileHandle,
			parameter: AssetLoaderParameters<BlockedAsset>?,
		): com.badlogic.gdx.utils.Array<AssetDescriptor<*>>? = null

		override fun loadAsync(
			manager: AssetManager,
			fileName: String,
			file: FileHandle,
			parameter: AssetLoaderParameters<BlockedAsset>?,
		) {
			started.countDown()
			release.await()
		}

		override fun loadSync(
			manager: AssetManager,
			fileName: String,
			file: FileHandle,
			parameter: AssetLoaderParameters<BlockedAsset>?,
		): BlockedAsset = BlockedAsset()
	}

	private fun writeStagedTexture(file: FileHandle) {
		val image = Pixmap(512, 512, Pixmap.Format.RGBA8888)
		try {
			PixmapIO.writePNG(file, image)
		} finally {
			image.dispose()
		}
	}

	private fun assetManagerOf(provider: MetaAssetProvider): AssetManager {
		val field = MetaAssetProvider::class.java.getDeclaredField("assetManager").apply { isAccessible = true }
		return field.get(provider) as AssetManager
	}
}
