package motosync.security

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

private class MemoryStorage : RideHistoryStorage<Long> {
    var primary = listOf(4L, 2L)
    var legacy = listOf(4L, 3L, 2L)
    var failRead = false
    var failCleanup = false
    var failReplace = false

    override fun read(): List<Long> {
        if (failRead) throw IOException("synthetic read error")
        return primary
    }

    override fun purgeLegacyCopies() {
        if (failCleanup) throw IOException("synthetic cleanup error")
        legacy = emptyList()
    }

    override fun replace(rides: List<Long>) {
        if (failReplace) throw IOException("synthetic replace error")
        primary = rides
    }
}

private class FileStorage(path: Path) : RideHistoryStorage<Long> {
    private val primary = AtomicRideFile(path)
    override fun read(): List<Long> = primary.read().orEmpty().lines().filter(String::isNotEmpty).map(String::toLong)
    override fun purgeLegacyCopies() = primary.purgeTemporary()
    override fun replace(rides: List<Long>) = primary.replace(rides.joinToString("\n"))
}

fun main(args: Array<String>) {
    require(args.size == 1)
    val directory = Files.createTempDirectory(Path.of(args[0]), "privacy-test-")
    var cases = 0
    fun scenario(name: String, run: () -> Unit) {
        try {
            run()
            cases++
        } catch (error: Exception) {
            throw IllegalStateException("Privacy scenario failed: $name", error)
        }
    }

    try {
        scenario("duplicate cleanup and retry across restart") {
            val storage = MemoryStorage()
            storage.failCleanup = true
            val store = RideHistory(storage, 200) { it }
            check(store.initialize() == RideHistoryResult.StorageFailure)
            check(store.rides == listOf(4L, 2L) && storage.legacy.contains(3))
            check(store.delete(4) == RideHistoryResult.StorageFailure)
            check(store.rides == storage.primary)

            storage.failCleanup = false
            val restart = RideHistory(storage, 200) { it }
            check(restart.initialize() == RideHistoryResult.Applied)
            check(restart.rides == listOf(4L, 2L) && storage.legacy.isEmpty())
            check(restart.delete(4) == RideHistoryResult.Applied)
            storage.legacy = listOf(4L, 3L)
            val secondRestart = RideHistory(storage, 200) { it }
            check(secondRestart.initialize() == RideHistoryResult.Applied)
            check(secondRestart.rides == listOf(2L) && storage.legacy.isEmpty())
        }

        scenario("missing primary never imports an ambiguous legacy-only copy") {
            val storage = MemoryStorage().apply { primary = emptyList() }
            val store = RideHistory(storage, 200) { it }
            check(store.initialize() == RideHistoryResult.Applied)
            check(store.rides.isEmpty() && storage.legacy.isEmpty())
        }

        scenario("failed write and failed clear preserve accepted state") {
            val storage = MemoryStorage()
            val store = RideHistory(storage, 200) { it }
            check(store.initialize() == RideHistoryResult.Applied)
            storage.failReplace = true
            check(store.delete(4) == RideHistoryResult.StorageFailure)
            check(store.clear() == RideHistoryResult.StorageFailure)
            check(store.add(5) == RideHistoryResult.StorageFailure)
            check(store.rides == listOf(4L, 2L) && storage.primary == store.rides)
            storage.failReplace = false
            check(store.clear() == RideHistoryResult.Applied && store.rides.isEmpty())
        }

        scenario("failed read does not overwrite and confirmed clear can recover") {
            val storage = MemoryStorage().apply { failRead = true }
            val store = RideHistory(storage, 200) { it }
            check(store.initialize() == RideHistoryResult.StorageFailure)
            check(store.add(5) == RideHistoryResult.StorageFailure)
            check(storage.primary == listOf(4L, 2L))
            check(store.clear() == RideHistoryResult.Applied && storage.primary.isEmpty())
            check(store.add(5) == RideHistoryResult.Applied && store.rides == listOf(5L))
        }

        scenario("deduplication and existing history limit") {
            val storage = MemoryStorage().apply { primary = listOf(4, 4, 2) }
            val store = RideHistory(storage, 2) { it }
            check(store.delete(4) == RideHistoryResult.Applied && store.rides == listOf(2L))
            check(store.add(6) == RideHistoryResult.Applied)
            check(store.add(7) == RideHistoryResult.Applied)
            check(store.add(6) == RideHistoryResult.Applied)
            check(store.rides == listOf(6L, 7L))
        }

        scenario("JVM file deletion, restart and interrupted-write cleanup") {
            val target = directory.resolve("rides.json")
            val temporary = directory.resolve("rides.json.tmp")
            val store = RideHistory(FileStorage(target), 200) { it }
            check(store.add(2) == RideHistoryResult.Applied)
            check(store.add(4) == RideHistoryResult.Applied)
            check(store.delete(4) == RideHistoryResult.Applied)
            Files.writeString(temporary, "4\n2")
            val restart = RideHistory(FileStorage(target), 200) { it }
            check(restart.initialize() == RideHistoryResult.Applied)
            check(restart.rides == listOf(2L) && !Files.exists(temporary))
            check(restart.clear() == RideHistoryResult.Applied)
            val reopened = RideHistory(FileStorage(target), 200) { it }
            check(reopened.initialize() == RideHistoryResult.Applied)
            check(reopened.rides.isEmpty() && Files.size(target) == 0L)
        }

        scenario("failed temporary cleanup or atomic replacement is reported") {
            val target = directory.resolve("failure.json")
            val temporary = directory.resolve("failure.json.tmp")
            Files.createDirectory(temporary)
            Files.writeString(temporary.resolve("fixture"), "fixture")
            val store = RideHistory(FileStorage(target), 200) { it }
            check(store.clear() == RideHistoryResult.StorageFailure && !Files.exists(target))
            Files.delete(temporary.resolve("fixture"))
            Files.delete(temporary)
            Files.createDirectory(target)
            check(store.clear() == RideHistoryResult.StorageFailure)
            check(Files.isDirectory(target) && !Files.exists(temporary))
        }

        scenario("accepted and rejected diagnostics retain only metadata") {
            val diagnostics = BleDiagnostics()
            val street = "Private fixture road 12.34,56.78".encodeToByteArray()
            val malformed = byteArrayOf(0x65)
            diagnostics.record(BlePayloadKind.Street, DiagnosticDirection.Outbound, street.size)
            diagnostics.record(BlePayloadKind.Fuel, DiagnosticDirection.Inbound, malformed.size,
                BlePayloadValidation.validate(BlePayloadKind.Fuel, malformed))
            val output = diagnostics.summary()
            check(output == "Fuel Inbound | 1 B | rejected (InvalidLength)\n" +
                "Street Outbound | ${street.size} B | accepted")
            check("Private fixture" !in output && "12.34" !in output && street.toHexString() !in output)
            check(diagnostics.acceptedCount == 1 && diagnostics.rejectedCount == 1)
        }

        scenario("diagnostics retain eight events and saturate both counters") {
            val diagnostics = BleDiagnostics()
            diagnostics.record(BlePayloadKind.Street, DiagnosticDirection.Outbound, 20)
            repeat(BleDiagnostics.MAX_COUNT + 1) {
                diagnostics.record(BlePayloadKind.Navigation, DiagnosticDirection.Outbound, 3)
                diagnostics.record(BlePayloadKind.Battery, DiagnosticDirection.Inbound, 0,
                    BlePayloadError.InvalidLength)
            }
            check(diagnostics.summary().lines().size == BleDiagnostics.MAX_EVENTS)
            check("Street" !in diagnostics.summary())
            check(diagnostics.acceptedCount == BleDiagnostics.MAX_COUNT)
            check(diagnostics.rejectedCount == BleDiagnostics.MAX_COUNT)
        }
    } finally {
        check(directory.toFile().deleteRecursively())
    }
    println("Android privacy host scenarios: $cases")
}
