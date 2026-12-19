package de.fatox.meta.assets

import com.badlogic.gdx.Gdx
import com.badlogic.gdx.files.FileHandle
import com.badlogic.gdx.utils.Json
import com.badlogic.gdx.utils.JsonValue
import com.badlogic.gdx.utils.JsonWriter
import com.badlogic.gdx.utils.GdxRuntimeException
import com.badlogic.gdx.utils.ObjectMap
import com.badlogic.gdx.utils.ObjectSet
import com.badlogic.gdx.utils.reflect.ClassReflection
import de.fatox.meta.api.extensions.MetaLoggerFactory
import de.fatox.meta.api.extensions.debug
import de.fatox.meta.api.extensions.error
import de.fatox.meta.api.extensions.trace
import de.fatox.meta.api.extensions.warn
import de.fatox.meta.canonicalAppStorageName
import de.fatox.meta.injection.MetaInject.Companion.inject
import kotlinx.serialization.KSerializer
import java.io.File
import java.io.IOException
import java.io.StringWriter
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.ThreadLocalRandom
import javax.crypto.SecretKey
import kotlin.reflect.KClass

private val log = MetaLoggerFactory.logger {}

/**
 * Stores application data as JSON beneath the game's save directory, and caches what it loads.
 *
 * This holds settings, keybindings and window layout - things a player configures once and expects to keep - so the
 * two properties that matter most are that a save either lands completely or not at all, and that a file which fails
 * to parse is never the last copy of anything.
 *
 * Prefer reusable [MetaDataKey] instances over the deprecated string-key overloads.
 */
class MetaData private constructor(
	root: FileHandle?,
	private val allowLegacy: Boolean,
	private val encryption: MetaDataEncryption?,
) {
	/** Existing game types retain the libGDX fallback until they register a serializer. */
	@JvmOverloads
	constructor(root: FileHandle? = null) : this(root, true, null)

	private val formats = MetaDataFormats(allowLegacy)

	/** Supply a generated serializer and a direct default factory at startup, before using this type. */
	fun <T : Any> register(type: KClass<T>, serializer: KSerializer<T>, defaults: () -> T) {
		formats.register(type, serializer, defaults)
	}

	/**
	 * Like [register], with a one-way migration for historical plaintext JSON. Only invoked when
	 * the generated decoder rejects the original data. Edit recognized legacy shapes in memory,
	 * leaving unknown fields alone. The serializer validates the result before it can be used.
	 * Reading never writes the migrated value back. A later explicit save uses the current schema.
	 */
	fun <T : Any> registerMigrating(
		type: KClass<T>,
		serializer: KSerializer<T>,
		migrate: (JsonValue) -> Unit,
		defaults: () -> T,
	) {
		require(encryption == null) { "Legacy JSON migrations require a plaintext store" }
		formats.register(type, serializer, defaults, migrate)
	}

	internal class CacheObj<T : Any>(var obj: T, var created: Long)

	/** A staging file and the channel that created it, kept together so the name is never resolved twice. */
	private class Scratch(val file: File, val channel: FileChannel)

	private val fileHandleCache = ObjectMap<String, FileHandle>()
	private val jsonCache = ObjectMap<String, CacheObj<Any>>()
	private var output = StringWriter()
	private val comparison by lazy(LazyThreadSafetyMode.NONE) { ByteArray(DEFAULT_BUFFER_SIZE) }

	/**
	 * Keys whose most recent read failed, so their file holds data this process could not see.
	 *
	 * The write is the dangerous half, not the read, which is why the guard lives here rather than in each caller.
	 * Three of them had already grown their own version - the input profile, audio/video settings, and window layout
	 * through fifteen `metaSave` sites - and every one of those was a place a default reached disk and replaced a
	 * file that was intact. An entry clears the moment a read of that key succeeds.
	 */
	private val unreadable = ObjectSet<String>()

	// Only unregistered consumer types on a compatibility store need reflective libGDX JSON.
	private val json by lazy(LazyThreadSafetyMode.NONE) {
		Json().apply { setOutputType(JsonWriter.OutputType.json) }
	}

	/**
	 * Where saved data lives. Overridable so tests get a temporary directory.
	 *
	 * Without this the only root was the user's home directory, so exercising persistence at all meant writing into
	 * whoever ran the build - which is why none of this was tested.
	 *
	 * Not created here. Constructing this class is not a reason to put a directory in someone's home folder, and the
	 * first save creating it is also what lets [createDirectories] see that it was new and force its parent entry -
	 * creating it eagerly meant the very first save was the one whose path could not be made durable.
	 */
	val dataRoot: FileHandle = root ?: Gdx.files.external(".${canonicalAppStorageName(inject("gameName"))}")
		.child(GLOBAL_DATA_FOLDER_NAME)

	/**
	 * Whether [dataRoot] is the one this class picked rather than one it was handed.
	 *
	 * Only the default root has a legacy layout to fall back to. Deciding that by comparing paths meant any supplied
	 * root matched itself and inherited the fallback, so an instance pointed at a temporary directory would read -
	 * and then save over - a real `.meta<key>` file in the user's home.
	 */
	private val usesDefaultRoot: Boolean = root == null

	private fun cacheId(key: String, parent: FileHandle): String =
		parent.file().absolutePath + '\u0000' + key

	/**
	 * When the value behind [handle] was stored, or `null` if nothing is stored there.
	 *
	 * Every question about whether a stored value exists goes through here, because the file *is* the value and the
	 * caches only mirror it. Letting each caller answer it for itself is what made the three answers disagree: [read]
	 * kept serving a cached object after its file was deleted, [has] reported a key that had only ever been *looked
	 * up* as present, and an unchanged [save] left the cache pointing at the previous instance.
	 *
	 * Absence is `null` rather than a reserved timestamp. `File.lastModified` already returns zero for a file that is
	 * not there, so reusing zero for "nothing stored" would read a real file dated to the epoch - one restored from an
	 * archive that carried no timestamps, say - as missing, and answer with defaults over a perfectly good save.
	 */
	private fun storedAt(handle: FileHandle): Long? = if (handle.exists()) handle.lastModified() else null

	// ---- saving ---------------------------------------------------------------------------------------------

	@Suppress("DEPRECATION")
	fun <T : Any> save(key: MetaDataKey<T>, obj: T, target: FileHandle = dataRoot): FileHandle =
		save(key.name, obj, target)

	/**
	 * For settings autosaved from input and window callbacks. Returns false on an I/O failure or a
	 * protected unreadable key. The next update can try again. Serialization errors still propagate.
	 * Use [save] for explicit saves whose caller needs the I/O exception.
	 */
	fun <T : Any> trySave(key: MetaDataKey<T>, obj: T, target: FileHandle = dataRoot): Boolean {
		val handle = getCachedHandle(key, target)
		return try {
			store(key.name, obj, target, handle)
		} catch (failure: IOException) {
			log.error("Could not save $handle", failure)
			false
		} catch (failure: GdxRuntimeException) {
			// FileHandle wraps failures while comparing the previous file with the new bytes.
			if (failure.cause !is IOException) throw failure
			log.error("Could not save $handle", failure)
			false
		}
	}

	/**
	 * Serializes [obj] and replaces the stored value, atomically.
	 *
	 * @return the [FileHandle] the value now lives in.
	 */
	@Deprecated(
		"Use MetaData#save with MetaDataKey. " +
			"This method will be made private in a future version. " +
			"Note that it is advised to cache the MetaDataKey.",
		ReplaceWith(
			"save(MetaDataKey<T>(key),obj,target)",
			"de.fatox.meta.assets.MetaData",
			"de.fatox.meta.assets.MetaDataKey",
			"com.badlogic.gdx.files.FileHandle",
		)
	)
	fun <T : Any> save(key: String, obj: T, target: FileHandle = dataRoot): FileHandle {
		val handle = getCachedHandle(key, target)
		store(key, obj, target, handle)
		return handle
	}

	private fun store(key: String, obj: Any, target: FileHandle, handle: FileHandle): Boolean {
		val id = cacheId(key, target)
		if (unreadable.contains(id)) {
			// Whatever is in this file, it is not what is about to be written, and this process never managed to see
			// it. Callers arrive here holding a default they were handed for exactly that reason, so writing is how
			// the value gets destroyed. Refuse until a read of this key succeeds, which clears the mark.
			log.error("Refusing to save $key: its stored value could not be read, and writing would replace it")
			return false
		}

		val format = formats.find<Any>(obj::class)
		val newBytes = format?.encode(obj) ?: encode(obj)
		val protection = encryption

		// Authenticate the old value even on a write without a prior read. A lost key must never
		// turn a save into a silent replacement of a recoverable encrypted record.
		val unchanged = handle.exists() && if (protection == null) matches(handle, newBytes) else {
			val schema = checkNotNull(format).serializer.descriptor.serialName
			protection.open(key, schema, handle.readBytes()).contentEquals(newBytes)
		}
		if (unchanged) {
			log.trace { "Unchanged, not rewriting: $key" }
			// Still adopt the caller's instance. The bytes match, so this is the same value either way, and skipping
			// it meant a later read handed back whichever object happened to be cached rather than the one saved.
			if (protection == null) jsonCache.put(id, CacheObj(obj, handle.lastModified()))
			return true
		}

		log.debug { "Saving $key (${obj::class.simpleName}) to $target" }
		val stored = protection?.seal(key, checkNotNull(format).serializer.descriptor.serialName, newBytes) ?: newBytes
		writeAtomically(handle, stored)
		if (protection == null) jsonCache.put(id, CacheObj(obj, handle.lastModified()))
		return true
	}

	private fun encode(obj: Any): ByteArray {
		// Json closes the writer after each document. StringWriter permits reuse after close.
		try {
			json.toJson(obj, output)
			return output.toString().toByteArray()
		} finally {
			// A one-off project export must not pin its entire buffer for the lifetime of the game.
			if (output.buffer.capacity() > 256 * 1024) output = StringWriter()
			else output.buffer.setLength(0)
		}
	}

	private fun matches(handle: FileHandle, bytes: ByteArray): Boolean {
		val chunk = comparison
		handle.read().use { input ->
			var offset = 0
			while (offset < bytes.size) {
				val n = input.read(chunk)
				if (offset == 0 && n > 0) MetaDataEncryption.requirePlaintext(chunk)
				if (n <= 0 || n > bytes.size - offset) return false
				// The range overload of Arrays.equals is unavailable on older Android releases.
				for (i in 0 until n) if (chunk[i] != bytes[offset + i]) return false
				offset += n
			}
			return input.read() == -1
		}
	}

	/**
	 * Writes to a scratch file, flushes it to the device, then renames it over the target.
	 *
	 * A direct write leaves a window in which the file on disk is neither the old value nor the new one, and killing
	 * a game while it saves is ordinary behaviour rather than an edge case. A rename is atomic, so a reader sees one
	 * complete version or the other.
	 *
	 * The catch is that the published file is a *new* file, not the old one with new contents. Everything an in-place
	 * write got for free now has to be re-established here on purpose, and each property that was missed turned up as
	 * its own bug rather than as a variation of this one. So the set is written down rather than remembered:
	 *
	 * | Property        | How the replacement carries it                                                           |
	 * |-----------------|------------------------------------------------------------------------------------------|
	 * | Name            | the scratch sits in the target's own directory, which is what lets the rename be a replace |
	 * | Naming rules    | the scratch name is a fixed length, so neither a very short nor a very long key can break it |
	 * | Contents        | written and flushed to the device before the rename, so no kill can publish a partial file |
	 * | Directory entry | the parent directory is forced afterwards, or a power loss can still drop the new entry    |
	 * | Permissions     | umask for a file this creates, or the replaced file's mode - set before the force covers it |
	 * | Link identity   | [resolvedFile] follows the path to the file first, so a link's destination is replaced     |
	 *
	 * Not carried, deliberately: ownership, creation time, Windows DOS attributes and any extended attributes. A game's
	 * save file is not hidden or system, and its save directory belongs to one user, so there is nothing there worth
	 * the code to preserve. Anything added to that list belongs in the table above, with a test.
	 */
	private fun writeAtomically(handle: FileHandle, bytes: ByteArray) {
		val target = resolvedFile(handle)
		val directory = target.parentFile
		val createdDirectories = createDirectories(directory)

		val scratch = createScratch(directory)
		try {
			// Before the write, not after. `force(true)` covers metadata as well as contents, so the mode has to be
			// in place by then or a power loss can recover the file with the scratch's mode instead of the carried
			// one. Setting it first is only possible because the channel is already open - POSIX checks permissions
			// at open, so writing continues to work even when the mode carried over withholds owner-write.
			carryPermissions(target, scratch.file)
			scratch.channel.use { channel ->
				val buffer = ByteBuffer.wrap(bytes)
				while (buffer.hasRemaining()) channel.write(buffer)
				channel.force(true)
			}
			try {
				Files.move(
					scratch.file.toPath(),
					target.toPath(),
					StandardCopyOption.ATOMIC_MOVE,
					StandardCopyOption.REPLACE_EXISTING,
				)
			} catch (_: AtomicMoveNotSupportedException) {
				// Some network and virtual filesystems refuse an atomic replace. A plain one still beats writing
				// through the live file, and the flush above means the source was complete before either happened.
				log.debug { "Atomic replace unavailable for ${target.name}; falling back to a plain move" }
				Files.move(scratch.file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
			}
			syncDirectory(directory)
			// A directory's own entry lives in its parent, so a directory this save had to create is only durable
			// once that parent is forced too. Nested keys are ordinary - `MetaUiManager` stores window layout under
			// `<screen>/<name>` - so a first save can create the path the file needs and lose it to a power cut.
			for (index in createdDirectories.indices) {
				createdDirectories[index].parentFile?.let(::syncDirectory)
			}
		} finally {
			// A no-op once the move succeeded, and the reason a failed save leaves no half-written file behind for
			// the next launch to read as corrupt.
			scratch.file.delete()
		}
	}

	/**
	 * [base] with [suffix] appended, trimmed to fit a filesystem's limit on one path component.
	 *
	 * Both names this class invents are derived from a key it does not choose, and the limit applies to the whole
	 * component, so a key that saves perfectly well can produce a derived name that cannot be created. The scratch
	 * file avoids that by owing nothing to the key; a quarantined file has to stay recognisable, so it keeps as much
	 * of the name as fits. Silently failing to place it would leave the damaged bytes with nowhere to go, which is
	 * the one thing quarantine exists to prevent.
	 */
	private fun boundedName(base: String, suffix: String): String {
		val room = MAX_NAME_BYTES - suffix.toByteArray().size
		var kept = base
		while (kept.isNotEmpty() && kept.toByteArray().size > room) {
			kept = kept.substring(0, kept.length - 1)
		}
		return kept + suffix
	}

	/**
	 * Creates [directory] and any missing parent, returning those that had to be created.
	 *
	 * The caller needs the list because each new directory's entry has to be flushed in *its* parent, which
	 * [syncDirectory] on the leaf alone does not do.
	 */
	private fun createDirectories(directory: File): List<File> {
		if (directory.isDirectory) return emptyList()

		val missing = ArrayList<File>()
		var current: File? = directory
		while (current != null && !current.isDirectory) {
			missing.add(current)
			current = current.parentFile
		}
		directory.mkdirs()
		return missing
	}

	/**
	 * Claims an empty, uniquely named sibling of the target to stage the new contents in.
	 *
	 * Created exclusively, so it can only ever be a file this call made: an existing file of that name is never
	 * opened, and neither is a link planted where one would go. A predictable name opened with `TRUNCATE_EXISTING`
	 * would have destroyed the first and written through the second.
	 *
	 * The channel the creation opened is the one handed back and written through. Creating the file and then
	 * reopening it by name would be two chances to resolve that name, and only the first of them is exclusive.
	 *
	 * The name is a fixed length and owes nothing to the key, which is what keeps it inside a filesystem's 255-byte
	 * component limit however long the key is - deriving it from the target meant a key that saved fine on its own
	 * had a sibling too long to create. Creating the file here rather than asking `Files.createTempFile` for it is
	 * what gives a new save the directory's umask.
	 */
	private fun createScratch(directory: File): Scratch {
		var attempt = 0
		while (true) {
			val unique = java.lang.Long.toHexString(ThreadLocalRandom.current().nextLong())
			val candidate = File(directory, "$SCRATCH_PREFIX$unique$SCRATCH_SUFFIX")
			try {
				val channel = FileChannel.open(
					candidate.toPath(),
					StandardOpenOption.CREATE_NEW,
					StandardOpenOption.WRITE,
				)
				return Scratch(candidate, channel)
			} catch (failure: FileAlreadyExistsException) {
				if (++attempt >= MAX_SCRATCH_ATTEMPTS) throw failure
			}
		}
	}

	/**
	 * The file [handle] ultimately names, following a symbolic link to its destination.
	 *
	 * Everything that acts on the *file* rather than on the path goes through here, because replacing and renaming
	 * both consume what they are given: handed a link, [writeAtomically] would swap the link itself for a regular
	 * file and [quarantine] would rename the link aside, leaving the real file untouched. Settings deliberately
	 * redirected into a synchronised folder would lose the redirection on the next save, where the plain write this
	 * replaced followed it.
	 */
	private fun resolvedFile(handle: FileHandle): File {
		val path = handle.file().absoluteFile.toPath()
		return try {
			if (!Files.isSymbolicLink(path)) return path.toFile()
			try {
				path.toRealPath().toFile()
			} catch (_: IOException) {
				// Something along the way does not exist yet, so walk the chain by hand to wherever it ends and let
				// the write create that - which is what writing through the links would have done. Following only the
				// first hop would replace an intermediate link instead, dismantling half of a redirection.
				var current = path
				var hops = 0
				while (Files.isSymbolicLink(current) && hops++ < MAX_LINK_HOPS) {
					val destination = Files.readSymbolicLink(current)
					current = (if (destination.isAbsolute) destination else current.parent.resolve(destination))
						.normalize()
				}
				if (Files.isSymbolicLink(current)) {
					// Still a link after the limit: the chain loops, or is longer than any real redirection. There is
					// no destination to write, and publishing over whichever link the walk stopped on would dismantle
					// the redirection - so refuse rather than pick one. Unchecked on purpose, so it passes the
					// IOException handler below instead of falling back to writing over the entry link.
					throw GdxRuntimeException("Refusing to save through an unresolvable chain of links at $path")
				}
				current.toFile()
			}
		} catch (failure: IOException) {
			log.debug { "Could not resolve $path, using it as given: ${failure.message}" }
			path.toFile()
		}
	}

	/**
	 * Gives [scratch] the permissions of the file it is about to replace.
	 *
	 * Publishing by rename would otherwise hand the target whatever mode the scratch file happened to have, so a
	 * project's metadata that collaborators could read stops being readable to them on the next save.
	 *
	 * There is nothing to carry when the target does not exist yet, and nothing that should be: a file created here
	 * takes the directory's umask like any other, which is what [writeAtomically] opens it for. Windows has no POSIX
	 * view, so there is no mode to lose and nothing to do.
	 */
	private fun carryPermissions(target: File, scratch: File) {
		if (!target.exists()) return
		try {
			Files.setPosixFilePermissions(scratch.toPath(), Files.getPosixFilePermissions(target.toPath()))
		} catch (_: UnsupportedOperationException) {
			// Not a POSIX filesystem: permissions are not something the replacement can drop here.
		} catch (failure: IOException) {
			log.debug { "Could not carry ${target.name}'s permissions onto the scratch file: ${failure.message}" }
		}
	}

	/**
	 * Flushes [directory]'s own contents so the rename that published a save is durable.
	 *
	 * Syncing the scratch file makes its *bytes* durable; the rename is a change to the directory, and on POSIX
	 * filesystems that is a separate flush. Without it a power loss just after the move can drop the directory entry
	 * and take an acknowledged save with it, leaving the previous value in place.
	 *
	 * Windows exposes no directory handle to flush and refuses the open, and it is not needed there. Failing is
	 * therefore not an error: the bytes are already on the device and the rename has already returned.
	 */
	private fun syncDirectory(directory: File) {
		try {
			FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
		} catch (failure: IOException) {
			log.trace { "No directory sync for $directory: ${failure.message}" }
		}
	}

	// ---- loading --------------------------------------------------------------------------------------------

	/**
	 * What is stored under a key.
	 *
	 * The three cases exist because two of them used to be one. A single nullable answer could not say whether a key
	 * had nothing in it or had something this process failed to read, and the difference decides whether writing is
	 * safe: over nothing, a write costs nothing; over a file that is intact but momentarily unreadable - held by a
	 * scanner, a sync client, a permission blip - a write destroys it. Callers reached for
	 * `load(key) ?: defaults().also { save(it) }`, which is the correct thing to do for one case and data loss in the
	 * other, and nothing in the type stopped them.
	 */
	sealed interface StoredValue<out T : Any> {
		/** Read and parsed. */
		data class Present<T : Any>(val value: T) : StoredValue<T>

		/**
		 * Nothing usable is stored, and nothing can be lost by writing.
		 *
		 * Either the file is not there, or it was damaged and has been set aside - [MetaData.CORRUPT_SUFFIX] - so its
		 * bytes survive somewhere else and the live path is free.
		 */
		data object Absent : StoredValue<Nothing>

		/**
		 * Something is stored and this process could not get at it. **Do not write over this.**
		 *
		 * The data is still there and still intact as far as anyone knows; the failure is in the reading. Use a
		 * default in memory if you need one, and leave the file alone until a later read succeeds.
		 */
		data class Unreadable(val cause: Throwable) : StoredValue<Nothing>
	}

	@Suppress("DEPRECATION")
	fun <T : Any> get(key: MetaDataKey<T>, type: KClass<out T>, parent: FileHandle = dataRoot): T =
		get(key.name, type, parent)

	/**
	 * Returns the stored value, or a fresh instance when there is none and when there is one that could not be read.
	 *
	 * Reading never writes - a missing key used to be answered by serializing a default instance to disk, which
	 * turned merely asking for settings into creating them. Because this never writes, collapsing
	 * [StoredValue.Unreadable] into a default is safe here; a caller that goes on to save is making that choice
	 * itself, and one that must not should [read] instead.
	 */
	@Deprecated(
		"Use MetaData#get with MetaDataKey. " +
			"This method will be made private in a future version. " +
			"Note that it is advised to cache the MetaDataKey.",
		ReplaceWith(
			"get(MetaDataKey<T>(key),parent)",
			"de.fatox.meta.assets.MetaData",
			"de.fatox.meta.assets.get",
			"de.fatox.meta.assets.MetaDataKey",
			"com.badlogic.gdx.files.FileHandle",
		)
	)
	operator fun <T : Any> get(key: String, type: KClass<out T>, parent: FileHandle = dataRoot): T =
		(read(key, type, parent, cached = true) as? StoredValue.Present)?.value ?: newInstance(type)

	/**
	 * Returns the stored value, saving [type]'s default under [key] first if nothing is stored there yet.
	 *
	 * The safe form of read-or-initialise. It writes only for [StoredValue.Absent], where there is nothing to lose;
	 * a value that exists but could not be read is answered with a default that is *not* persisted, so the file it
	 * failed to read survives to be read again.
	 */
	fun <T : Any> getOrCreate(key: MetaDataKey<T>, type: KClass<out T>, parent: FileHandle = dataRoot): T =
		when (val stored = read(key, type, parent)) {
			is StoredValue.Present -> stored.value
			StoredValue.Absent -> newInstance(type).also { save(key, it, parent) }
			is StoredValue.Unreadable -> newInstance(type)
		}

	/**
	 * Reads what is stored under [key].
	 *
	 * [cached] answers from this instance's copy when the file has not changed since it was read. Leave it on for
	 * data only this class writes, such as settings. Turn it off for a file someone else also edits - project
	 * metadata under a project root - where a modification time that does not advance, from a restored backup or two
	 * writes inside one filesystem tick, would otherwise pin a stale value for the lifetime of this instance.
	 */
	@Suppress("DEPRECATION")
	fun <T : Any> read(
		key: MetaDataKey<T>,
		type: KClass<out T>,
		parent: FileHandle = dataRoot,
		cached: Boolean = true,
	): StoredValue<T> = read(key.name, type, parent, cached)

	private fun <T : Any> read(
		key: String,
		type: KClass<out T>,
		parent: FileHandle,
		cached: Boolean,
	): StoredValue<T> {
		// Resolve before accessing a file. A missing registration is a programming error, never corruption.
		val format = formats.find<T>(type)
		val handle = getCachedHandle(key, parent)
		val cacheId = cacheId(key, parent)
		// Answered before the cache is consulted, not after: with no file there is no value, whatever the cache says.
		// Ordering it the other way let a cache entry win, because a deleted file reports a modification time of zero
		// and so always looked older - which is how a removed project kept on loading.
		val storedAt = storedAt(handle) ?: run {
			jsonCache.remove(cacheId)
			unreadable.remove(cacheId)
			return StoredValue.Absent
		}

		if (cached && encryption == null) {
			jsonCache.get(cacheId)?.let { entry ->
				// Both sides of this comparison are now the file's own modification time. Comparing it against a
				// wall-clock reading taken when the entry was created made the answer depend on two different clocks.
				if (entry.created == storedAt && type.java.isInstance(entry.obj)) {
					log.trace { "Cache hit: $key" }
					@Suppress("UNCHECKED_CAST")
					return StoredValue.Present(entry.obj as T)
				}
				log.debug { "File timestamp differs from cached value, reloading: $key" }
			}
		}

		// Read and parse are separated because only one of them justifies moving the file, and because they mean
		// different things to the caller. Failing to read says nothing about the contents - a sync client or a
		// scanner holding a lock, a permission blip, a share that dropped - so the file stays put and the answer
		// says so.
		val bytes = try {
			handle.readBytes()
		} catch (failure: RuntimeException) {
			log.error("Could not read $key; leaving the file where it is", failure)
			jsonCache.remove(cacheId)
			unreadable.add(cacheId)
			return StoredValue.Unreadable(failure)
		}

		val plaintext = try {
			if (encryption != null) {
				encryption.open(key, checkNotNull(format).serializer.descriptor.serialName, bytes)
			} else {
				MetaDataEncryption.requirePlaintext(bytes)
				bytes
			}
		} catch (failure: IOException) {
			log.error("Could not open $key, preserving stored bytes", failure)
			jsonCache.remove(cacheId)
			unreadable.add(cacheId)
			return StoredValue.Unreadable(failure)
		}

		return try {
			val text = String(plaintext, Charsets.UTF_8)
			val loaded = if (format != null) format.decode(text, legacySyntax = encryption == null)
			else json.fromJson(type.java, text) ?: throw IllegalStateException("Deserialized to null")
			if (cached && encryption == null) jsonCache.put(cacheId, CacheObj(loaded, storedAt)) else jsonCache.remove(cacheId)
			unreadable.remove(cacheId)
			StoredValue.Present(loaded)
		} catch (failure: RuntimeException) {
			if (encryption != null) {
				// An authenticated but newer schema must survive a rollback. Serializer errors may
				// include plaintext in their messages, so keep the diagnostic free of payload data.
				unreadable.add(cacheId)
				return StoredValue.Unreadable(IOException("Unable to decode authenticated metadata"))
			}
			// A strict reader cannot tell a newer schema from a rejected migration. Keep the
			// original at its key and block autosaves until a compatible reader succeeds.
			if (!allowLegacy) {
				jsonCache.remove(cacheId)
				unreadable.add(cacheId)
				log.error("Could not decode $key, preserving stored bytes", failure)
				return StoredValue.Unreadable(failure)
			}
			// The bytes were read and are not a value of this type: truncated by a kill during a save, damaged on
			// disk, or written by a build whose class shape no longer matches.
			val kept = quarantine(handle, storedAt)
			log.error(
				"Could not read $key as ${type.simpleName}" +
					if (kept != null) "; kept the file as ${kept.name()}" else "; the file could not be set aside",
				failure,
			)
			jsonCache.remove(cacheId)
			// Only once the damaged bytes are safely elsewhere is the path free to write over. If they could not be
			// moved they are still sitting there, and saying "nothing here" invites the next save to destroy them.
			if (kept != null) {
				unreadable.remove(cacheId)
				StoredValue.Absent
			} else {
				unreadable.add(cacheId)
				StoredValue.Unreadable(failure)
			}
		}
	}

	/**
	 * Moves an unreadable file aside instead of replacing it.
	 *
	 * Recovering by writing a fresh instance over it destroyed the only copy of whatever the player had configured,
	 * and left nothing to diagnose from. Keeping it costs a few kilobytes and means a bad save is recoverable by
	 * hand.
	 *
	 * [readAt] is when the failed bytes were read, and nothing is moved unless the file still carries that stamp.
	 */
	private fun quarantine(handle: FileHandle, readAt: Long): FileHandle? {
		val file = resolvedFile(handle)
		if (!file.exists()) return null

		// The bytes that failed to parse and the file sitting here now are only the same thing if nothing replaced it
		// in between. If something did - a sync client, an editor - then what is here is somebody's new file and the
		// damaged bytes are already gone; renaming at that point would move the good copy out of the way.
		if (file.lastModified() != readAt) {
			log.warn { "${file.name} was replaced while it was being read; leaving the new file alone" }
			return null
		}

		var candidate = File(file.parentFile, boundedName(file.name, CORRUPT_SUFFIX))
		var attempt = 0
		while (candidate.exists() && attempt < MAX_QUARANTINE_ATTEMPTS) {
			// Random rather than the next number in a sequence. A counter runs out, and running out here means the
			// damaged file stays at its live path with nowhere to go - where the caller's usual `?: defaults()` save
			// then overwrites the very bytes this exists to keep.
			val unique = java.lang.Long.toHexString(ThreadLocalRandom.current().nextLong())
			candidate = File(file.parentFile, boundedName(file.name, "$CORRUPT_SUFFIX.$unique"))
			attempt++
		}
		if (candidate.exists()) {
			log.warn { "Too many quarantined copies of ${file.name}; leaving the unreadable file in place" }
			return null
		}
		return if (file.renameTo(candidate)) FileHandle(candidate) else null
	}

	private fun <T : Any> newInstance(type: KClass<out T>): T {
		val format = formats.find<T>(type)
		if (format != null) return format.defaults()
		@Suppress("UNCHECKED_CAST")
		return ClassReflection.newInstance(type.java) as T
	}

	// ---- handles --------------------------------------------------------------------------------------------

	@Suppress("DEPRECATION")
	fun getCachedHandle(key: MetaDataKey<*>, parent: FileHandle = dataRoot): FileHandle =
		getCachedHandle(key.name, parent)

	@Deprecated(
		"Use MetaData#getCachedHandle with MetaDataKey. " +
			"This method will be made private in a future version. " +
			"Note that it is advised to cache the MetaDataKey.",
		ReplaceWith(
			"getCachedHandle(MetaDataKey<Any>(key),parent)",
			"de.fatox.meta.assets.MetaData",
			"de.fatox.meta.assets.MetaDataKey",
			"com.badlogic.gdx.files.FileHandle",
		)
	)
	fun getCachedHandle(key: String, parent: FileHandle = dataRoot): FileHandle {
		val cacheId = cacheId(key, parent)
		if (!fileHandleCache.containsKey(cacheId)) {
			var child: FileHandle = parent.child(key)
			if (!child.exists() && usesDefaultRoot && parent.path() == dataRoot.path()) {
				val legacy = Gdx.files.external(GLOBAL_DATA_FOLDER_NAME + key)
				if (legacy.exists()) child = legacy
			}
			fileHandleCache.put(cacheId, child)
		}
		return fileHandleCache.get(cacheId)
	}

	@Suppress("DEPRECATION")
	fun has(key: MetaDataKey<*>, fileHandle: FileHandle = dataRoot): Boolean = has(key.name, fileHandle)

	@Deprecated(
		"Use MetaData#has with MetaDataKey. " +
			"This method will be made private in a future version. " +
			"Note that it is advised to cache the MetaDataKey.",
		ReplaceWith(
			"has(MetaDataKey<Any>(name),fileHandle)",
			"de.fatox.meta.assets.MetaData",
			"de.fatox.meta.assets.MetaDataKey",
			"com.badlogic.gdx.files.FileHandle",
		)
	)
	fun has(name: String, fileHandle: FileHandle = dataRoot): Boolean =
		storedAt(getCachedHandle(name, fileHandle)) != null

	companion object {
		/** Requires registered codecs. Failed decodes preserve the original file and block overwrites. */
		fun strict(root: FileHandle? = null): MetaData = MetaData(root, false, null)

		/**
		 * Use a dedicated directory and a stable, externally managed AES key. Authenticates every
		 * read, rejects plaintext and never caches decoded objects. Back up the key separately.
		 */
		fun encrypted(root: FileHandle, secret: SecretKey): MetaData =
			MetaData(root, false, MetaDataEncryption(secret))

		const val GLOBAL_DATA_FOLDER_NAME: String = ".meta"

		/** Suffix for a file set aside because it could not be read. Never loaded; kept for recovery. */
		const val CORRUPT_SUFFIX: String = ".corrupt"

		private const val SCRATCH_PREFIX = ".meta-save-"
		private const val SCRATCH_SUFFIX = ".tmp"
		private const val MAX_QUARANTINE_ATTEMPTS = 32
		private const val MAX_SCRATCH_ATTEMPTS = 8

		/** Enough to walk any real chain of links, and an exit from one that loops back on itself. */
		private const val MAX_LINK_HOPS = 16

		/** The common limit on one path component; NTFS and most POSIX filesystems both stop here. */
		private const val MAX_NAME_BYTES = 255
	}
}

@Suppress("unused")
@JvmInline
value class MetaDataKey<T : Any>(val name: String)

@Suppress("DEPRECATION")
@Deprecated(
	"Use MetaData#get with MetaDataKey. " +
		"This method will be made private in a future version. " +
		"Note that it is advised to cache the MetaDataKey.",
	ReplaceWith(
		"get(MetaDataKey<T>(key),parent)",
		"de.fatox.meta.MetaData",
		"de.fatox.meta.assets.MetaData.get",
		"de.fatox.meta.assets.MetaDataKey",
		"com.badlogic.gdx.files.FileHandle",
	)
)
inline operator fun <reified T : Any> MetaData.get(key: String, parent: FileHandle = dataRoot): T =
	get(key, T::class, parent)

@Suppress("DEPRECATION")
inline operator fun <reified T : Any> MetaData.get(key: MetaDataKey<T>, parent: FileHandle = dataRoot): T =
	get(key.name, T::class, parent)

/**
 * Reads what is stored under [key], saying which of the three outcomes it is.
 *
 * Replaces the old `load`, which answered `null` for both "nothing stored" and "could not be read" and so let
 * `load(key) ?: defaults().also { save(it) }` overwrite an intact file whenever a read failed. See
 * [MetaData.StoredValue].
 */
inline fun <reified T : Any> MetaData.read(
	key: MetaDataKey<T>,
	target: FileHandle = dataRoot,
	cached: Boolean = true,
): MetaData.StoredValue<T> = read(key, T::class, target, cached)

/** The value if one was read, or `null` for either reason. Only for callers that will not write on `null`. */
val <T : Any> MetaData.StoredValue<T>.valueOrNull: T?
	get() = (this as? MetaData.StoredValue.Present)?.value
