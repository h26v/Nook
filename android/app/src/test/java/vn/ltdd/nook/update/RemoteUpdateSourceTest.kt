package vn.ltdd.nook.update

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class RemoteUpdateSourceTest {
    @get:Rule val folder = TemporaryFolder()
    private val server = MockWebServer()
    private val source by lazy { RemoteUpdateSource(server.url("/").toString(), OkHttpClient()) }
    private val update = AppUpdate(3, "0.3.0", "/app/releases/nook-3.apk", "abc", 4)

    @Before fun setUp() = server.start()
    @After fun tearDown() = server.close()

    private fun answer(code: Int, body: String = "") = server.enqueue(MockResponse.Builder().code(code).body(body).build())

    @Test
    fun `reads the newest version`() = runBlocking {
        answer(200, """{"versionCode":3,"versionName":"0.3.0","path":"/app/releases/nook-3.apk","sha256":"abc","sizeBytes":4,"later":true}""")
        assertEquals(update, source.latest())
        assertEquals("/app/latest", server.takeRequest().url.encodedPath)
    }

    @Test
    fun `nothing published and older servers mean no update`() = runBlocking {
        answer(204)
        assertNull(source.latest())
        answer(404, """{"error":"not_found"}""")
        assertNull(source.latest())
    }

    @Test
    fun `a server error is not the same as no update`() {
        answer(502)
        assertThrows(IOException::class.java) { runBlocking { source.latest() } }
    }

    @Test
    fun `downloads the file and reports progress`() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(byteArrayOf(1, 2, 3, 4))).build())
        val target = File(folder.root, "a.apk")
        val progress = mutableListOf<Float>()
        source.download(update, target) { progress += it }
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), target.readBytes())
        assertEquals(1f, progress.last())
    }

    @Test
    fun `stops when the file is larger than announced`() {
        server.enqueue(MockResponse.Builder().body(Buffer().write(ByteArray(100))).build())
        assertThrows(IOException::class.java) { runBlocking { source.download(update, File(folder.root, "a.apk")) {} } }
    }
}
