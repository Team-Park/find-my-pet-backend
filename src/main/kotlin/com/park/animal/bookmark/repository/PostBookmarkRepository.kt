package com.park.animal.bookmark.repository

import com.park.animal.bookmark.entity.PostBookmark
import com.park.animal.post.entity.Post
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface PostBookmarkRepository : JpaRepository<PostBookmark, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Post p where p.id = :id")
    fun lockPost(@Param("id") id: UUID): Post?

    fun findByUserIdAndPostId(
        userId: UUID,
        postId: UUID,
    ): PostBookmark?

    fun findByUserIdAndPostIdAndDeletedAtIsNull(
        userId: UUID,
        postId: UUID,
    ): PostBookmark?

    fun findAllByUserIdAndDeletedAtIsNullOrderByCreatedAtDesc(userId: UUID): List<PostBookmark>

    fun findAllByPostIdAndDeletedAtIsNull(postId: UUID): List<PostBookmark>
}
