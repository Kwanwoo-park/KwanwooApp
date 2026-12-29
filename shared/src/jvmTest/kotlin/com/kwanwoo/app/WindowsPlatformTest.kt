package com.kwanwoo.app

import com.kwanwoo.app.core.storage.WindowsDraftStore
import com.kwanwoo.app.core.storage.editorDraftKey
import com.kwanwoo.app.data.AuthTokens
import com.kwanwoo.app.data.PendingText
import com.kwanwoo.app.data.VaultTokenStore
import com.kwanwoo.app.data.WindowsOAuthProtocol
import com.kwanwoo.app.data.WindowsVault
import com.kwanwoo.app.data.isOAuthCallback
import com.kwanwoo.app.data.parseOAuthCallback
import com.kwanwoo.app.feature.chat.CallEvent
import com.kwanwoo.app.feature.chat.WindowsCallMedia
import com.kwanwoo.app.ui.saveDownload
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg.HKEY_CURRENT_USER
import dev.onvoid.webrtc.media.audio.HeadlessAudioDeviceModule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WindowsPlatformTest {
    private val windows = System.getProperty("os.name").startsWith("Windows")

    private fun inTestDirectory(block: (Path) -> Unit) {
        val directory = Files.createTempDirectory("kwanwoo-test-")
        try {
            block(directory)
        } finally {
            Files.list(directory).use { files -> files.forEach { Files.delete(it) } }
            Files.delete(directory)
        }
    }

    @Test
    fun sessionAndOutboxSurviveRestartAndAreRemovedOnLogout() {
        if (!windows) return
        inTestDirectory { directory ->
            val file = directory.resolve("session.dat")
            fun open() = VaultTokenStore(WindowsVault(file).vault)
            val tokens = AuthTokens("example-access-token", "example-refresh-token")
            val store = open()
            assertFalse(store.hasSession())
            store.save(tokens)
            store.offline.select(42)
            val row = PendingText("id", "room", "private test message")
            store.offline.enqueue(row)
            val raw = Files.readAllBytes(file).decodeToString()
            assertFalse(tokens.refreshToken in raw || tokens.accessToken in raw || row.message in raw)
            val restored = open()
            assertEquals(tokens.refreshToken, restored.refreshToken())
            assertEquals(listOf(row), restored.offline.outbox)
            restored.save(AuthTokens("rotated", "updated"))
            assertEquals("updated", open().refreshToken())
            restored.clear()
            assertFalse(open().hasSession())
            assertTrue(open().offline.outbox.isEmpty())
            Files.write(file, ByteArray(10))
            assertFalse(open().hasSession())
        }
    }

    @Test
    fun draftRemovalIsScopedToItsOwner() {
        if (!windows) return
        inTestDirectory { directory ->
            val store = WindowsDraftStore(directory)
            val first = editorDraftKey(1, "chat:first")
            val second = editorDraftKey(10, "chat:second")
            store.write(first, "초안 1")
            store.write(second, "초안 2")
            store.clearMember(1)
            val reopened = WindowsDraftStore(directory)
            assertNull(reopened.read(first))
            assertEquals("초안 2", reopened.read(second))
            assertEquals(2, reopened.keys("editor.10.").size)
        }
    }

    @Test
    fun callbackUsesOnlyTheRegisteredEndpoint() {
        val url = "kwanwooapp://oauth/callback?code=one%20use"
        assertTrue(isOAuthCallback(url))
        assertEquals("one use", parseOAuthCallback(url)?.code)
        for (invalid in listOf("https://oauth/callback", "kwanwooapp://other/callback",
            "kwanwooapp://user@oauth/callback", "kwanwooapp://oauth:443/callback",
            "kwanwooapp://oauth/callback/extra", "kwanwooapp://oauth/callback#code=fake", "bad url")) {
            assertFalse(isOAuthCallback(invalid))
        }
    }

    @Test
    fun protocolAcceptsOnlyPendingLoginAndRemovesItsOwnKey() {
        if (!windows) return
        val key = "Software\\KwanwooTest-" + UUID.randomUUID()
        val url = "kwanwooapp://oauth/callback?code=test"
        WindowsOAuthProtocol(key).use { protocol ->
            protocol.register()
            val id = Advapi32Util.registryGetStringValue(HKEY_CURRENT_USER, key, "Request")
            val launcher = WindowsOAuthProtocol(key)
            launcher.deliver("previous-attempt", url)
            launcher.deliver(id, "kwanwooapp://oauth/invalid")
            assertNull(protocol.response())
            launcher.deliver(id, url)
            assertEquals(url, protocol.response())
        }
        assertFalse(Advapi32Util.registryKeyExists(HKEY_CURRENT_USER, key))
    }

    @Test
    fun interruptedTransferPreservesPreviousFile() = inTestDirectory { directory ->
        val file = directory.resolve("test.txt").toFile()
        file.writeText("previous")
        runBlocking {
            assertFailsWith<IOException> {
                file.saveDownload { it.writeText("partial"); throw IOException() }
            }
            assertEquals("previous", file.readText())
            file.saveDownload { it.writeText("complete") }
            assertEquals("complete", file.readText())
        }
    }

    @Test
    fun connectLocalAudioWithoutMicrophoneOrServer() {
        if (!windows) return
        val left = WindowsCallMedia { HeadlessAudioDeviceModule() }
        val right = WindowsCallMedia { HeadlessAudioDeviceModule() }
        val connected = CompletableDeferred<Unit>()
        suspend fun WindowsCallMedia.completeSdp(peer: String): String {
            while (true) {
                localSdp(peer, true)?.let { return it }
                delay(50)
            }
        }
        runBlocking {
            try {
                withTimeout(25_000) {
                    left.prepare(false, false, emptyList(), listenOnly = true) {
                        if (it is CallEvent.Connection && it.connected) connected.complete(Unit)
                    }
                    right.prepare(false, true, emptyList(), listenOnly = false) {}
                    val offer = left.offer("right", false)
                    assertTrue(left.listenOnly)
                    assertTrue("m=audio" in offer && "a=recvonly" in offer)
                    assertFalse("m=video" in offer || "a=sendrecv" in offer)
                    right.answer("left", left.completeSdp("right"))
                    left.receiveAnswer("right", right.completeSdp("left"))
                    connected.await()
                    right.microphone(false)
                    assertFalse(right.supportsSpeakerSwitch)
                    assertFalse(right.speaker(false))
                }
            } finally {
                right.close()
                left.close()
            }
        }
    }
}
