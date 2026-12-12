package motosync.security

import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption

interface RideHistoryStorage<T> {
    /** Throw IOException for unreadable or malformed history. */
    fun read(): List<T>
    /** Remove obsolete app-managed copies, or throw IOException. Safe to retry. */
    fun purgeLegacyCopies()
    /** Replace the complete list atomically, or throw IOException. */
    fun replace(rides: List<T>)
}

enum class RideHistoryResult { Applied, StorageFailure }

/** Single-owner local history. Obsolete stores are never migration inputs. */
class RideHistory<T>(
    private val storage: RideHistoryStorage<T>,
    private val limit: Int,
    private val rideId: (T) -> Long,
) {
    init {
        require(limit > 0)
    }

    private var loaded = false
    private var snapshot: List<T> = emptyList()

    val rides: List<T> get() = snapshot.toList()

    fun initialize(): RideHistoryResult = attempt {
        loadOnce()
        storage.purgeLegacyCopies()
    }

    fun add(ride: T): RideHistoryResult = attempt {
        loadOnce()
        update((listOf(ride) + snapshot.filterNot { rideId(it) == rideId(ride) }).take(limit))
    }

    fun delete(id: Long): RideHistoryResult = attempt {
        loadOnce()
        update(snapshot.filterNot { rideId(it) == id })
    }

    /** Explicit clear can replace a corrupt authoritative file with an empty list. */
    fun clear(): RideHistoryResult = attempt { update(emptyList()) }

    private fun loadOnce() {
        if (!loaded) {
            snapshot = storage.read().toList()
            loaded = true
        }
    }

    private fun update(replacement: List<T>) {
        storage.purgeLegacyCopies()
        storage.replace(replacement)
        snapshot = replacement
        loaded = true
    }

    private inline fun attempt(action: () -> Unit): RideHistoryResult = try {
        action()
        RideHistoryResult.Applied
    } catch (_: IOException) {
        RideHistoryResult.StorageFailure
    }
}

/** Same-directory staging file. An interrupted write is never a history source. */
class AtomicRideFile(private val file: Path) {
    private val temporary = file.resolveSibling("${file.fileName}.tmp")

    fun read(): String? = try {
        String(Files.readAllBytes(file), Charsets.UTF_8)
    } catch (_: NoSuchFileException) {
        null
    }

    fun purgeTemporary() {
        Files.deleteIfExists(temporary)
    }

    fun replace(contents: String) {
        try {
            Files.createFile(temporary)
            FileOutputStream(temporary.toFile()).use { stream ->
                stream.write(contents.toByteArray(Charsets.UTF_8))
                stream.fd.sync()
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: IOException) {
            try {
                purgeTemporary()
            } catch (cleanup: IOException) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }
}
