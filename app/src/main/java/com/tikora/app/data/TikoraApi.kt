package com.tikora.app.data

import android.content.Context
import android.net.Uri
import com.tikora.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Native access to TIKORA's existing Supabase Auth, PostgREST and Storage services. */
class TikoraApi(context: Context) {
    private val appContext = context.applicationContext
    private val store = SessionStore(appContext)
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build()
    private val baseUrl: HttpUrl? = BuildConfig.SUPABASE_URL.trim().trimEnd('/').toHttpUrlOrNull()
    private val anonKey = BuildConfig.SUPABASE_ANON_KEY.trim()
    val isConfigured: Boolean get() = baseUrl != null && anonKey.isNotBlank()
    fun currentSession(): TikoraSession? = store.read()

    suspend fun restoreSession(): TikoraSession? = withContext(Dispatchers.IO) {
        val current = store.read() ?: return@withContext null
        if (current.expiresAt > System.currentTimeMillis() / 1000 + 120) return@withContext current
        try {
            val json = execute(
                "auth/v1/token", "POST",
                query = mapOf("grant_type" to "refresh_token"),
                payload = JSONObject().put("refresh_token", current.refreshToken),
                token = null
            )
            val renewed = sessionFromAuth(json)
            store.save(renewed)
            renewed
        } catch (_: Exception) {
            store.clear()
            null
        }
    }

    suspend fun signIn(email: String, password: String): TikoraSession = withContext(Dispatchers.IO) {
        requireBackend()
        val auth = execute(
            "auth/v1/token", "POST",
            query = mapOf("grant_type" to "password"),
            payload = JSONObject().put("email", email.trim()).put("password", password),
            token = null
        )
        val initial = sessionFromAuth(auth)
        val session = initial.copy(user = fetchProfile(initial) ?: initial.user)
        store.save(session)
        session
    }

    suspend fun signUp(email: String, password: String, displayName: String, username: String, dateOfBirth: String): TikoraSession? =
        withContext(Dispatchers.IO) {
            requireBackend()
            val data = JSONObject()
                .put("display_name", displayName.trim())
                .put("username", username.trim())
                .put("date_of_birth", dateOfBirth)
            val auth = execute(
                "auth/v1/signup", "POST",
                payload = JSONObject().put("email", email.trim()).put("password", password).put("data", data),
                token = null
            )
            if (!auth.has("access_token")) return@withContext null
            val initial = sessionFromAuth(auth)
            val session = initial.copy(user = fetchProfile(initial) ?: initial.user)
            store.save(session)
            session
        }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        val current = store.read()
        if (current != null && isConfigured) {
            runCatching { execute("auth/v1/logout", "POST", token = current.accessToken) }
        }
        store.clear()
    }

    suspend fun fetchFeed(feed: String = "for_you", limit: Int = 20, offset: Int = 0): List<FeedPost> =
        withContext(Dispatchers.IO) {
            val session = requireSession()
            val rows = executeArray(
                "rest/v1/rpc/get_tikora_discovery_feed", "POST",
                payload = JSONObject()
                    .put("p_feed", feed)
                    .put("p_limit", limit.coerceIn(1, 30))
                    .put("p_offset", offset.coerceAtLeast(0)),
                token = session.accessToken
            )
            val posts = buildList {
                for (i in 0 until rows.length()) {
                    val row = rows.optJSONObject(i) ?: continue
                    val path = row.optString("media_path").takeIf { it.isNotBlank() && it != "null" }
                    val signed = path?.let { runCatching { signedMediaUrl(it, session) }.getOrNull() }
                    add(
                        FeedPost(
                            id = row.optString("post_id"),
                            authorId = row.optString("author_id"),
                            username = row.optString("username", "creator"),
                            displayName = row.optString("display_name", "Tikora creator"),
                            avatarUrl = row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" },
                            body = row.optString("body"),
                            topic = row.optString("topic", "Community"),
                            mediaType = row.optString("media_type").takeIf { it.isNotBlank() && it != "null" },
                            mediaUrl = signed,
                            publishedAt = row.optString("published_at").takeIf { it.isNotBlank() },
                            likesCount = row.optLong("likes_count").toInt(),
                            commentsCount = row.optLong("comments_count").toInt(),
                            repostsCount = row.optLong("reposts_count").toInt(),
                            viewsCount = row.optLong("views_count").toInt(),
                            viewerLiked = false,
                            viewerBookmarked = false
                        )
                    )
                }
            }
            if (posts.isEmpty()) return@withContext posts
            val postIds = posts.map { it.id }.distinct().joinToString(",")
            val inFilter = "in.(" + postIds + ")"
            val likedRows = executeArray(
                "rest/v1/post_likes", "GET",
                query = mapOf(
                    "select" to "post_id",
                    "user_id" to "eq." + session.user.id,
                    "post_id" to inFilter
                ),
                token = session.accessToken
            )
            val bookmarkedRows = executeArray(
                "rest/v1/post_bookmarks", "GET",
                query = mapOf(
                    "select" to "post_id",
                    "user_id" to "eq." + session.user.id,
                    "post_id" to inFilter
                ),
                token = session.accessToken
            )
            val repostedRows = executeArray(
                "rest/v1/post_reposts", "GET",
                query = mapOf(
                    "select" to "post_id",
                    "user_id" to "eq." + session.user.id,
                    "post_id" to inFilter
                ),
                token = session.accessToken
            )
            val liked = (0 until likedRows.length()).mapNotNull { likedRows.optJSONObject(it)?.optString("post_id") }.toSet()
            val bookmarked = (0 until bookmarkedRows.length()).mapNotNull { bookmarkedRows.optJSONObject(it)?.optString("post_id") }.toSet()
            val reposted = (0 until repostedRows.length()).mapNotNull { repostedRows.optJSONObject(it)?.optString("post_id") }.toSet()
            posts.map { post ->
                post.copy(
                    viewerLiked = post.id in liked,
                    viewerBookmarked = post.id in bookmarked,
                    viewerReposted = post.id in reposted
                )
            }
        }

    suspend fun recordPostView(postId: String, watchMillis: Long, completed: Boolean = false) =
        withContext(Dispatchers.IO) {
            val session = requireSession()
            execute(
                "rest/v1/rpc/record_tikora_post_view", "POST",
                payload = JSONObject()
                    .put("p_post_id", postId)
                    .put("p_watch_ms", watchMillis.coerceIn(0, 24L * 60L * 60L * 1000L))
                    .put("p_completed", completed),
                token = session.accessToken
            )
        }

    suspend fun togglePostLike(postId: String, currentlyLiked: Boolean) = withContext(Dispatchers.IO) {
        val session = requireSession()
        val query = mapOf("post_id" to "eq.$postId", "user_id" to "eq." + session.user.id)
        if (currentlyLiked) {
            execute("rest/v1/post_likes", "DELETE", query = query, token = session.accessToken)
        } else {
            execute(
                "rest/v1/post_likes", "POST",
                payload = JSONObject().put("post_id", postId).put("user_id", session.user.id),
                token = session.accessToken,
                extraHeaders = mapOf("Prefer" to "return=minimal")
            )
        }
    }

    suspend fun toggleBookmark(postId: String, currentlyBookmarked: Boolean) = withContext(Dispatchers.IO) {
        val session = requireSession()
        val query = mapOf("post_id" to "eq.$postId", "user_id" to "eq." + session.user.id)
        if (currentlyBookmarked) {
            execute("rest/v1/post_bookmarks", "DELETE", query = query, token = session.accessToken)
        } else {
            execute(
                "rest/v1/post_bookmarks", "POST",
                payload = JSONObject().put("post_id", postId).put("user_id", session.user.id),
                token = session.accessToken,
                extraHeaders = mapOf("Prefer" to "return=minimal")
            )
        }
    }

    suspend fun toggleRepost(postId: String, currentlyReposted: Boolean) = withContext(Dispatchers.IO) {
        val session = requireSession()
        val query = mapOf("post_id" to "eq.$postId", "user_id" to "eq." + session.user.id)
        if (currentlyReposted) {
            execute("rest/v1/post_reposts", "DELETE", query = query, token = session.accessToken)
        } else {
            execute(
                "rest/v1/post_reposts", "POST",
                payload = JSONObject().put("post_id", postId).put("user_id", session.user.id),
                token = session.accessToken,
                extraHeaders = mapOf("Prefer" to "return=minimal")
            )
        }
    }

    suspend fun loadComments(postId: String): List<TikoraComment> = withContext(Dispatchers.IO) {
        val session = requireSession()
        val rows = executeArray(
            "rest/v1/comments", "GET",
            query = mapOf(
                "select" to "id,author_id,body,created_at",
                "post_id" to "eq.$postId",
                "order" to "created_at.asc",
                "limit" to "100"
            ),
            token = session.accessToken
        )
        val raw = (0 until rows.length()).mapNotNull { rows.optJSONObject(it) }
        if (raw.isEmpty()) return@withContext emptyList()
        val authorIds = raw.map { it.optString("author_id") }.distinct()
        val profiles = executeArray(
            "rest/v1/profiles", "GET",
            query = mapOf(
                "select" to "id,username,display_name",
                "id" to "in.(" + authorIds.joinToString(",") + ")"
            ),
            token = session.accessToken
        )
        val profileById = (0 until profiles.length()).mapNotNull { profiles.optJSONObject(it) }
            .associateBy { it.optString("id") }
        raw.map { row ->
            val authorId = row.optString("author_id")
            val profile = profileById[authorId]
            TikoraComment(
                id = row.optString("id"),
                authorId = authorId,
                username = profile?.optString("username").orEmpty(),
                displayName = profile?.optString("display_name").orEmpty().ifBlank { "TIKORA member" },
                body = row.optString("body"),
                createdAt = row.optString("created_at")
            )
        }
    }

    suspend fun addComment(postId: String, body: String) = withContext(Dispatchers.IO) {
        val session = requireSession()
        require(body.isNotBlank() && body.length <= 500) { "Comments must contain 1–500 characters." }
        execute(
            "rest/v1/comments", "POST",
            payload = JSONObject().put("post_id", postId).put("author_id", session.user.id).put("body", body.trim()),
            token = session.accessToken,
            extraHeaders = mapOf("Prefer" to "return=minimal")
        )
    }

    suspend fun loadTrendingHashtags(days: Int = 7, limit: Int = 30): List<TrendingHashtag> =
        withContext(Dispatchers.IO) {
            val session = requireSession()
            val rows = executeArray(
                "rest/v1/rpc/get_tikora_trending_hashtags", "POST",
                payload = JSONObject()
                    .put("p_days", days.coerceIn(1, 30))
                    .put("p_limit", limit.coerceIn(1, 50)),
                token = session.accessToken
            )
            (0 until rows.length()).mapNotNull { index ->
                rows.optJSONObject(index)?.let { row ->
                    val tag = row.optString("hashtag").trim().removePrefix("#")
                    if (tag.isBlank()) null else TrendingHashtag(
                        hashtag = tag,
                        postCount = row.optLong("post_count").toInt(),
                        engagementCount = row.optLong("engagement_count").toInt()
                    )
                }
            }
        }

    suspend fun searchPosts(query: String): List<FeedPost> = withContext(Dispatchers.IO) {
        val session = requireSession()
        val searchText = query.trim().removePrefix("#").trim()
        if (searchText.length < 2) return@withContext emptyList()
        val rows = executeArray(
            "rest/v1/rpc/search_tikora_posts", "POST",
            payload = JSONObject().put("p_query", searchText).put("p_limit", 20),
            token = session.accessToken
        )
        val posts = buildList {
            for (index in 0 until rows.length()) {
                val row = rows.optJSONObject(index) ?: continue
                val mediaPath = row.optString("media_path").takeIf { it.isNotBlank() && it != "null" }
                val mediaUrl = mediaPath?.let { runCatching { signedMediaUrl(it, session) }.getOrNull() }
                add(
                    FeedPost(
                        id = row.optString("post_id"),
                        authorId = row.optString("author_id"),
                        username = row.optString("username", "creator"),
                        displayName = row.optString("display_name", "TIKORA creator"),
                        avatarUrl = row.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" },
                        body = row.optString("body"),
                        topic = row.optString("topic", "Community"),
                        mediaType = row.optString("media_type").takeIf { it.isNotBlank() && it != "null" },
                        mediaUrl = mediaUrl,
                        publishedAt = row.optString("published_at").takeIf { it.isNotBlank() },
                        likesCount = row.optLong("likes_count").toInt(),
                        commentsCount = row.optLong("comments_count").toInt(),
                        repostsCount = row.optLong("reposts_count").toInt(),
                        viewsCount = row.optLong("views_count").toInt(),
                        viewerLiked = false,
                        viewerBookmarked = false,
                        viewerReposted = false
                    )
                )
            }
        }
        if (posts.isEmpty()) return@withContext posts
        val postIds = posts.map { it.id }.distinct()
        val filter = "in.(" + postIds.joinToString(",") + ")"
        suspend fun readViewerAction(table: String): Set<String> {
            val result = executeArray(
                "rest/v1/$table", "GET",
                query = mapOf(
                    "select" to "post_id",
                    "user_id" to "eq." + session.user.id,
                    "post_id" to filter
                ),
                token = session.accessToken
            )
            return (0 until result.length()).mapNotNull { result.optJSONObject(it)?.optString("post_id") }.toSet()
        }
        val liked = readViewerAction("post_likes")
        val bookmarked = readViewerAction("post_bookmarks")
        val reposted = readViewerAction("post_reposts")
        posts.map { post ->
            post.copy(
                viewerLiked = post.id in liked,
                viewerBookmarked = post.id in bookmarked,
                viewerReposted = post.id in reposted
            )
        }
    }

    suspend fun searchCreators(query: String): List<TikoraProfile> = withContext(Dispatchers.IO) {
        val session = requireSession()
        val rows = executeArray(
            "rest/v1/rpc/search_tikora_creators", "POST",
            payload = JSONObject().put("p_query", query.trim()).put("p_limit", 20),
            token = session.accessToken
        )
        val creators = (0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.let {
                TikoraProfile(
                    id = it.optString("creator_id", it.optString("id")),
                    username = it.optString("username"),
                    displayName = it.optString("display_name"),
                    bio = it.optString("bio"),
                    avatarUrl = it.optString("avatar_url").takeIf { value -> value.isNotBlank() }
                )
            }
        }
        if (creators.isEmpty()) return@withContext creators
        val ids = creators.map { it.id }.distinct()
        val followedRows = executeArray(
            "rest/v1/follows", "GET",
            query = mapOf(
                "select" to "followed_id",
                "follower_id" to "eq." + session.user.id,
                "followed_id" to "in.(" + ids.joinToString(",") + ")"
            ),
            token = session.accessToken
        )
        val followedIds = (0 until followedRows.length())
            .mapNotNull { followedRows.optJSONObject(it)?.optString("followed_id") }
            .toSet()
        creators.map { it.copy(isFollowing = it.id in followedIds) }
    }

    /** Enforce TIKORA private-account follow requests through the existing security-definer RPC. */
    suspend fun reportUser(
        reportedUserId: String,
        reason: String,
        details: String = "",
        source: String = "native_android"
    ) = withContext(Dispatchers.IO) {
        val session = requireSession()
        val allowedReasons = setOf(
            "Spam or unwanted messages",
            "Harassment or bullying",
            "Hate or abusive content",
            "Impersonation",
            "Scam or fraud",
            "Other safety concern"
        )
        require(reason in allowedReasons) { "Choose a valid TIKORA report reason." }
        require(reportedUserId != session.user.id) { "You cannot report your own account." }
        require(details.length <= 2000) { "Report details must be 2,000 characters or fewer." }
        execute(
            "rest/v1/rpc/submit_tikora_user_report", "POST",
            payload = JSONObject()
                .put("p_reported_user_id", reportedUserId)
                .put("p_reason", reason)
                .put("p_details", details.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
                .put("p_source", source.take(40)),
            token = session.accessToken
        )
    }

    suspend fun requestFollow(creatorId: String): String = withContext(Dispatchers.IO) {
        val session = requireSession()
        val result = executeText(
            "rest/v1/rpc/request_tikora_follow", "POST",
            payload = JSONObject().put("p_target_id", creatorId),
            token = session.accessToken
        ).trim().trim('"')
        if (result !in setOf("following", "requested")) {
            throw TikoraApiException("TIKORA returned an unexpected follow result.")
        }
        result
    }

    suspend fun unfollow(creatorId: String) = withContext(Dispatchers.IO) {
        val session = requireSession()
        execute(
            "rest/v1/follows", "DELETE",
            query = mapOf(
                "follower_id" to "eq." + session.user.id,
                "followed_id" to "eq.$creatorId"
            ),
            token = session.accessToken
        )
    }

    suspend fun updateProfile(displayName: String, username: String, bio: String): TikoraUser =
        withContext(Dispatchers.IO) {
            val session = requireSession()
            val name = displayName.trim()
            val handle = username.trim().removePrefix("@")
            val about = bio.trim()
            require(name.length in 1..60) { "Display name must contain 1–60 characters." }
            require(handle.matches(Regex("[A-Za-z0-9_]{3,24}"))) {
                "Username must contain 3–24 letters, numbers or underscores."
            }
            require(about.length <= 160) { "Biography must be 160 characters or fewer." }
            val rows = executeArray(
                "rest/v1/profiles", "PATCH",
                query = mapOf(
                    "id" to "eq." + session.user.id,
                    "select" to "id,username,display_name,avatar_url,bio"
                ),
                payload = JSONObject()
                    .put("display_name", name)
                    .put("username", handle)
                    .put("bio", about),
                token = session.accessToken,
                extraHeaders = mapOf("Prefer" to "return=representation")
            )
            val profile = rows.optJSONObject(0)
                ?: throw TikoraApiException("TIKORA did not confirm the profile update.")
            val updated = session.user.copy(
                username = profile.optString("username", handle),
                displayName = profile.optString("display_name", name),
                avatarUrl = profile.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" },
                bio = profile.optString("bio", about)
            )
            store.save(session.copy(user = updated))
            updated
        }

    suspend fun loadConversations(): List<ChatSummary> = withContext(Dispatchers.IO) {
        val session = requireSession()
        val userId = session.user.id
        val rows = executeArray(
            "rest/v1/dm_messages", "GET",
            query = mapOf(
                "select" to "id,sender_id,recipient_id,body,created_at,read_at",
                "or" to "(sender_id.eq.$userId,recipient_id.eq.$userId)",
                "order" to "created_at.desc",
                "limit" to "500"
            ),
            token = session.accessToken
        )
        val latestByPeer = linkedMapOf<String, JSONObject>()
        val unreadByPeer = mutableMapOf<String, Int>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val sender = row.optString("sender_id")
            val recipient = row.optString("recipient_id")
            val peerId = if (sender == userId) recipient else sender
            if (peerId.isBlank() || peerId == userId) continue
            latestByPeer.putIfAbsent(peerId, row)
            if (recipient == userId && row.isNull("read_at")) {
                unreadByPeer[peerId] = (unreadByPeer[peerId] ?: 0) + 1
            }
        }
        if (latestByPeer.isEmpty()) return@withContext emptyList()
        val peerIds = latestByPeer.keys.toList()
        val profiles = executeArray(
            "rest/v1/profiles", "GET",
            query = mapOf(
                "select" to "id,username,display_name,avatar_url",
                "id" to "in.(" + peerIds.joinToString(",") + ")"
            ),
            token = session.accessToken
        )
        val profileById = (0 until profiles.length())
            .mapNotNull { profiles.optJSONObject(it) }
            .associateBy { it.optString("id") }

        peerIds.mapNotNull { peerId ->
            val latest = latestByPeer[peerId] ?: return@mapNotNull null
            val profile = profileById[peerId]
            ChatSummary(
                peerId = peerId,
                username = profile?.optString("username").orEmpty(),
                displayName = profile?.optString("display_name").orEmpty().ifBlank { "TIKORA member" },
                avatarUrl = profile?.optString("avatar_url")?.takeIf { it.isNotBlank() && it != "null" },
                lastMessage = latest.optString("body"),
                lastMessageAt = latest.optString("created_at"),
                unreadCount = unreadByPeer[peerId] ?: 0
            )
        }
    }

    suspend fun markConversationRead(peerId: String) = withContext(Dispatchers.IO) {
        val session = requireSession()
        execute(
            "rest/v1/dm_messages", "PATCH",
            query = mapOf(
                "sender_id" to "eq.$peerId",
                "recipient_id" to "eq." + session.user.id,
                "read_at" to "is.null"
            ),
            payload = JSONObject().put("read_at", java.time.Instant.now().toString()),
            token = session.accessToken,
            extraHeaders = mapOf("Prefer" to "return=minimal")
        )
    }

    suspend fun loadDirectMessages(peerId: String): List<DirectMessage> = withContext(Dispatchers.IO) {
        val session = requireSession()
        val columns = "id,sender_id,recipient_id,body,media_path,media_type,created_at,read_at"
        val sent = executeArray(
            "rest/v1/dm_messages", "GET",
            query = mapOf(
                "select" to columns,
                "sender_id" to "eq." + session.user.id,
                "recipient_id" to "eq.$peerId",
                "order" to "created_at.asc",
                "limit" to "200"
            ),
            token = session.accessToken
        )
        val received = executeArray(
            "rest/v1/dm_messages", "GET",
            query = mapOf(
                "select" to columns,
                "sender_id" to "eq.$peerId",
                "recipient_id" to "eq." + session.user.id,
                "order" to "created_at.asc",
                "limit" to "200"
            ),
            token = session.accessToken
        )
        val rows = (0 until sent.length()).mapNotNull { sent.optJSONObject(it) } +
            (0 until received.length()).mapNotNull { received.optJSONObject(it) }
        val messages = mutableListOf<DirectMessage>()
        for (row in rows.sortedBy { it.optString("created_at") }) {
            val message = row.toDirectMessage()
            val signedUrl = message.mediaPath?.let { path ->
                runCatching { signedMediaUrl(path, session) }.getOrNull()
            }
            messages += message.copy(mediaUrl = signedUrl)
        }
        messages
    }

    suspend fun sendDirectMessage(peerId: String, body: String): DirectMessage = withContext(Dispatchers.IO) {
        val session = requireSession()
        require(body.isNotBlank() && body.length <= 10000) { "Messages must contain 1–10,000 characters." }
        val rows = executeArray(
            "rest/v1/dm_messages", "POST",
            payload = JSONObject()
                .put("sender_id", session.user.id)
                .put("recipient_id", peerId)
                .put("body", body.trim()),
            token = session.accessToken,
            extraHeaders = mapOf("Prefer" to "return=representation")
        )
        (rows.optJSONObject(0) ?: throw TikoraApiException("Tikora did not confirm the message.")).toDirectMessage()
    }

    suspend fun sendDirectMessageAttachment(peerId: String, uri: Uri): DirectMessage =
        withContext(Dispatchers.IO) {
            val session = requireSession()
            val mimeType = appContext.contentResolver.getType(uri)?.lowercase()
                ?: throw TikoraApiException("TIKORA could not identify this attachment type.")
            val allowedTypes = setOf(
                "image/jpeg", "image/png", "image/webp", "image/gif",
                "video/mp4", "video/webm",
                "audio/mpeg", "audio/mp3", "audio/mp4", "audio/x-m4a", "audio/m4a",
                "audio/aac", "audio/x-aac", "audio/wav", "audio/x-wav", "audio/wave",
                "audio/ogg"
            )
            require(mimeType in allowedTypes) { "Choose a supported image, video or audio attachment." }

            val temporaryFile = File(appContext.cacheDir, "tikora-dm-${UUID.randomUUID()}.tmp")
            var uploadedPath: String? = null
            try {
                val input = appContext.contentResolver.openInputStream(uri)
                    ?: throw TikoraApiException("TIKORA could not open this attachment.")
                var copiedBytes = 0L
                input.use { source ->
                    temporaryFile.outputStream().buffered().use { destination ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = source.read(buffer)
                            if (count < 0) break
                            copiedBytes += count
                            require(copiedBytes <= 25L * 1024L * 1024L) {
                                "Attachments must be 25 MB or smaller."
                            }
                            destination.write(buffer, 0, count)
                        }
                    }
                }
                require(copiedBytes > 0L) { "Choose a non-empty attachment." }

                val extension = when (mimeType) {
                    "image/jpeg" -> "jpg"
                    "image/png" -> "png"
                    "image/webp" -> "webp"
                    "image/gif" -> "gif"
                    "video/mp4" -> "mp4"
                    "video/webm" -> "webm"
                    "audio/mpeg", "audio/mp3" -> "mp3"
                    "audio/mp4", "audio/x-m4a", "audio/m4a" -> "m4a"
                    "audio/aac", "audio/x-aac" -> "aac"
                    "audio/wav", "audio/x-wav", "audio/wave" -> "wav"
                    "audio/ogg" -> "ogg"
                    else -> "bin"
                }
                val path = "messages/${session.user.id}/${UUID.randomUUID()}.$extension"
                uploadStorageObject(path, temporaryFile, mimeType, session)
                uploadedPath = path

                val inserted = executeArray(
                    "rest/v1/dm_messages", "POST",
                    payload = JSONObject()
                        .put("sender_id", session.user.id)
                        .put("recipient_id", peerId)
                        .put("body", "")
                        .put("media_path", path)
                        .put("media_type", mimeType),
                    token = session.accessToken,
                    extraHeaders = mapOf("Prefer" to "return=representation")
                )
                val row = inserted.optJSONObject(0)
                    ?: throw TikoraApiException("TIKORA did not confirm the attachment message.")
                val message = row.toDirectMessage()
                message.copy(mediaUrl = signedMediaUrl(path, session))
            } catch (error: Exception) {
                uploadedPath?.let { path ->
                    runCatching {
                        execute(
                            "storage/v1/object/tikora-media/$path",
                            "DELETE",
                            token = session.accessToken
                        )
                    }
                }
                throw error
            } finally {
                temporaryFile.delete()
            }
        }

    suspend fun loadOwnPosts(): List<FeedPost> = withContext(Dispatchers.IO) {
        val session = requireSession()
        val rows = executeArray(
            "rest/v1/posts", "GET",
            query = mapOf(
                "select" to "id,author_id,body,topic,media_type,media_path,published_at,created_at,status",
                "author_id" to "eq." + session.user.id,
                "status" to "eq.published",
                "order" to "published_at.desc",
                "limit" to "60"
            ),
            token = session.accessToken
        )
        val posts = mutableListOf<FeedPost>()
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val mediaPath = row.optString("media_path").takeIf { it.isNotBlank() && it != "null" }
            val mediaUrl = mediaPath?.let { path ->
                runCatching { signedMediaUrl(path, session) }.getOrNull()
            }
            posts += FeedPost(
                id = row.optString("id"),
                authorId = row.optString("author_id"),
                username = session.user.username,
                displayName = session.user.displayName,
                avatarUrl = session.user.avatarUrl,
                body = row.optString("body"),
                topic = row.optString("topic", "Creator"),
                mediaType = row.optString("media_type").takeIf { it.isNotBlank() && it != "null" },
                mediaUrl = mediaUrl,
                publishedAt = row.optString("published_at").ifBlank { row.optString("created_at") },
                likesCount = 0,
                commentsCount = 0,
                repostsCount = 0,
                viewsCount = 0,
                viewerLiked = false,
                viewerBookmarked = false,
                viewerReposted = false
            )
        }
        posts
    }

    suspend fun publishTextPost(caption: String) = withContext(Dispatchers.IO) {
        val session = requireSession()
        require(caption.trim().isNotEmpty() && caption.trim().length <= 280) {
            "A text post must contain 1–280 characters."
        }
        execute(
            "rest/v1/posts", "POST",
            payload = JSONObject()
                .put("author_id", session.user.id)
                .put("body", caption.trim())
                .put("topic", "Community")
                .put("visibility", "public"),
            token = session.accessToken,
            extraHeaders = mapOf("Prefer" to "return=minimal")
        )
    }

    suspend fun publishImage(uri: Uri, caption: String) = withContext(Dispatchers.IO) {
        val session = requireSession()
        val text = caption.trim()
        require(text.isNotEmpty() && text.length <= 280) {
            "A photo caption must contain 1–280 characters."
        }
        val mimeType = appContext.contentResolver.getType(uri)?.lowercase()
            ?: throw TikoraApiException("TIKORA could not identify this photo.")
        val extension = when (mimeType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            else -> throw TikoraApiException("Choose a JPEG, PNG, WebP or GIF image.")
        }
        val temporaryFile = File(appContext.cacheDir, "tikora-photo-${UUID.randomUUID()}.tmp")
        var uploadedPath: String? = null
        try {
            var copiedBytes = 0L
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw TikoraApiException("TIKORA could not open this photo.")
            input.use { source ->
                temporaryFile.outputStream().buffered().use { destination ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        copiedBytes += count
                        require(copiedBytes <= 250L * 1024L * 1024L) {
                            "Photo uploads must be 250 MB or smaller."
                        }
                        destination.write(buffer, 0, count)
                    }
                }
            }
            require(copiedBytes > 0L) { "Choose a non-empty photo." }
            val path = "posts/${session.user.id}/${UUID.randomUUID()}.$extension"
            uploadStorageObject(path, temporaryFile, mimeType, session)
            uploadedPath = path
            execute(
                "rest/v1/posts", "POST",
                payload = JSONObject()
                    .put("author_id", session.user.id)
                    .put("body", text)
                    .put("topic", "Creator")
                    .put("visibility", "public")
                    .put("media_path", path)
                    .put("media_type", "image")
                    .put("content_format", "photo")
                    .put("status", "published")
                    .put("published_at", java.time.Instant.now().toString()),
                token = session.accessToken,
                extraHeaders = mapOf("Prefer" to "return=minimal")
            )
        } catch (error: Exception) {
            uploadedPath?.let { path ->
                runCatching {
                    execute("storage/v1/object/tikora-media/$path", "DELETE", token = session.accessToken)
                }
            }
            throw error
        } finally {
            temporaryFile.delete()
        }
    }

    suspend fun publishVideo(filePath: String, caption: String, onProgress: (Int) -> Unit = {}) =
        withContext(Dispatchers.IO) {
            val session = requireSession()
            require(caption.trim().isNotEmpty() && caption.trim().length <= 280) {
                "A video caption must contain 1–280 characters."
            }
            val file = File(filePath)
            require(file.exists() && file.length() in 1..(250L * 1024L * 1024L)) {
                "The recorded video is missing or exceeds 250 MB."
            }
            val path = "posts/" + session.user.id + "/" + UUID.randomUUID() + ".mp4"
            uploadStorageObject(path, file, "video/mp4", session)
            try {
                execute(
                    "rest/v1/posts", "POST",
                    payload = JSONObject()
                        .put("author_id", session.user.id)
                        .put("body", caption.trim())
                        .put("topic", "Creator")
                        .put("visibility", "public")
                        .put("media_path", path)
                        .put("media_type", "video")
                        .put("content_format", "short_video")
                        .put("status", "published")
                        .put("published_at", java.time.Instant.now().toString()),
                    token = session.accessToken,
                    extraHeaders = mapOf("Prefer" to "return=minimal")
                )
                onProgress(100)
            } catch (error: Exception) {
                runCatching { execute("storage/v1/object/tikora-media/$path", "DELETE", token = session.accessToken) }
                throw error
            }
        }

    /**
     * Creates or safely rejoins a host LIVE room using TIKORA's current
     * live_rooms trigger, host membership record and livekit-token Edge Function.
     * The client never creates provider credentials or signs a LiveKit token.
     */
    suspend fun prepareLiveRoom(
        title: String,
        mode: String = "camera",
        audience: String = "public"
    ): NativeLiveRoomSession = withContext(Dispatchers.IO) {
        val session = requireSession()
        require(mode in setOf("camera", "audio_only")) { "Unsupported TIKORA LIVE format." }
        require(audience in setOf("public", "followers", "private")) { "Choose a valid LIVE audience." }
        val safeTitle = title.trim().ifBlank { "Live on TIKORA" }.take(120)

        val roomColumns = "id,room_name,title,mode,audience,status,started_at,created_at"
        val activeRows = executeArray(
            "rest/v1/live_rooms", "GET",
            query = mapOf(
                "select" to roomColumns,
                "host_id" to "eq.${session.user.id}",
                "status" to "eq.live",
                "order" to "started_at.desc",
                "limit" to "1"
            ),
            token = session.accessToken
        )
        var roomRow = activeRows.optJSONObject(0)
        val alreadyLive = roomRow != null
        var createdInThisCall = false

        if (roomRow == null) {
            val scheduledRows = executeArray(
                "rest/v1/live_rooms", "GET",
                query = mapOf(
                    "select" to roomColumns,
                    "host_id" to "eq.${session.user.id}",
                    "status" to "eq.scheduled",
                    "order" to "created_at.desc",
                    "limit" to "1"
                ),
                token = session.accessToken
            )
            roomRow = scheduledRows.optJSONObject(0)
        }

        if (roomRow == null) {
            val roomName = "tikora-${session.user.id.take(8)}-${UUID.randomUUID().toString().take(8)}"
            val inserted = executeArray(
                "rest/v1/live_rooms", "POST",
                payload = JSONObject()
                    .put("host_id", session.user.id)
                    .put("room_name", roomName)
                    .put("title", safeTitle)
                    .put("mode", mode)
                    .put("audience", audience)
                    .put("status", "scheduled")
                    .put("started_at", JSONObject.NULL),
                token = session.accessToken,
                extraHeaders = mapOf("Prefer" to "return=representation")
            )
            roomRow = inserted.optJSONObject(0)
                ?: throw TikoraApiException("TIKORA did not return the new LIVE room record.")
            createdInThisCall = true
        }

        val roomId = roomRow.optString("id")
        val roomName = roomRow.optString("room_name")
        if (roomId.isBlank() || roomName.isBlank()) {
            throw TikoraApiException("TIKORA returned an incomplete LIVE room record.")
        }

        try {
            // The Edge Function checks authenticated host membership, creates
            // the provider room if needed, and signs the short-lived publisher token.
            val credentials = execute(
                "functions/v1/livekit-token", "POST",
                payload = JSONObject()
                    .put("roomName", roomName)
                    .put("canPublish", true)
                    .put("connectionId", UUID.randomUUID().toString()),
                token = session.accessToken
            )
            val url = credentials.optString("url")
            val token = credentials.optString("token")
            if (url.isBlank() || token.isBlank()) {
                throw TikoraApiException("The TIKORA LIVE token service returned incomplete credentials.")
            }
            NativeLiveRoomSession(
                roomId = roomId,
                roomName = roomName,
                title = roomRow.optString("title").ifBlank { safeTitle },
                mode = roomRow.optString("mode").ifBlank { mode },
                audience = roomRow.optString("audience").ifBlank { audience },
                liveKitUrl = url,
                liveKitToken = token,
                alreadyLive = alreadyLive
            )
        } catch (error: Exception) {
            if (createdInThisCall) {
                runCatching {
                    execute(
                        "rest/v1/live_rooms", "PATCH",
                        query = mapOf(
                            "id" to "eq.$roomId",
                            "host_id" to "eq.${session.user.id}",
                            "status" to "eq.scheduled"
                        ),
                        payload = JSONObject()
                            .put("status", "ended")
                            .put("ended_at", java.time.Instant.now().toString()),
                        token = session.accessToken
                    )
                }
            }
            throw error
        }
    }

    suspend fun activateLiveRoom(roomId: String) = withContext(Dispatchers.IO) {
        val session = requireSession()
        val activatedAt = java.time.Instant.now().toString()
        val updated = executeArray(
            "rest/v1/live_rooms", "PATCH",
            query = mapOf(
                "id" to "eq.$roomId",
                "host_id" to "eq.${session.user.id}",
                "status" to "eq.scheduled"
            ),
            payload = JSONObject()
                .put("status", "live")
                .put("started_at", activatedAt),
            token = session.accessToken,
            extraHeaders = mapOf("Prefer" to "return=representation")
        )
        if (updated.length() > 0) return@withContext

        val current = executeArray(
            "rest/v1/live_rooms", "GET",
            query = mapOf(
                "select" to "id,status",
                "id" to "eq.$roomId",
                "host_id" to "eq.${session.user.id}",
                "limit" to "1"
            ),
            token = session.accessToken
        ).optJSONObject(0)
        if (current?.optString("status") != "live") {
            throw TikoraApiException("TIKORA could not activate the LIVE room. The room may have been changed by another session.")
        }
    }

    suspend fun endLiveRoom(roomId: String) = withContext(Dispatchers.IO) {
        val session = requireSession()
        execute(
            "rest/v1/live_rooms", "PATCH",
            query = mapOf(
                "id" to "eq.$roomId",
                "host_id" to "eq.${session.user.id}",
                "status" to "eq.live"
            ),
            payload = JSONObject()
                .put("status", "ended")
                .put("ended_at", java.time.Instant.now().toString()),
            token = session.accessToken
        )
    }

    suspend fun abandonScheduledLiveRoom(roomId: String) = withContext(Dispatchers.IO) {
        val session = requireSession()
        execute(
            "rest/v1/live_rooms", "PATCH",
            query = mapOf(
                "id" to "eq.$roomId",
                "host_id" to "eq.${session.user.id}",
                "status" to "eq.scheduled"
            ),
            payload = JSONObject()
                .put("status", "ended")
                .put("ended_at", java.time.Instant.now().toString()),
            token = session.accessToken
        )
    }

    private suspend fun fetchProfile(session: TikoraSession): TikoraUser? {
        val rows = executeArray(
            "rest/v1/profiles", "GET",
            query = mapOf(
                "select" to "id,username,display_name,avatar_url,bio",
                "id" to "eq." + session.user.id,
                "limit" to "1"
            ),
            token = session.accessToken
        )
        val profile = rows.optJSONObject(0) ?: return null
        return session.user.copy(
            username = profile.optString("username", session.user.username),
            displayName = profile.optString("display_name", session.user.displayName),
            avatarUrl = profile.optString("avatar_url").takeIf { it.isNotBlank() && it != "null" },
            bio = profile.optString("bio")
        )
    }

    private suspend fun signedMediaUrl(path: String, session: TikoraSession): String {
        val json = execute(
            "storage/v1/object/sign/tikora-media/$path", "POST",
            payload = JSONObject().put("expiresIn", 3600),
            token = session.accessToken
        )
        val signed = json.optString("signedURL")
        if (signed.isBlank()) throw TikoraApiException("TIKORA Storage did not return a signed media URL.")
        if (signed.startsWith("http")) return signed
        val storageRelative = if (signed.startsWith("/object/")) "/storage/v1" + signed else signed
        return baseUrl!!.resolve(storageRelative)?.toString()
            ?: throw TikoraApiException("Invalid signed media URL.")
    }

    private suspend fun uploadStorageObject(path: String, file: File, mimeType: String, session: TikoraSession) {
        val url = endpoint("storage/v1/object/tikora-media/$path")
        val request = Request.Builder()
            .url(url)
            .header("apikey", anonKey)
            .header("Authorization", "Bearer " + session.accessToken)
            .header("Content-Type", mimeType)
            .header("x-upsert", "false")
            .post(file.asRequestBody(mimeType.toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw TikoraApiException(errorText(response.body?.string()), response.code)
        }
    }

    private suspend fun executeArray(
        path: String,
        method: String,
        query: Map<String, String> = emptyMap(),
        payload: JSONObject? = null,
        token: String? = store.read()?.accessToken,
        extraHeaders: Map<String, String> = emptyMap()
    ): JSONArray = JSONArray(executeText(path, method, query, payload, token, extraHeaders).ifBlank { "[]" })

    private suspend fun execute(
        path: String,
        method: String,
        query: Map<String, String> = emptyMap(),
        payload: JSONObject? = null,
        token: String? = store.read()?.accessToken,
        extraHeaders: Map<String, String> = emptyMap()
    ): JSONObject {
        val text = executeText(path, method, query, payload, token, extraHeaders)
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    private suspend fun executeText(
        path: String,
        method: String,
        query: Map<String, String> = emptyMap(),
        payload: JSONObject? = null,
        token: String? = store.read()?.accessToken,
        extraHeaders: Map<String, String> = emptyMap()
    ): String = withContext(Dispatchers.IO) {
        requireBackend()
        val builder = Request.Builder()
            .url(endpoint(path, query))
            .header("apikey", anonKey)
            .header("Authorization", "Bearer " + (token ?: anonKey))
            .header("Accept", "application/json")
        extraHeaders.forEach { (key, value) -> builder.header(key, value) }
        val body: RequestBody? = payload?.toString()?.toRequestBody("application/json; charset=utf-8".toMediaType())
        when (method.uppercase()) {
            "GET" -> builder.get()
            "POST" -> builder.post(body ?: ByteArray(0).toRequestBody(null))
            "PATCH" -> builder.patch(body ?: ByteArray(0).toRequestBody(null))
            "DELETE" -> builder.delete()
            else -> throw IllegalArgumentException("Unsupported HTTP method: $method")
        }
        client.newCall(builder.build()).execute().use { response ->
            val content = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw TikoraApiException(errorText(content), response.code)
            content
        }
    }

    private fun endpoint(path: String, query: Map<String, String> = emptyMap()): HttpUrl {
        val builder = baseUrl?.newBuilder()?.addPathSegments(path)
            ?: throw TikoraApiException("TIKORA Supabase is not configured in this build.")
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private fun sessionFromAuth(json: JSONObject): TikoraSession {
        val user = json.optJSONObject("user") ?: throw TikoraApiException("Supabase did not return an authenticated user.")
        val metadata = user.optJSONObject("user_metadata") ?: JSONObject()
        val email = user.optString("email").takeIf { it.isNotBlank() && it != "null" }
        val displayName = metadata.optString("display_name").ifBlank {
            metadata.optString("full_name").ifBlank { email?.substringBefore("@") ?: "Tikora member" }
        }
        return TikoraSession(
            accessToken = json.optString("access_token"),
            refreshToken = json.optString("refresh_token"),
            expiresAt = json.optLong("expires_at", System.currentTimeMillis() / 1000 + json.optLong("expires_in", 3600)),
            user = TikoraUser(
                id = user.optString("id"),
                email = email,
                username = metadata.optString("username"),
                displayName = displayName,
                avatarUrl = metadata.optString("avatar_url").takeIf { it.isNotBlank() }
                    ?: metadata.optString("picture").takeIf { it.isNotBlank() }
            )
        )
    }

    private fun JSONObject.toDirectMessage() = DirectMessage(
        id = optString("id"),
        senderId = optString("sender_id"),
        recipientId = optString("recipient_id"),
        body = optString("body"),
        mediaPath = optString("media_path").takeIf { it.isNotBlank() && it != "null" },
        mediaType = optString("media_type").takeIf { it.isNotBlank() && it != "null" },
        createdAt = optString("created_at"),
        readAt = optString("read_at").takeIf { it.isNotBlank() && it != "null" }
    )

    private fun errorText(text: String?): String {
        if (text.isNullOrBlank()) return "The TIKORA service could not complete the request."
        return runCatching {
            val json = JSONObject(text)
            json.optString("message").ifBlank {
                json.optString("msg").ifBlank {
                    json.optString("error_description").ifBlank { json.optString("error").ifBlank { text } }
                }
            }
        }.getOrDefault(text).take(500)
    }

    private fun requireBackend() {
        if (!isConfigured) throw TikoraApiException(
            "TIKORA backend configuration is missing. Set TIKORA_SUPABASE_URL and TIKORA_SUPABASE_ANON_KEY in Gradle properties or CI variables."
        )
    }

    private fun requireSession(): TikoraSession {
        requireBackend()
        return store.read() ?: throw TikoraApiException("Sign in to your TIKORA account to continue.")
    }
}
