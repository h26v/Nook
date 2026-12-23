package vn.ltdd.nook.server

import io.minio.BucketExistsArgs
import io.minio.GetPresignedObjectUrlArgs
import io.minio.MakeBucketArgs
import io.minio.MinioClient
import io.minio.RemoveObjectArgs
import io.minio.SetBucketPolicyArgs
import io.minio.Http
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory

/** A place the phone can PUT a file to, and the URL the file is readable at afterwards. */
data class UploadTarget(val uploadUrl: String, val fileUrl: String)

interface FileStorage {
    /** @param baseUrl origin the client used to reach this server (used by local storage). */
    fun createUpload(owner: UUID, fileName: String, mimeType: String, baseUrl: String): UploadTarget

    /** Deletes the file at [fileUrl] if [owner] uploaded it to this storage; anything else is left alone. */
    suspend fun delete(owner: UUID, fileUrl: String)
}

/**
 * The key inside [fileUrl] if [owner] uploaded that file. The URL comes from a message, so it can say anything:
 * without this check, recalling a message could delete somebody else's file.
 */
internal fun ownedKey(owner: UUID, fileUrl: String): String? =
    Regex("(?:^|/)(u/$owner/[0-9a-f-]{36}/[A-Za-z0-9._-]+)$").find(fileUrl)?.groupValues?.get(1)

/** Object keys look like `u/<owner>/<random>/<file name>`: unguessable, and the name stays readable. */
internal fun objectKey(owner: UUID, fileName: String): String {
    val safe = fileName.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[^A-Za-z0-9._-]"), "_")
        .take(80)
        .ifEmpty { "file" }
    return "u/$owner/${UUID.randomUUID()}/$safe"
}

/**
 * Stores files on disk. Upload URLs carry an HMAC signature with an expiry, so only clients that asked
 * `/uploads` can write; reading is public by unguessable key, like the S3 bucket.
 */
class LocalFileStorage(directory: String, secret: String, private val now: () -> Long = System::currentTimeMillis) : FileStorage {
    val root: File = File(directory).absoluteFile.also { it.mkdirs() }
    private val key = SecretKeySpec(secret.toByteArray(), "HmacSHA256")

    override fun createUpload(owner: UUID, fileName: String, mimeType: String, baseUrl: String): UploadTarget {
        val objectKey = objectKey(owner, fileName)
        val expires = now() + TimeUnit.MINUTES.toMillis(15)
        val fileUrl = "$baseUrl/files/$objectKey"
        return UploadTarget("$fileUrl?expires=$expires&sig=${sign(objectKey, expires)}", fileUrl)
    }

    override suspend fun delete(owner: UUID, fileUrl: String) {
        val file = ownedKey(owner, fileUrl)?.let(::fileFor) ?: return
        withContext(Dispatchers.IO) { if (file.delete()) file.parentFile.delete() }
    }

    fun sign(objectKey: String, expires: Long): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(key) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal("$objectKey:$expires".toByteArray()))
    }

    fun verify(objectKey: String, expires: Long, sig: String): Boolean =
        expires >= now() && java.security.MessageDigest.isEqual(sign(objectKey, expires).toByteArray(), sig.toByteArray())

    /** Resolves a key to a file, refusing anything that escapes [root] (e.g. `..`). */
    fun fileFor(objectKey: String): File? {
        val file = File(root, objectKey).canonicalFile
        return file.takeIf { it.path.startsWith(root.canonicalPath + File.separator) }
    }
}

/** MinIO / S3: the phone uploads straight to the bucket with a presigned PUT URL. */
class S3FileStorage(private val config: StorageConfig.S3) : FileStorage {
    // Presigned URLs embed the host in the signature, so they are signed against the public endpoint.
    private val presigner = MinioClient.builder()
        .endpoint(config.publicEndpoint)
        .region(config.region)
        .credentials(config.accessKey, config.secretKey)
        .build()

    private val admin = MinioClient.builder()
        .endpoint(config.endpoint)
        .region(config.region)
        .credentials(config.accessKey, config.secretKey)
        .build()

    init {
        if (!admin.bucketExists(BucketExistsArgs.builder().bucket(config.bucket).build())) {
            admin.makeBucket(MakeBucketArgs.builder().bucket(config.bucket).build())
        }
        // Anyone with an (unguessable) object URL may read it, so Coil and ExoPlayer can load files directly.
        val policy = """
            {"Version":"2012-10-17","Statement":[{"Effect":"Allow","Principal":{"AWS":["*"]},
            "Action":["s3:GetObject"],"Resource":["arn:aws:s3:::${config.bucket}/*"]}]}
        """.trimIndent()
        admin.setBucketPolicy(SetBucketPolicyArgs.builder().bucket(config.bucket).config(policy).build())
    }

    override fun createUpload(owner: UUID, fileName: String, mimeType: String, baseUrl: String): UploadTarget {
        val key = objectKey(owner, fileName)
        val url = presigner.getPresignedObjectUrl(
            GetPresignedObjectUrlArgs.builder()
                .method(Http.Method.PUT)
                .bucket(config.bucket)
                .`object`(key)
                .expiry(15, TimeUnit.MINUTES)
                .build(),
        )
        return UploadTarget(url, "${config.publicEndpoint.trimEnd('/')}/${config.bucket}/$key")
    }
    override suspend fun delete(owner: UUID, fileUrl: String) {
        val key = ownedKey(owner, fileUrl) ?: return
        // The message is already gone for everyone; a file that stays behind is not worth failing for.
        withContext(Dispatchers.IO) {
            runCatching { admin.removeObject(RemoveObjectArgs.builder().bucket(config.bucket).`object`(key).build()) }
                .onFailure { log.warn("Could not delete {}: {}", key, it.message) }
        }
    }

    private companion object {
        val log = LoggerFactory.getLogger(S3FileStorage::class.java)
    }
}
