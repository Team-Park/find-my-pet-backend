package com.park.animal.multimedia

import com.park.animal.common.http.error.exception.ImageUploadException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import org.woo.storagesdk.dto.MinioUploadHeader
import org.woo.storagesdk.dto.MinioUploadSpec
import org.woo.storagesdk.usecase.MinioAdminClient
import org.woo.storagesdk.usecase.StorageClient
import java.util.UUID

/**
 * 게시글 이미지 업로드 · 조회용 Presigned URL 래퍼.
 *
 * 저장 모델: `post_image.image_url` 에는 `{bucket}/{objectKey}` composite key 를 저장한다.
 * 읽을 때 [resolvePresignedUrl] 로 full URL 로 변환. 기존 Cassandra 시대 데이터(`http...`)는 그대로 통과.
 */
@Service
class MultimediaService(
    private val client: StorageClient,
    private val admin: MinioAdminClient,
) {
    companion object {
        private const val SERVICE_PATH = "post"
        private const val DEFAULT_EXPIRY_SECONDS = 3600 // 1h
        private const val DELETE_TIMEOUT_MS = 2000L
        private val logger = LoggerFactory.getLogger(MultimediaService::class.java)
    }

    private fun newObjectKey(): String = "$SERVICE_PATH/${UUID.randomUUID()}"

    class UploadedImages internal constructor(
        val urls: List<String>,
        val discard: suspend () -> Unit,
    )

    suspend fun uploadMultipartFiles(
        files: List<MultipartFile>,
        userId: String,
        applicationId: String,
    ): UploadedImages {
        // 성공을 확인한 이번 요청의 키만 보상 대상으로 보관한다. DB의 기존 URL은 사용하지 않는다.
        val keys = mutableListOf<String>()
        try {
            for (file in files) {
                val key = newObjectKey()
                val header = MinioUploadHeader(
                    objectKey = key,
                    contentType = file.contentType ?: "application/octet-stream",
                    contentLength = file.size.toInt(),
                    uploadedBy = userId,
                    applicationId = applicationId,
                )
                file.inputStream.use { input ->
                    val response = client.uploadStreamToMinio(MinioUploadSpec(header, input))
                    if (response.bucket != applicationId || response.objectKey != key) throw ImageUploadException()
                    keys.add(key)
                    if (response.size != file.size) throw ImageUploadException()
                }
            }
        } catch (failure: Exception) {
            discardUploads(applicationId, keys)
            if (failure is CancellationException) throw failure
            throw ImageUploadException().apply { initCause(failure) }
        }
        return UploadedImages(keys.map { "$applicationId/$it" }) { discardUploads(applicationId, keys) }
    }

    private suspend fun discardUploads(bucket: String, keys: List<String>) {
        withContext(NonCancellable) {
            for (key in keys) {
                try {
                    withTimeout(DELETE_TIMEOUT_MS) { admin.deleteObject(bucket, key) }
                } catch (failure: Exception) {
                    logger.warn("Post upload cleanup failed type={}", failure.javaClass.simpleName)
                }
            }
        }
    }

    /**
     * 저장된 image_url(composite or legacy HTTP) 를 클라이언트가 바로 렌더 가능한 URL 로 변환.
     * - `http://` / `https://` 로 시작하면 기존 Cassandra CDN URL 로 그대로 반환 (legacy).
     * - 아니면 `bucket/objectKey` 로 보고 Presigned URL 발급.
     */
    suspend fun resolvePresignedUrl(stored: String): String {
        if (stored.startsWith("http://") || stored.startsWith("https://")) return stored
        val slash = stored.indexOf('/')
        if (slash <= 0) return stored
        val bucket = stored.substring(0, slash)
        val objectKey = stored.substring(slash + 1)
        return client.getDownloadPresignedUrl(
            bucket = bucket,
            objectKey = objectKey,
            expirySeconds = DEFAULT_EXPIRY_SECONDS,
        )
    }

    suspend fun resolvePresignedUrls(stored: List<String>): List<String> =
        coroutineScope {
            stored
                .map { async { resolvePresignedUrl(it) } }
                .awaitAll()
        }
}
