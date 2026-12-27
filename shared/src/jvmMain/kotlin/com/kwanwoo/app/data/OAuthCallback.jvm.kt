package com.kwanwoo.app.data

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.kwanwoo.app.core.network.safeHttpLink
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.Crypt32Util
import com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.awt.Frame
import java.net.URI
import java.nio.file.Path
import java.util.UUID

private const val PROTOCOL = "Software\\Classes\\kwanwooapp"
private const val OWNER = "URL:KwanwooApp OAuth"
private const val CALLBACK = "kwanwooapp://oauth/callback"

private fun launcher(): String {
    System.getProperty("jpackage.app-path")?.let { return "\"$it\"" }
    // Gradle's run task launches the JVM directly.
    val java = Path.of(System.getProperty("java.home"), "bin", "javaw.exe")
    val classpath = System.getProperty("java.class.path")
    return "\"$java\" -cp \"$classpath\" com.kwanwoo.app.MainKt"
}

internal fun isOAuthCallback(url: String): Boolean = runCatching {
    val uri = URI(url)
    uri.scheme == "kwanwooapp" && uri.rawAuthority == "oauth" &&
        uri.rawPath == "/callback" && uri.rawFragment == null
}.getOrDefault(false)

// Windows starts a second process for the URL. Only a pending sign-in can
// receive its response, via a short-lived, per-user registry value.
internal class WindowsOAuthProtocol(private val key: String = PROTOCOL) : AutoCloseable {
    private val commandKey = "$key\\shell\\open\\command"
    private val requestId = UUID.randomUUID().toString()

    fun register() {
        if (Advapi32Util.registryKeyExists(HKEY_CURRENT_USER, key)) {
            check(Advapi32Util.registryGetStringValue(HKEY_CURRENT_USER, key) == OWNER)
        }
        Advapi32Util.registryCreateKey(HKEY_CURRENT_USER, commandKey)
        Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, key, "", OWNER)
        Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, key, "Request", requestId)
        Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, key, "URL Protocol", "")
        Advapi32Util.registrySetStringValue(HKEY_CURRENT_USER, commandKey, "", "${launcher()} --oauth $requestId \"%1\"")
    }

    private fun active(id: String): Boolean =
        Advapi32Util.registryValueExists(HKEY_CURRENT_USER, key, "Request") &&
            Advapi32Util.registryGetStringValue(HKEY_CURRENT_USER, key, "Request") == id

    fun deliver(id: String, url: String) {
        if (!isOAuthCallback(url) || !active(id)) return
        val response = Crypt32Util.cryptProtectData(url.encodeToByteArray())
        Advapi32Util.registrySetBinaryValue(HKEY_CURRENT_USER, key, id, response)
    }

    fun response(): String? {
        check(active(requestId))
        if (!Advapi32Util.registryValueExists(HKEY_CURRENT_USER, key, requestId)) return null
        val bytes = Advapi32Util.registryGetBinaryValue(HKEY_CURRENT_USER, key, requestId)
        return Crypt32Util.cryptUnprotectData(bytes).decodeToString().also { check(isOAuthCallback(it)) }
    }

    override fun close() {
        if (!active(requestId)) return
        for (path in listOf(commandKey, "$key\\shell\\open", "$key\\shell", key)) {
            Advapi32Util.registryDeleteKey(HKEY_CURRENT_USER, path)
        }
    }
}

fun forwardWindowsOAuthCallback(args: Array<String>) {
    if (args.size == 3 && args[0] == "--oauth") {
        runCatching { WindowsOAuthProtocol().deliver(args[1], args[2]) }
    }
}

@Composable
actual fun rememberUrlOpener(): (String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(scope) { WindowsUrlOpener(scope) }
}

internal class WindowsUrlOpener(private val scope: CoroutineScope) : (String) -> Unit {
    private var pending: Job? = null

    override fun invoke(url: String) {
        val link = safeHttpLink(url) ?: return
        val oauth = link.removePrefix(KwanwooApi.BASE_URL + "/api/mobile/auth/oauth/")
        if (oauth != "google" && oauth != "naver") {
            runCatching { Desktop.getDesktop().browse(URI(link)) }
            return
        }
        pending?.cancel()
        pending = scope.launch {
            val protocol = WindowsOAuthProtocol()
            try {
                protocol.register()
                Desktop.getDesktop().browse(URI(link))
                repeat(600) {
                    delay(500)
                    protocol.response()?.let {
                        Frame.getFrames().firstOrNull { frame -> frame.isVisible }?.apply {
                            extendedState = extendedState and Frame.ICONIFIED.inv()
                            toFront()
                        }
                        handleOAuthCallback(it)
                        return@launch
                    }
                }
                handleOAuthCallback(CALLBACK)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                handleOAuthCallback(CALLBACK)
            } finally {
                runCatching { protocol.close() }
            }
        }
    }
}
