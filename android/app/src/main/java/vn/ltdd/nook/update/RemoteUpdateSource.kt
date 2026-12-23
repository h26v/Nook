package vn.ltdd.nook.update

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import vn.ltdd.nook.data.remote.ApiJson
import java.io.File
import java.io.IOException

/** `GET /app/latest` on the Nook server. Needs no account, so a signed-out app can update as well. */
class RemoteUpdateSource(baseUrl: String, private val http: OkHttpClient) : UpdateSource {
    private val base = baseUrl.trimEnd('/')

    override suspend fun latest(): AppUpdate? = get("/app/latest").use { res ->
        // 204: nothing published. 404: a server from before this feature.
        if (res.code == 204 || res.code == 404) return null
        if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
        ApiJson.decodeFromString(AppUpdate.serializer(), res.body.string())
    }

    override suspend fun download(update: AppUpdate, target: File, onProgress: (Float) -> Unit) = get(update.path).use { res ->
        if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
        val total = update.sizeBytes.coerceAtLeast(1)
        var done = 0L
        var shown = 0
        target.outputStream().use { output ->
            res.body.byteStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    done += n
                    if (done > total) throw IOException("larger than announced")
                    output.write(buffer, 0, n)
                    val percent = (done * 100 / total).toInt()
                    if (percent > shown) {
                        shown = percent
                        onProgress(percent / 100f)
                    }
                }
            }
        }
    }

    private fun get(path: String): Response = http.newCall(Request.Builder().url(base + path).build()).execute()
}
