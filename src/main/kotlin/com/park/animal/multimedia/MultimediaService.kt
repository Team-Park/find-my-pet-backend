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
import org.springframework.http.InvalidMediaTypeException
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import org.woo.storagesdk.dto.MinioUploadHeader
import org.woo.storagesdk.dto.MinioUploadSpec
import org.woo.storagesdk.usecase.MinioAdminClient
import org.woo.storagesdk.usecase.StorageClient
import java.util.UUID

/**
 * 사진을 저장할 때 쓸 형식. 사진으로 받을 수 없는 파일이면 null.
 *
 * 저장된 파일은 로그인 쿠키와 같은 도메인에서 열린다. HTML이나 SVG처럼 브라우저가 실행할 수 있는 형식은 받지 않는다.
 * 일부 기기는 사진 형식을 알려 주지 않으므로, 형식이 없으면 실행되지 않는 일반 파일 형식으로 저장한다.
 */
fun photoContentType(file: MultipartFile): String? {
    val type =
        try {
            MediaType.parseMediaType(file.contentType.orEmpty().ifBlank { MediaType.APPLICATION_OCTET_STREAM_VALUE })
        } catch (e: InvalidMediaTypeException) {
            return null
        }
    val name = "${type.type}/${type.subtype}"
    val isPhoto = type.isConcrete && type.type == "image" && !type.subtype.endsWith("xml")
    return name.takeIf { isPhoto || it == MediaType.APPLICATION_OCTET_STREAM_VALUE }
}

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
                    contentType = requireNotNull(photoContentType(file)),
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
