package com.tikora.app.data

data class TikoraUser(
    val id: String,
    val email: String?,
    val username: String,
    val displayName: String,
    val avatarUrl: String?,
    val bio: String = ""
)

data class TikoraSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val user: TikoraUser
)

data class FeedPost(
    val id: String,
    val authorId: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String?,
    val body: String,
    val topic: String,
    val mediaType: String?,
    val mediaUrl: String?,
    val publishedAt: String?,
    val likesCount: Int,
    val commentsCount: Int,
    val repostsCount: Int = 0,
    val viewsCount: Int,
    val viewerLiked: Boolean,
    val viewerBookmarked: Boolean,
    val viewerReposted: Boolean = false
)

data class TikoraProfile(
    val id: String,
    val username: String,
    val displayName: String,
    val bio: String,
    val avatarUrl: String?,
    val isFollowing: Boolean = false,
    val followRequested: Boolean = false
)

data class ChatSummary(
    val peerId: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String?,
    val lastMessage: String,
    val lastMessageAt: String,
    val unreadCount: Int
)

data class DirectMessage(
    val id: String,
    val senderId: String,
    val recipientId: String,
    val body: String,
    val mediaPath: String?,
    val mediaType: String?,
    val createdAt: String,
    val readAt: String?,
    val mediaUrl: String? = null
)

class TikoraApiException(message: String, val statusCode: Int? = null) : Exception(message)

data class NativeLiveRoomSession(
    val roomId: String,
    val roomName: String,
    val title: String,
    val mode: String,
    val audience: String,
    val liveKitUrl: String,
    val liveKitToken: String,
    val alreadyLive: Boolean
)

data class TikoraComment(
    val id: String,
    val authorId: String,
    val username: String,
    val displayName: String,
    val body: String,
    val createdAt: String
)

data class TrendingHashtag(
    val hashtag: String,
    val postCount: Int,
    val engagementCount: Int
)

data class CreatorStory(
    val id: String,
    val creatorId: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String?,
    val mediaType: String,
    val mediaUrl: String,
    val caption: String,
    val audience: String,
    val expiresAt: String
)
