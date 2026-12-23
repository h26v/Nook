package vn.ltdd.nook.server

import kotlinx.serialization.Serializable
import org.slf4j.LoggerFactory
import java.io.File

/** What `tools/publish-release.sh` writes to `latest.json`. */
@Serializable
internal data class ReleaseManifest(val versionCode: Int, val versionName: String, val file: String, val sha256: String)

/**
 * The newest Android app, for its built-in updater. The files are put into [directory] by hand (see README,
 * "Publishing an app update") and read on every request, so publishing needs no restart.
 */
class Releases(directory: String) {
    private val root = File(directory).absoluteFile

    /** Null until something is published. A broken manifest counts as nothing: the app then stays as it is. */
    fun latest(): Pair<AppReleaseDto, File>? {
        val manifest = File(root, MANIFEST).takeIf { it.isFile } ?: return null
        return runCatching {
            val release = NookJson.decodeFromString(ReleaseManifest.serializer(), manifest.readText())
            require(FILE_NAME.matches(release.file)) { "bad file name" }
            val apk = File(root, release.file)
            require(apk.isFile) { "${release.file} is missing" }
            AppReleaseDto(release.versionCode, release.versionName, "/app/releases/${release.file}", release.sha256, apk.length()) to apk
        }.onFailure { log.warn("Ignoring {}: {}", MANIFEST, it.message) }.getOrNull()
    }

    private companion object {
        const val MANIFEST = "latest.json"
        val FILE_NAME = Regex("[A-Za-z0-9._-]+\\.apk")
        val log = LoggerFactory.getLogger(Releases::class.java)
    }
}
