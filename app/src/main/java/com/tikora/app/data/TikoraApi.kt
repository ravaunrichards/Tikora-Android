package com.tikora.app.data

import android.content.Context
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
    private val store = SessionStore(context.applicationContext)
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
            val liked = (0 until likedRows.length()).mapNotNull { likedRows.optJSONObject(it)?.optString("post_id") }.toSet()
            val bookmarked = (0 until bookmarkedRows.length()).mapNotNull { bookmarkedRows.optJSONObject(it)?.optString("post_id") }.toSet()
            posts.map { post ->
                post.copy(viewerLiked = post.id in liked, viewerBookmarked = post.id in bookmarked)
            }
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

    suspend fun searchCreators(query: String): List<TikoraProfile> = withContext(Dispatchers.IO) {
        val session = requireSession()
        val rows = executeArray(
            "rest/v1/rpc/search_tikora_creators", "POST",
            payload = JSONObject().put("p_query", query.trim()).put("p_limit", 20),
            token = session.accessToken
        )
        (0 until rows.length()).mapNotNull { index ->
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
        val all = (0 until sent.length()).mapNotNull { sent.optJSONObject(it)?.toDirectMessage() } +
            (0 until received.length()).mapNotNull { received.optJSONObject(it)?.toDirectMessage() }
        all.sortedBy { it.createdAt }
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
