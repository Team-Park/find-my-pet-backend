package com.park.animal.multimedia

import com.example.grpc.minioadmin.DeleteObjectRequest
import com.example.grpc.minioadmin.MinioAdminServiceGrpcKt
import com.google.protobuf.Empty
import com.park.animal.common.config.StorageConfig
import io.grpc.ManagedChannelBuilder
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.springframework.mock.web.MockMultipartFile
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.test.util.ReflectionTestUtils
import org.woo.storagesdk.dto.MinioUploadResponse
import org.woo.storagesdk.dto.MinioUploadSpec
import org.woo.storagesdk.usecase.StorageClient
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals

class UploadCleanupGrpcTest {
    // 삭제는 실제 SDK와 로컬 gRPC 서버로 확인한다. 가짜 객체로는 SDK 안에서 끝나 버린 요청을 구분할 수 없다.
    @Test
    fun discardedPhotosAreDeletedFromStorage() {
        val deleted = CopyOnWriteArrayList<String>()
        val service =
            object : MinioAdminServiceGrpcKt.MinioAdminServiceCoroutineImplBase() {
                override suspend fun deleteObject(request: DeleteObjectRequest): Empty {
                    deleted.add("${request.bucket}/${request.objectKey}")
                    return Empty.getDefaultInstance()
                }
            }
        val server = NettyServerBuilder.forAddress(InetSocketAddress("127.0.0.1", 0)).addService(service).build().start()
        val channel = ManagedChannelBuilder.forAddress("127.0.0.1", server.port).usePlaintext().build()
        val executor = ThreadPoolTaskExecutor().apply { initialize() }
        try {
            val config = StorageConfig()
            ReflectionTestUtils.setField(config, "minioAdminStub", MinioAdminServiceGrpcKt.MinioAdminServiceCoroutineStub(channel))
            val photos = List(2) { MockMultipartFile("image", "photo.jpg", "image/jpeg", byteArrayOf(1, 2)) }
            val uploaded =
                runBlocking {
                    val storage = mock<StorageClient>()
                    whenever(storage.uploadStreamToMinio(any(), anyVararg())).thenAnswer {
                        val header = it.getArgument<MinioUploadSpec>(0).header
                        MinioUploadResponse(header.applicationId, header.objectKey, 2, "fixture")
                    }
                    MultimediaService(storage, config.minioAdminClient(executor))
                        .uploadMultipartFiles(photos, "user", "fixture")
                        .also { it.discard() }
                }
            assertEquals(2, uploaded.urls.size)
            assertEquals(uploaded.urls, deleted.toList())
        } finally {
            channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS)
            server.shutdownNow().awaitTermination(5, TimeUnit.SECONDS)
            executor.shutdown()
        }
    }
}
