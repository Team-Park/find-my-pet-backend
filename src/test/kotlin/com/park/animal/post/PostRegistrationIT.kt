package com.park.animal.post

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule
import com.park.animal.auth.external.AuthGrpcService
import com.park.animal.bookmark.BookmarkService
import com.park.animal.breed.entity.AnimalType
import com.park.animal.common.config.JpaConfig
import com.park.animal.common.http.error.GlobalExceptionController
import com.park.animal.common.http.error.exception.BusinessException
import com.park.animal.common.interceptor.PassportInterceptor
import com.park.animal.common.resolver.AuthenticationResolver
import com.park.animal.multimedia.MultimediaService
import com.park.animal.notification.NotificationService
import com.park.animal.post.dto.RegisterPostCommand
import com.park.animal.post.dto.UpdatePostRequest
import com.park.animal.post.entity.MissingAnimalStatus
import com.park.animal.post.entity.Post
import com.park.animal.post.repository.PostNearbyRepository
import com.park.animal.post.repository.PostRepository
import constant.AuthConstant
import dto.Passport
import kotlinx.coroutines.runBlocking
import model.Role
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.anyVararg
import org.mockito.kotlin.mock
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.config.BeanPostProcessor
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.mock.mockito.MockBean
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DelegatingDataSource
import org.springframework.mock.web.MockMultipartFile
import org.springframework.mock.web.MockPart
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.testcontainers.containers.MySQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.woo.auth.grpc.AuthProto
import org.woo.storagesdk.dto.MinioUploadResponse
import org.woo.storagesdk.dto.MinioUploadSpec
import org.woo.storagesdk.usecase.MinioAdminClient
import org.woo.storagesdk.usecase.StorageClient
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.sql.Connection
import java.sql.SQLNonTransientConnectionException
import java.time.LocalDateTime
import java.util.UUID
import javax.sql.DataSource
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(JpaConfig::class, PostService::class, MultimediaService::class)
@Testcontainers
class PostRegistrationIT {
    @Autowired lateinit var service: PostService
    @Autowired lateinit var posts: PostRepository
    @Autowired lateinit var jdbc: JdbcTemplate

    @MockBean lateinit var storage: StorageClient
    @MockBean lateinit var admin: MinioAdminClient
    @MockBean lateinit var nearby: PostNearbyRepository
    @MockBean lateinit var bookmarks: BookmarkService
    @MockBean lateinit var notifications: NotificationService

    private val owner = UUID.randomUUID()
    private val photo = MockMultipartFile("image", "합성.jpeg", "image/jpeg", byteArrayOf(1, 2))
    private val command =
        RegisterPostCommand(
            userId = owner,
            userName = "owner",
            images = listOf(photo, photo),
            title = "실종 소식",
            phoneNum = "",
            time = LocalDateTime.of(2026, 1, 1, 12, 0),
            place = "장소",
            gender = "male",
            gratuity = -1,
            description = "🐕\r\n" + "글".repeat(252),
            lat = 37.0,
            lng = 127.0,
            openChatUrl = null,
            missingAnimalStatus = MissingAnimalStatus.SEARCHING,
            animalType = AnimalType.DOG,
            breedId = null,
            applicationId = "fixture",
        )
    private val uploaded = mutableListOf<String>()
    private val removed = mutableListOf<String>()
    private val contentTypes = mutableListOf<String?>()
    private var failSecondUpload = false
    private var foreignKey = false

    @BeforeEach
    fun setup() {
        runBlocking {
            whenever(storage.uploadStreamToMinio(any(), anyVararg())).thenAnswer {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
                val header = it.getArgument<MinioUploadSpec>(0).header
                if (failSecondUpload && uploaded.isNotEmpty()) error("storage unavailable")
                if (foreignKey) return@thenAnswer MinioUploadResponse("fixture", "post/other", 2, "fixture")
                uploaded.add(header.objectKey)
                contentTypes.add(header.contentType)
                MinioUploadResponse(header.applicationId, header.objectKey, 2, "fixture")
            }
            whenever(admin.deleteObject(any(), any(), anyVararg())).thenAnswer {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive())
                assertEquals(command.applicationId, it.getArgument<String>(0))
                removed.add(it.getArgument<String>(1))
                Unit
            }
        }
    }

    private fun ids() = jdbc.queryForList("SELECT id FROM post WHERE author_id=?", String::class.java, owner.toString())

    @Test
    fun multipartTextAndMalformedEditReturnSafeResponses() {
        val mapper = ObjectMapper().findAndRegisterModules().registerKotlinModule()
        val auth = mock<AuthGrpcService>()
        val info = AuthProto.UserInfoResponse.newBuilder().setName("owner").setApplicationRole("USER").build()
        runBlocking { whenever(auth.getUserInfo(any())).thenReturn(info) }
        val header = mapper.writeValueAsString(Passport(owner, Role.ROLE_USER, command.applicationId, null))
        val mvc = MockMvcBuilders.standaloneSetup(PostController(service))
            .setControllerAdvice(GlobalExceptionController())
            .setCustomArgumentResolvers(AuthenticationResolver(auth))
            .setMessageConverters(MappingJackson2HttpMessageConverter(mapper))
            .addInterceptors(PassportInterceptor())
            .build()
        for (length in listOf(254, 255, 256, 447)) {
            val text = "🐕\r\n" + "글".repeat(length - 3)
            val request = multipart("/api/v1/post")
            request.header("X-User-Passport", header)
            request.header(AuthConstant.AUTHORIZATION_HEADER, "Bearer fixture")
            request.characterEncoding("UTF-8")
            val fields = mapOf(
                "title" to command.title, "place" to command.place, "phoneNum" to "", "description" to text,
                "time" to "2026-01-01T12:00:00", "gender" to "male", "lat" to "37", "lng" to "127",
                "missingAnimalStatus" to "SEARCHING",
            )
            fields.forEach { (name, value) -> request.part(MockPart(name, value.toByteArray())) }
            if (length != 254) request.file(photo)
            val initial = mvc.perform(request).andReturn()
            val result = if (initial.request.isAsyncStarted) mvc.perform(asyncDispatch(initial)).andReturn() else initial
            val body = mapper.readTree(result.response.contentAsByteArray)
            if (length > 255) {
                assertEquals(400, result.response.status)
                assertEquals("INVALID_POST_INPUT", body["code"].asText())
                assertFalse(body.toString().contains("🐕"))
            } else {
                assertEquals(200, result.response.status)
                assertTrue(body["success"].asBoolean())
                assertTrue(body["data"].isNull)
                val saved = ids().map { posts.findPostDetailWithImages(UUID.fromString(it), null)!! }
                    .single { it.description == text }
                assertEquals("", saved.phoneNum)
                assertEquals(if (length == 254) 0 else 1, saved.imageUrls.size)
            }
        }
        assertEquals(2, ids().size)
        assertEquals(1, uploaded.size)
        val badEdit = put("/api/v1/post")
            .header("X-User-Passport", header)
            .header(AuthConstant.AUTHORIZATION_HEADER, "Bearer fixture")
            .contentType(MediaType.APPLICATION_JSON)
            .content("""{"title":"private-fixture"}""")
        val invalid = mvc.perform(badEdit).andReturn().response
        assertEquals(400, invalid.status)
        assertFalse(invalid.contentAsString.contains("private-fixture"))
    }

    @Test
    fun appendRequiresCurrentOwnerAndAnActivePost() = runBlocking {
        val post = posts.save(Post.createPostFromCommand(command))
        val denied = assertFailsWith<BusinessException> {
            service.addPostImage(listOf(photo), post.id, UUID.randomUUID(), command.applicationId)
        }
        assertEquals("FORBIDDEN", denied.errorCode.name)
        assertTrue(uploaded.isEmpty())
        service.addPostImage(listOf(photo), post.id, owner, command.applicationId)
        assertEquals(1, posts.findPostDetailWithImages(post.id, null)!!.imageUrls.size)
        posts.delete(post)
        val deleted = assertFailsWith<BusinessException> {
            service.addPostImage(listOf(photo), post.id, owner, command.applicationId)
        }
        assertEquals("NOT_FOUND_POST", deleted.errorCode.name)
        assertEquals(1, uploaded.size)
    }

    @Test
    fun boundaryWithBlankPhoneAndPhotos() = runBlocking {
        service.registerPost(command)
        val saved = posts.findPostDetailWithImages(UUID.fromString(ids().single()), null)!!
        assertEquals("", saved.phoneNum)
        assertEquals(command.description, saved.description)
        assertEquals(2, uploaded.distinct().size)
        assertEquals(uploaded.map { "fixture/$it" }.toSet(), saved.imageUrls.map { it.image }.toSet())
        assertTrue(removed.isEmpty())
    }

    @Test
    fun invalidFieldsAreRejectedBeforeUpload() = runBlocking {
        val tooLong = command.description + "글"
        listOf(
            command.copy(description = tooLong),
            command.copy(description = "글".repeat(447)),
            command.copy(title = tooLong),
            command.copy(place = tooLong),
            command.copy(description = " \n "),
            command.copy(images = List(4) { photo }),
            command.copy(images = listOf(photo, MockMultipartFile("image", byteArrayOf()))),
        ).forEach { input ->
            val error = assertFailsWith<BusinessException> { service.registerPost(input) }
            assertEquals("INVALID_POST_INPUT", error.errorCode.name)
        }
        verifyNoInteractions(storage, admin)
        assertTrue(ids().isEmpty())
    }

    @Test
    fun filesThatABrowserCouldRunAreRejectedBeforeUpload() = runBlocking {
        val post = posts.save(Post.createPostFromCommand(command))
        listOf("text/html", "TEXT/HTML; charset=utf-8", "image/svg+xml", "application/xhtml+xml", "application/pdf", "not a type").forEach { type ->
            val file = MockMultipartFile("image", "photo.jpg", type, byteArrayOf(1, 2))
            listOf<suspend () -> Unit>(
                { service.registerPost(command.copy(images = listOf(photo, file))) },
                { service.addPostImage(listOf(file), post.id, owner, command.applicationId) },
            ).forEach { save ->
                val error = assertFailsWith<BusinessException>(type) { save() }
                assertEquals("INVALID_POST_INPUT", error.errorCode.name, type)
            }
        }
        verifyNoInteractions(storage, admin)
        assertEquals(listOf(post.id.toString()), ids())
    }

    @Test
    fun phonePhotosAreStoredWithAPlainContentType() = runBlocking {
        // 일부 기기는 HEIC 사진의 형식을 알려 주지 않아 application/octet-stream으로 전송된다.
        val sent = listOf("image/jpeg", "IMAGE/HEIC", "image/webp; q=1", "application/octet-stream", null)
        sent.chunked(3).forEach { types ->
            service.registerPost(command.copy(images = types.map { MockMultipartFile("image", "photo", it, byteArrayOf(1, 2)) }))
        }
        assertEquals(
            listOf<String?>("image/jpeg", "image/heic", "image/webp", "application/octet-stream", "application/octet-stream"),
            contentTypes,
        )
    }

    @Test
    fun legacyTextIsPreservedOnAnotherFieldChange() {
        val longText = "옛 글\r\n".repeat(90)
        val post = posts.save(Post.createPostFromCommand(command.copy(description = longText)))
        val edit = UpdatePostRequest(
            post.id, "새 제목", "", command.time, command.place, "male", -1, longText,
            37.0, 127.0, null, command.missingAnimalStatus, command.animalType, null,
        )
        service.updatePost(edit, owner)
        val changed = edit.copy(description = longText + "수정")
        assertEquals("FORBIDDEN", assertFailsWith<BusinessException> { service.updatePost(changed, UUID.randomUUID()) }.errorCode.name)
        assertEquals("INVALID_POST_INPUT", assertFailsWith<BusinessException> { service.updatePost(changed, owner) }.errorCode.name)
        val saved = posts.findById(post.id).get()
        assertEquals(edit.title, saved.title)
        assertEquals(longText, saved.description)
    }

    @Test
    fun secondUploadFailsWithoutLeavingAPublicPost() = runBlocking {
        failSecondUpload = true
        val error = assertFailsWith<BusinessException> { service.registerPost(command) }
        assertEquals("FAILURE_UPLOAD_IMAGE", error.errorCode.name)
        // 업로드 실패 원인은 로그로 추적할 수 있도록 원래 예외를 유지한다.
        assertTrue(generateSequence<Throwable>(error) { it.cause }.any { it is IllegalStateException })
        assertEquals(1, uploaded.size)
        assertEquals(uploaded, removed)
        assertTrue(ids().isEmpty())
    }

    @Test
    fun mismatchedStorageResponseNeverDeletesAnotherObject() = runBlocking {
        foreignKey = true
        assertFailsWith<BusinessException> { service.registerPost(command) }
        assertTrue(removed.isEmpty())
        assertTrue(ids().isEmpty())
    }

    @Test
    fun photosStayWhenTheCommitWasAppliedButItsReplyWasLost() = runBlocking {
        commitReplyLost = true
        assertFailsWith<Exception> { service.registerPost(command) }
        assertFalse(commitReplyLost)
        assertEquals(1, ids().size)
        assertEquals(2, uploaded.size)
        assertTrue(removed.isEmpty())
    }

    @Test
    fun aPhotoCanBeDeletedOnlyThroughItsOwnPost() = runBlocking {
        val mine = posts.save(Post.createPostFromCommand(command))
        val neighbor = UUID.randomUUID()
        val other = posts.save(Post.createPostFromCommand(command.copy(userId = neighbor)))
        service.addPostImage(listOf(photo), other.id, neighbor, command.applicationId)
        val target = posts.findPostDetailWithImages(other.id, null)!!.imageUrls.single().id
        val error = assertFailsWith<BusinessException> { service.deletePostImage(owner, target, mine.id) }
        assertEquals("NOT_FOUND_POST_IMAGE", error.errorCode.name)
        assertEquals(1, posts.findPostDetailWithImages(other.id, null)!!.imageUrls.size)
        service.deletePostImage(neighbor, target, other.id)
        assertTrue(posts.findPostDetailWithImages(other.id, null)!!.imageUrls.isEmpty())
    }

    @Test
    fun imageInsertFailureRollsBackPostAndRemovesOnlyThisBatch() = runBlocking {
        // 테스트 컨테이너에서만 두 번째 사진 저장에 실패하게 만든다.
        jdbc.execute(
            """
            CREATE TRIGGER reject_second BEFORE INSERT ON post_image FOR EACH ROW
            BEGIN
                IF EXISTS (SELECT 1 FROM post_image WHERE post_id = NEW.post_id) THEN
                    SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'second image rejected';
                END IF;
            END
            """.trimIndent(),
        )
        try {
            assertFailsWith<Exception> { service.registerPost(command) }
            assertEquals(2, uploaded.size)
            assertEquals(uploaded.toSet(), removed.toSet())
            assertTrue(ids().isEmpty())
            for (key in uploaded) {
                assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM post_image WHERE image_url=?", Int::class.java, "fixture/$key"))
            }
        } finally {
            jdbc.execute("DROP TRIGGER reject_second")
        }
    }

    /** 커밋은 반영됐지만 응답을 받기 전에 DB 연결이 끊긴 상황을 만든다. */
    @TestConfiguration
    class LostCommitReply : BeanPostProcessor {
        override fun postProcessAfterInitialization(
            bean: Any,
            beanName: String,
        ): Any {
            if (bean !is DataSource) return bean
            return object : DelegatingDataSource(bean) {
                override fun getConnection(): Connection {
                    val real = super.getConnection()
                    val handler = InvocationHandler { _, method, args ->
                        val result = try {
                            method.invoke(real, *(args ?: emptyArray()))
                        } catch (e: InvocationTargetException) {
                            throw e.targetException
                        }
                        if (method.name == "commit" && commitReplyLost) {
                            commitReplyLost = false
                            throw SQLNonTransientConnectionException("commit reply lost")
                        }
                        result
                    }
                    return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(Connection::class.java), handler) as Connection
                }
            }
        }
    }

    companion object {
        private var commitReplyLost = false

        @Container
        @JvmStatic
        val mysql = MySQLContainer("mysql:8.4")
            .withUrlParam("characterEncoding", "UTF-8")
            .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci", "--skip-log-bin")

        @DynamicPropertySource
        @JvmStatic
        fun props(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", mysql::getJdbcUrl)
            registry.add("spring.datasource.username", mysql::getUsername)
            registry.add("spring.datasource.password", mysql::getPassword)
            registry.add("spring.flyway.locations") { "classpath:db/migration,classpath:db/testsupport" }
        }
    }
}
