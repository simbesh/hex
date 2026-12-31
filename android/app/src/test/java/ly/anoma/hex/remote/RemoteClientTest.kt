package ly.anoma.hex.remote

import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import ly.anoma.hex.speech.*

class RemoteClientTest {
    private val token = "hexr_" + "a".repeat(64)
    private fun client(server: MockWebServer) = RemoteClient(RemoteEndpoint.parse(server.url("/").toString(), true))
    private fun options(server: MockWebServer, fallback: Boolean) = SpeechOptions(Style.Polished,
        DictationLanguage.English, false, false, remote = RemoteTarget(server.url("/").toString(),
            "test-machine", "Test computer", token, true, fallback))
    private fun failed(problem: RemoteProblem, run: () -> Unit) {
        try { run(); fail("Expected $problem") } catch (error: RemoteFailure) { assertEquals(problem, error.problem) }
    }

    @Test fun `other apps always get on-device speech while Hex keeps its paired target`() {
        MockWebServer().use { server ->
            val paired = options(server, false)
            val local = FakeLocal()
            val speech = RemoteSpeech(local)
            for (place in listOf(DictationPlace.SpeechRequest, DictationPlace.Recognizer)) {
                val options = RemoteSpeech.optionsFor(place, paired)
                assertEquals(paired.copy(remote = null), options)
                speech.decode(shortArrayOf(1), 1, options, 1)
            }
            assertEquals(2, local.decoded)
            assertEquals(0, server.requestCount)
            for (place in listOf(DictationPlace.Keyboard, DictationPlace.Home, DictationPlace.QuickSettings))
                assertSame(paired, RemoteSpeech.optionsFor(place, paired))
        }
    }

    @Test fun `clipboard sends exact UTF8 text with paired authentication`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"copied":true,"notified":true}"""))
            val text = "  Hello 👋\n世界\t "
            client(server).sendClipboard(token, text)
            val request = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("/remote/clipboard", request.path)
            assertEquals("Bearer $token", request.getHeader("Authorization"))
            assertEquals("text/plain; charset=utf-8", request.getHeader("Content-Type"))
            assertEquals(text, request.body.readUtf8())
        }
    }
    @Test fun `clipboard rejects failed receipt and does not retry revoked tokens`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(401))
            failed(RemoteProblem.NotPaired) { client(server).sendClipboard(token, "hello") }
            assertEquals(1, server.requestCount)
            server.enqueue(MockResponse().setBody("{}"))
            failed(RemoteProblem.Response) { client(server).sendClipboard(token, "hello") }
        }
    }
    @Test fun `clipboard refuses oversized and blank payloads before connecting`() {
        MockWebServer().use { server ->
            for (text in listOf(" \n", "a".repeat(40_001), "a\u0000b")) {
                failed(RemoteProblem.Response) { client(server).sendClipboard(token, text) }
            }
            assertEquals(0, server.requestCount)
        }
    }

    @Test fun `pairing matches the desktop protocol and accepts its revocable token`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"token":"$token","machineId":"test-machine","machineLabel":"Test computer"}"""))
            val paired = client(server).pair("ABCD-EFGH-JKLM", "Android-emulated-20261201T120000Z")
            assertEquals(token, paired.token)
            assertEquals("Test computer", paired.name)
            val request = server.takeRequest(1, TimeUnit.SECONDS)!!
            assertEquals("/pair", request.path)
            assertEquals("POST", request.method)
            assertNull(request.getHeader("Authorization"))
            val json = org.json.JSONObject(request.body.readUtf8())
            assertEquals("ABCD-EFGH-JKLM", json.getString("code"))
            assertEquals("Android-emulated-20261201T120000Z", json.getString("label"))
            assertEquals("android", json.getString("platform"))
        }
    }

    @Test fun `finished clip upload reads Carl's progress and preserves server formatting`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "application/x-ndjson")
                .setBody("{\"stage\":\"transcribing\"}\n{\"stage\":\"rewriting\"}\n{\"stage\":\"done\",\"text\":\"keep THIS!\",\"raw\":\"keep this\"}\n"))
            val local = FakeLocal()
            val remote = RemoteSpeech(local)
            val options = options(server, true).withFieldHints(listOf("PrivateTerm"))
            assertFalse(remote.prepare(options))
            val heard = remote.decode(shortArrayOf(-200, 300), 2, options, 1)
            assertTrue(heard.processed)
            assertEquals("keep THIS!", heard.text)
            assertEquals("keep this", heard.raw)
            assertEquals(0, local.prepared)
            assertEquals(0, local.decoded)
            val request = server.takeRequest()!!
            assertEquals("/remote/dictations?progress=1", request.path)
            assertEquals("Bearer $token", request.getHeader("Authorization"))
            assertEquals("Android", request.getHeader("X-Hex-Application"))
            assertFalse(request.headers.toString().contains("PrivateTerm"))
            assertEquals(48L, request.bodySize) // Only the WAV header and the two samples.
            val wav = ByteBuffer.wrap(request.body.readByteArray()).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(16_000, wav.getInt(24))
            assertEquals(4, wav.getInt(40))
            assertEquals(-200, wav.getShort(44).toInt())
            assertEquals(300, wav.getShort(46).toInt())
        }
    }

    @Test fun `a refused request falls back only when allowed`() {
        MockWebServer().use { server ->
            val local = FakeLocal()
            val remote = RemoteSpeech(local)
            server.enqueue(MockResponse().setResponseCode(401))
            failed(RemoteProblem.NotPaired) { remote.decode(shortArrayOf(1), 1, options(server, false), 2) }
            assertEquals(0, local.decoded)
            server.enqueue(MockResponse().setResponseCode(401))
            val result = remote.decode(shortArrayOf(2), 1, options(server, true), 3)
            assertEquals("local result", result.text)
            assertFalse(result.processed)
            assertEquals(1, local.decoded)
            assertEquals(2, local.sample)
        }
    }

    @Test fun `cancelling an upload never invokes the local fallback`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val local = FakeLocal()
            val remote = RemoteSpeech(local)
            val executor = Executors.newSingleThreadExecutor()
            try {
                val options = options(server, true)
                val result = executor.submit<RemoteProblem?> {
                    try { remote.decode(shortArrayOf(1), 1, options, 4); null }
                    catch (error: RemoteFailure) { error.problem }
                }
                assertNotNull(server.takeRequest(3, TimeUnit.SECONDS))
                remote.abort(4)
                assertEquals(RemoteProblem.Cancelled, result.get(3, TimeUnit.SECONDS))
                assertEquals(0, local.decoded)
            } finally { executor.shutdownNow() }
        }
    }

    @Test fun `invalid pairing response and expired codes are failures`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(403))
            failed(RemoteProblem.PairingCode) { client(server).pair("expired", "Android-emulated-20261201T120000Z") }
            server.enqueue(MockResponse().setBody("{}"))
            failed(RemoteProblem.Response) { client(server).pair("code", "Android-emulated-20261201T120000Z") }
        }
    }

    @Test fun `redirects cannot forward pairing secrets to another server`() {
        MockWebServer().use { server -> MockWebServer().use { other ->
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/pair")))
            failed(RemoteProblem.Response) { client(server).pair("one-time-code", "Android-emulated-20261201T120000Z") }
            assertEquals(0, other.requestCount)
        } }
    }

    @Test fun `HTTP is opt in and public destinations are refused before upload`() {
        failed(RemoteProblem.Address) { RemoteEndpoint.parse("http://192.168.1.20:47831") }
        failed(RemoteProblem.Address) {
            RemoteClient(RemoteEndpoint.parse("http://8.8.8.8", true)).pair("secret", "Android-emulated-20261201T120000Z")
        }
        listOf("https://user:pass@example.com", "https://example.com/path", "https://example.com/?token=secret")
            .forEach { failed(RemoteProblem.Address) { RemoteEndpoint.parse(it) } }
        listOf("127.0.0.1", "10.0.2.2", "192.168.1.20", "172.16.1.20", "100.64.1.2", "fd7a:115c:a1e0::1")
            .forEach { assertTrue(it, RemoteEndpoint.privateAddress(InetAddress.getByName(it))) }
        listOf("0.0.0.0", "8.8.8.8", "100.128.0.1", "169.254.169.254", "::", "2001:4860:4860::8888")
            .forEach { assertFalse(it, RemoteEndpoint.privateAddress(InetAddress.getByName(it))) }
    }

    @Test fun `QR format works with Carl's host and our full URL and rejects ambiguous links`() {
        assertEquals("test.example:47831" to "ABCDEF", RemoteEndpoint.pairingLink("hex-dictation://pair?host=test.example:47831&code=ABCDEF"))
        assertEquals("http://192.168.1.20:47831" to "ABCDEF", RemoteEndpoint.pairingLink(
            "hex-dictation://pair?host=http%3A%2F%2F192.168.1.20%3A47831&code=ABCDEF"))
        assertNull(RemoteEndpoint.pairingLink("https://example.com/?host=x&code=x"))
        assertNull(RemoteEndpoint.pairingLink("hex-dictation://pair?host=x&host=y&code=x"))
    }

    @Test fun `paired service settings are read only and authenticated`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"version":"3.5.2","fork":"example/hex","model":"Speech model","language":"en","modelLoaded":true,"mode":"Global","cleanup":false,"transformations":2}"""))
            val info = client(server).serviceInfo(token)
            assertEquals("Speech model", info.model)
            assertTrue(info.modelLoaded)
            assertEquals(2, info.transformations)
            val request = server.takeRequest()!!
            assertEquals("GET", request.method)
            assertEquals("/remote/settings", request.path)
            assertEquals("Bearer $token", request.getHeader("Authorization"))
            assertEquals(0, request.bodySize)
            server.enqueue(MockResponse().setResponseCode(404))
            failed(RemoteProblem.Unsupported) { client(server).serviceInfo(token) }
            server.enqueue(MockResponse().setResponseCode(401))
            failed(RemoteProblem.NotPaired) { client(server).serviceInfo(token) }
            server.enqueue(MockResponse().setBody("{}"))
            failed(RemoteProblem.Response) { client(server).serviceInfo(token) }
        }
    }

    private class FakeLocal : Recognizer {
        var prepared = 0
        var decoded = 0
        var sample = 0
        override fun prepare(options: SpeechOptions): Boolean { prepared++; return true }
        override fun decode(pcm: ShortArray, count: Int, options: SpeechOptions, job: Long): Heard {
            decoded++; sample = pcm[0].toInt(); return Heard("local result")
        }
    }
}
