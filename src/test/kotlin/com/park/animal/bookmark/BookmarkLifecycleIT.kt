package com.park.animal.bookmark

import com.park.animal.common.config.JpaConfig
import com.park.animal.common.http.error.ErrorCode
import com.park.animal.common.http.error.exception.BusinessException
import com.park.animal.post.entity.MissingAnimalStatus
import com.park.animal.post.entity.Post
import com.park.animal.post.repository.PostRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.testcontainers.containers.MySQLContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.utility.DockerImageName
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(JpaConfig::class, BookmarkService::class)
@Testcontainers
class BookmarkLifecycleIT {
    @Autowired lateinit var service: BookmarkService

    @Autowired lateinit var posts: PostRepository

    private fun newPost() =
        posts.save(
            Post(
                authorId = UUID.randomUUID(),
                authorName = "테스트",
                title = "강아지를 찾습니다",
                phoneNum = "",
                time = LocalDateTime.now(),
                place = "공원",
                gender = "male",
                gratuity = 0,
                description = "갈색 털",
                lat = 37.0,
                lng = 127.0,
                openChatUrl = null,
                missingAnimalStatus = MissingAnimalStatus.SEARCHING,
            ),
        )

    @Test
    fun `readding restores the same row for this member only`() {
        val post = newPost()
        val first = UUID.randomUUID()
        val second = UUID.randomUUID()
        val original = service.add(first, post.id)
        service.add(second, post.id)
        service.remove(first, post.id)
        assertFalse(service.isBookmarked(first, post.id))
        assertTrue(service.isBookmarked(second, post.id))
        val restored = service.add(first, post.id)
        assertEquals(original.id, restored.id)
        assertEquals(listOf(post.id), service.listMyBookmarkedPosts(first).map { it.id })
        assertEquals(setOf(first, second), service.findBookmarkUserIdsByPost(post.id).toSet())
    }

    @Test
    fun `closed bookmarks can be removed and deleted posts cannot be readded`() {
        val post = newPost()
        val user = UUID.randomUUID()
        service.add(user, post.id)
        post.updateStatus(MissingAnimalStatus.FOUND)
        posts.save(post)
        service.remove(user, post.id)
        posts.delete(post)
        val error = assertFailsWith<BusinessException> { service.add(user, post.id) }
        assertEquals(ErrorCode.NOT_FOUND_POST, error.errorCode)
        assertFalse(service.isBookmarked(user, post.id))
    }

    @Test
    fun `competing writes converge without a storage exception`() {
        val id = newPost().id
        val user = UUID.randomUUID()
        val pool = Executors.newFixedThreadPool(2)
        fun race(expectedError: ErrorCode, change: () -> Unit) {
            val start = CyclicBarrier(2)
            val results =
                List(2) {
                    pool.submit<ErrorCode?> {
                        start.await(10, TimeUnit.SECONDS)
                        try {
                            change()
                            null
                        } catch (e: BusinessException) {
                            e.errorCode
                        }
                    }
                }.map { it.get(15, TimeUnit.SECONDS) }
            assertEquals(setOf(null, expectedError), results.toSet())
        }
        try {
            race(ErrorCode.DUPLICATE_BOOKMARK) { service.add(user, id) }
            race(ErrorCode.NOT_FOUND_BOOKMARK) { service.remove(user, id) }
            race(ErrorCode.DUPLICATE_BOOKMARK) { service.add(user, id) }
            assertEquals(listOf(user), service.findBookmarkUserIdsByPost(id))
        } finally {
            pool.shutdownNow()
        }
    }

    companion object {
        @Container
        @JvmStatic
        val mysql: MySQLContainer<*> =
            MySQLContainer(DockerImageName.parse("mysql:8.4"))
                .withDatabaseName("findmypet")
                .withUsername("test")
                .withPassword("test")
                .withUrlParam("characterEncoding", "UTF-8")
                .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci")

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
