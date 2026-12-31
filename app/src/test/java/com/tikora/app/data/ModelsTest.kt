package com.tikora.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsTest {
    @Test
    fun apiExceptionKeepsHttpStatus() {
        val error = TikoraApiException("Unauthorized", 401)
        assertEquals("Unauthorized", error.message)
        assertEquals(401, error.statusCode)
    }

    @Test
    fun feedPostPreservesNativeFeedFields() {
        val post = FeedPost(
            id = "post-1",
            authorId = "user-1",
            username = "creator",
            displayName = "Creator",
            avatarUrl = null,
            body = "A TIKORA video",
            topic = "Community",
            mediaType = "video",
            mediaUrl = "https://cdn.example/video.mp4",
            publishedAt = "2026-12-31T12:00:00Z",
            likesCount = 25,
            commentsCount = 3,
            viewsCount = 100,
            viewerLiked = false,
            viewerBookmarked = false
        )
        assertEquals("post-1", post.id)
        assertEquals("video", post.mediaType)
        assertEquals(25, post.likesCount)
        assertFalse(post.viewerLiked)
        assertTrue(post.mediaUrl!!.endsWith(".mp4"))
    }
}
