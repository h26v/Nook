package vn.ltdd.nook.server

import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpStatusCode
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class ReleasesTest {
    private val directory: File = Files.createTempDirectory("nook-releases").toFile()
    private val config = testConfig().copy(releaseDir = directory.path)

    private fun publish(code: Int, file: String = "nook-$code.apk", bytes: ByteArray? = byteArrayOf(1, 2, 3)) {
        if (bytes != null) File(directory, file).writeBytes(bytes)
        File(directory, "latest.json").writeText("""{"versionCode":$code,"versionName":"0.$code.0","file":"$file","sha256":"abc"}""")
    }

    @Test
    fun `nothing is offered before the first release`() = apiTest(config) { client ->
        assertEquals(HttpStatusCode.NoContent, client.get("/app/latest").status)
        assertEquals(HttpStatusCode.NotFound, client.get("/app/releases/nook-1.apk").status)
    }

    @Test
    fun `the newest release can be read and downloaded without signing in`() = apiTest(config) { client ->
        publish(2)
        val release: AppReleaseDto = client.get("/app/latest").body()
        assertEquals(AppReleaseDto(2, "0.2.0", "/app/releases/nook-2.apk", "abc", 3), release)
        val apk = client.get(release.path)
        assertEquals("application/vnd.android.package-archive", apk.headers["Content-Type"])
        assertContentEquals(byteArrayOf(1, 2, 3), apk.bodyAsBytes())
    }

    @Test
    fun `publishing again needs no restart`() = apiTest(config) { client ->
        publish(2)
        client.get("/app/latest")
        publish(3)
        assertEquals(3, client.get("/app/latest").body<AppReleaseDto>().versionCode)
        assertEquals(HttpStatusCode.NotFound, client.get("/app/releases/nook-2.apk").status, "only the newest one is served")
    }

    @Test
    fun `a broken release is not offered`() = apiTest(config) { client ->
        publish(4, bytes = null)
        assertEquals(HttpStatusCode.NoContent, client.get("/app/latest").status, "the file is missing")
        publish(4, file = "../secret.apk", bytes = null)
        assertEquals(HttpStatusCode.NoContent, client.get("/app/latest").status, "the path leaves the folder")
        File(directory, "latest.json").writeText("{")
        assertEquals(HttpStatusCode.NoContent, client.get("/app/latest").status, "not JSON")
    }
}
