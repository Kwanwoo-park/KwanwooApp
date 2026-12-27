package com.kwanwoo.app.data

import com.kwanwoo.app.core.network.serverStorage
import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.Win32Exception
import kotlinx.serialization.json.Json
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal val windowsDirectory: Path by lazy {
    Path.of(System.getenv("LOCALAPPDATA"), serverStorage("KwanwooApp"))
}

// Keep Windows-invalid characters in draft keys (e.g. "chat:") out of file names.
internal class WindowsVault(private val file: Path) {
    private var values = load()
    val vault = SecureVault(::get, { key, value -> put(key, value); true }, { put(it, null) }, ::update)

    private fun load(): Map<String, String> {
        if (!Files.isRegularFile(file)) return emptyMap()
        return try {
            val bytes = Crypt32Util.cryptUnprotectData(Files.readAllBytes(file))
            Json.decodeFromString<Map<String, String>>(bytes.decodeToString())
        } catch (_: Win32Exception) {
            emptyMap() // Different Windows profile or a damaged file.
        } catch (_: IllegalArgumentException) {
            emptyMap()
        }
    }

    @Synchronized fun get(key: String) = values[key]
    @Synchronized fun keys(prefix: String) = values.keys.filter { it.startsWith(prefix) }

    fun put(key: String, value: String?) = update(mapOf(key to value))

    @Synchronized
    fun update(changes: Map<String, String?>) {
        if (changes.all { (key, value) -> values[key] == value }) return
        val updated = values.toMutableMap()
        for ((key, value) in changes) {
            if (value == null) updated.remove(key) else updated[key] = value
        }
        if (updated.isEmpty()) {
            Files.deleteIfExists(file)
        } else {
            val bytes = Crypt32Util.cryptProtectData(Json.encodeToString(updated).encodeToByteArray())
            Files.createDirectories(file.parent)
            val temp = Files.createTempFile(file.parent, "vault", ".tmp")
            try {
                Files.write(temp, bytes)
                Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
            } finally {
                Files.deleteIfExists(temp)
            }
        }
        values = updated
    }
}
