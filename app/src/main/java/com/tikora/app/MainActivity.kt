package com.tikora.app

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.net.Uri
import android.os.SystemClock
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.VideoCall
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.tikora.app.data.FeedPost
import com.tikora.app.data.TikoraApi
import com.tikora.app.data.TikoraComment
import com.tikora.app.data.TikoraProfile
import com.tikora.app.data.TikoraSession
import com.tikora.app.media.TikoraMediaCache
import io.livekit.android.renderer.TextureViewRenderer
import com.tikora.app.live.NativeLiveKitSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import java.io.File

private val TikoraInk = Color(0xFF080A12)
private val TikoraPanel = Color(0xFF151927)
private val TikoraPink = Color(0xFFE94D82)
private val TikoraCyan = Color(0xFF47D7D2)

class MainActivity : FragmentActivity() {
    private val securityPreferences by lazy { getSharedPreferences("tikora_native_security", MODE_PRIVATE) }
    private var appLockEnabled by mutableStateOf(false)
    private var appUnlocked by mutableStateOf(true)
    private var biometricPromptActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appLockEnabled = securityPreferences.getBoolean("app_lock_enabled", false)
        appUnlocked = !appLockEnabled
        window.statusBarColor = android.graphics.Color.rgb(8, 10, 18)
        window.navigationBarColor = android.graphics.Color.rgb(8, 10, 18)
        setContent {
            val factory = remember { TikoraViewModel.Factory(application) }
            val vm: TikoraViewModel = viewModel(factory = factory)
            Box(Modifier.fillMaxSize()) {
                TikoraApp(vm, appLockEnabled, ::changeAppLockEnabled)
                if (appLockEnabled && !appUnlocked) {
                    Box(Modifier.fillMaxSize().background(TikoraInk), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            Text("TIKORA IS LOCKED", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            Text(
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "Authenticate with a strong biometric or secure device credential to continue."
                                else "Authenticate with your strong device biometric to continue.",
                                color = Color.LightGray
                            )
                            Button(onClick = { authenticateForAppLock(onSuccess = { appUnlocked = true }) }) {
                                Text("Unlock TIKORA")
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (appLockEnabled && !appUnlocked) authenticateForAppLock(onSuccess = { appUnlocked = true })
    }

    override fun onPause() {
        if (appLockEnabled) appUnlocked = false
        super.onPause()
    }

    private fun changeAppLockEnabled(enabled: Boolean) {
        if (!enabled) {
            securityPreferences.edit().putBoolean("app_lock_enabled", false).apply()
            appLockEnabled = false
            appUnlocked = true
            Toast.makeText(this, "TIKORA app lock disabled.", Toast.LENGTH_SHORT).show()
            return
        }
        authenticateForAppLock(
            onSuccess = {
                securityPreferences.edit().putBoolean("app_lock_enabled", true).apply()
                appLockEnabled = true
                appUnlocked = true
                Toast.makeText(this, "TIKORA app lock enabled.", Toast.LENGTH_SHORT).show()
            },
            onFailure = {
                Toast.makeText(this, "Set up a strong biometric or secure screen lock on this device before enabling TIKORA app lock.", Toast.LENGTH_LONG).show()
            },
        )
    }

    private fun authenticateForAppLock(onSuccess: () -> Unit, onFailure: (() -> Unit)? = null) {
        if (biometricPromptActive) return
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_STRONG
        }
        if (BiometricManager.from(this).canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            onFailure?.invoke()
            return
        }
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock TIKORA")
            .setSubtitle(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "Use your strong biometric or secure device credential" else "Use your strong device biometric")
            .setAllowedAuthenticators(authenticators)
            .build()
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                biometricPromptActive = false
                onSuccess()
            }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                biometricPromptActive = false
                onFailure?.invoke()
            }
            override fun onAuthenticationFailed() {
                // Keep the app locked; BiometricPrompt allows another attempt.
            }
        })
        biometricPromptActive = true
        prompt.authenticate(promptInfo)
    }
}

data class TikoraUiState(
    val restoring: Boolean = true,
    val session: TikoraSession? = null,
    val feed: List<FeedPost> = emptyList(),
    val feedLoading: Boolean = false,
    val searching: Boolean = false,
    val creators: List<TikoraProfile> = emptyList(),
    val searchPosts: List<FeedPost> = emptyList(),
    val trendingHashtags: List<com.tikora.app.data.TrendingHashtag> = emptyList(),
    val profilePosts: List<FeedPost> = emptyList(),
    val profilePostsLoading: Boolean = false,
    val inboxPeerId: String = "",
    val messages: List<com.tikora.app.data.DirectMessage> = emptyList(),
    val conversations: List<com.tikora.app.data.ChatSummary> = emptyList(),
    val commentsPostId: String? = null,
    val comments: List<TikoraComment> = emptyList(),
    val commentsLoading: Boolean = false,
    val busy: Boolean = false,
    val liveBusy: Boolean = false,
    val liveActive: Boolean = false,
    val liveRoomId: String? = null,
    val liveRoomName: String? = null,
    val liveTitle: String = "",
    val liveMode: String = "camera",
    val liveAudience: String = "public",
    val liveMicrophoneEnabled: Boolean = false,
    val liveCameraEnabled: Boolean = false,
    val notice: String? = null
)

class TikoraViewModel(application: Application) : AndroidViewModel(application) {
    private val api = TikoraApi(application)
    private val nativeLive = NativeLiveKitSession(application, api)
    private val mutableState = MutableStateFlow(TikoraUiState())
    val state = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            val restored = api.restoreSession()
            mutableState.update { it.copy(restoring = false, session = restored) }
            if (restored != null) {
                refreshFeed()
                loadInbox()
            }
        }
    }

    fun signIn(email: String, password: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(busy = true, notice = null) }
            runCatching { api.signIn(email, password) }
                .onSuccess { session ->
                    mutableState.update { it.copy(session = session, busy = false, notice = "Welcome to TIKORA.") }
                    refreshFeed()
                    loadInbox()
                }
                .onFailure { fail(it) }
        }
    }

    fun signUp(email: String, password: String, name: String, username: String, dob: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(busy = true, notice = null) }
            runCatching { api.signUp(email, password, name, username, dob) }
                .onSuccess { session ->
                    mutableState.update {
                        it.copy(
                            session = session,
                            busy = false,
                            notice = if (session == null) "Check your email to confirm your TIKORA account." else "Your TIKORA account is ready."
                        )
                    }
                    if (session != null) {
                        refreshFeed()
                        loadInbox()
                    }
                }
                .onFailure { fail(it) }
        }
    }

    fun refreshFeed(feed: String = "for_you") {
        viewModelScope.launch {
            mutableState.update { it.copy(feedLoading = true, notice = null) }
            runCatching { api.fetchFeed(feed) }
                .onSuccess { posts -> mutableState.update { it.copy(feed = posts, feedLoading = false) } }
                .onFailure { fail(it, feedLoading = false) }
        }
    }

    fun recordView(postId: String, watchMillis: Long) {
        viewModelScope.launch {
            runCatching { api.recordPostView(postId, watchMillis) }
        }
    }

    fun like(post: FeedPost) {
        viewModelScope.launch {
            runCatching { api.togglePostLike(post.id, post.viewerLiked) }
                .onSuccess {
                    mutableState.update { current ->
                        current.copy(feed = current.feed.map {
                            if (it.id == post.id) it.copy(
                                viewerLiked = !post.viewerLiked,
                                likesCount = (it.likesCount + if (post.viewerLiked) -1 else 1).coerceAtLeast(0)
                            ) else it
                        })
                    }
                }
                .onFailure { fail(it) }
        }
    }

    fun bookmark(post: FeedPost) {
        viewModelScope.launch {
            runCatching { api.toggleBookmark(post.id, post.viewerBookmarked) }
                .onSuccess {
                    mutableState.update { current ->
                        current.copy(feed = current.feed.map {
                            if (it.id == post.id) it.copy(viewerBookmarked = !post.viewerBookmarked) else it
                        })
                    }
                }
                .onFailure { fail(it) }
        }
    }

    fun repost(post: FeedPost) {
        viewModelScope.launch {
            runCatching { api.toggleRepost(post.id, post.viewerReposted) }
                .onSuccess {
                    mutableState.update { current ->
                        current.copy(feed = current.feed.map {
                            if (it.id == post.id) it.copy(
                                viewerReposted = !post.viewerReposted,
                                repostsCount = (it.repostsCount + if (post.viewerReposted) -1 else 1).coerceAtLeast(0)
                            ) else it
                        })
                    }
                }
                .onFailure { fail(it) }
        }
    }

    fun loadComments(postId: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(commentsPostId = postId, commentsLoading = true, comments = emptyList()) }
            runCatching { api.loadComments(postId) }
                .onSuccess { rows ->
                    mutableState.update { it.copy(commentsPostId = postId, commentsLoading = false, comments = rows) }
                }
                .onFailure { error ->
                    mutableState.update { it.copy(commentsLoading = false, notice = error.message ?: "Comments could not be loaded.") }
                }
        }
    }

    fun comment(postId: String, text: String, done: () -> Unit) {
        viewModelScope.launch {
            runCatching { api.addComment(postId, text) }
                .onSuccess {
                    mutableState.update { current ->
                        current.copy(
                            feed = current.feed.map { if (it.id == postId) it.copy(commentsCount = it.commentsCount + 1) else it },
                            notice = "Comment published."
                        )
                    }
                    runCatching { api.loadComments(postId) }.onSuccess { rows ->
                        mutableState.update { current -> current.copy(commentsPostId = postId, comments = rows) }
                    }
                    done()
                }
                .onFailure { fail(it) }
        }
    }

    fun loadTrendingHashtags() {
        viewModelScope.launch {
            runCatching { api.loadTrendingHashtags() }
                .onSuccess { rows -> mutableState.update { it.copy(trendingHashtags = rows) } }
                .onFailure { error ->
                    mutableState.update { it.copy(notice = error.message ?: "Trending hashtags could not be loaded.") }
                }
        }
    }

    fun searchCreators(query: String) {
        if (query.trim().length < 2) {
            mutableState.update { it.copy(creators = emptyList(), searchPosts = emptyList(), searching = false) }
            return
        }
        viewModelScope.launch {
            mutableState.update { it.copy(searching = true) }
            val creatorsResult = runCatching { api.searchCreators(query) }
            val postsResult = runCatching { api.searchPosts(query) }
            if (creatorsResult.isFailure && postsResult.isFailure) {
                fail(creatorsResult.exceptionOrNull() ?: postsResult.exceptionOrNull() ?: IllegalStateException("Search failed."), searching = false)
                return@launch
            }
            mutableState.update { current ->
                current.copy(
                    creators = creatorsResult.getOrDefault(emptyList()),
                    searchPosts = postsResult.getOrDefault(emptyList()),
                    searching = false,
                    notice = if (creatorsResult.isFailure || postsResult.isFailure) "Some discovery results could not be loaded." else current.notice
                )
            }
        }
    }

    fun reportUser(userId: String, reason: String, details: String) {
        viewModelScope.launch {
            runCatching { api.reportUser(userId, reason, details, "native_android_discover") }
                .onSuccess {
                    mutableState.update { it.copy(notice = "Your report was submitted to TIKORA safety review.") }
                }
                .onFailure { fail(it) }
        }
    }

    fun followCreator(creator: TikoraProfile) {
        viewModelScope.launch {
            runCatching { api.requestFollow(creator.id) }
                .onSuccess { result ->
                    mutableState.update { current ->
                        current.copy(
                            creators = current.creators.map {
                                if (it.id == creator.id) it.copy(
                                    isFollowing = result == "following",
                                    followRequested = result == "requested"
                                ) else it
                            },
                            notice = if (result == "requested") "Follow request sent." else "You are now following @${creator.username}."
                        )
                    }
                }
                .onFailure { fail(it) }
        }
    }

    fun unfollowCreator(creator: TikoraProfile) {
        viewModelScope.launch {
            runCatching { api.unfollow(creator.id) }
                .onSuccess {
                    mutableState.update { current ->
                        current.copy(
                            creators = current.creators.map {
                                if (it.id == creator.id) it.copy(isFollowing = false, followRequested = false) else it
                            },
                            notice = "You unfollowed @${creator.username}."
                        )
                    }
                }
                .onFailure { fail(it) }
        }
    }

    fun loadProfilePosts() {
        viewModelScope.launch {
            mutableState.update { it.copy(profilePostsLoading = true) }
            runCatching { api.loadOwnPosts() }
                .onSuccess { posts ->
                    mutableState.update { it.copy(profilePosts = posts, profilePostsLoading = false) }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(profilePostsLoading = false, notice = error.message ?: "Your posts could not be loaded.")
                    }
                }
        }
    }

    fun saveProfile(displayName: String, username: String, bio: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(busy = true) }
            runCatching { api.updateProfile(displayName, username, bio) }
                .onSuccess { profile ->
                    mutableState.update { current ->
                        current.copy(
                            session = current.session?.copy(user = profile),
                            busy = false,
                            notice = "Your TIKORA profile has been updated."
                        )
                    }
                }
                .onFailure { error ->
                    mutableState.update { it.copy(busy = false, notice = error.message ?: "Profile update failed.") }
                }
        }
    }

    fun loadInbox() {
        viewModelScope.launch {
            runCatching { api.loadConversations() }
                .onSuccess { rows -> mutableState.update { it.copy(conversations = rows) } }
                .onFailure { fail(it) }
        }
    }

    fun openConversation(peerId: String) {
        val id = peerId.trim()
        if (id.isBlank()) return
        mutableState.update { it.copy(inboxPeerId = id, messages = emptyList()) }
        viewModelScope.launch {
            runCatching { api.markConversationRead(id) }
            runCatching { api.loadDirectMessages(id) }
                .onSuccess { messages ->
                    mutableState.update { current ->
                        current.copy(
                            messages = messages,
                            conversations = current.conversations.map {
                                if (it.peerId == id) it.copy(unreadCount = 0) else it
                            }
                        )
                    }
                    loadInbox()
                }
                .onFailure { fail(it) }
        }
    }

    fun sendMessage(text: String) {
        val peerId = mutableState.value.inboxPeerId
        if (peerId.isBlank()) return
        viewModelScope.launch {
            runCatching { api.sendDirectMessage(peerId, text) }
                .onSuccess { message ->
                    mutableState.update { it.copy(messages = it.messages + message, notice = "Message sent.") }
                    loadInbox()
                }
                .onFailure { fail(it) }
        }
    }

    fun sendAttachment(peerId: String, uri: Uri) {
        if (peerId.isBlank()) return
        viewModelScope.launch {
            runCatching { api.sendDirectMessageAttachment(peerId, uri) }
                .onSuccess { attachment ->
                    mutableState.update {
                        it.copy(messages = it.messages + attachment, notice = "Attachment sent.")
                    }
                    loadInbox()
                }
                .onFailure { fail(it) }
        }
    }

    fun publishText(text: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(busy = true) }
            runCatching { api.publishTextPost(text) }
                .onSuccess {
                    mutableState.update { it.copy(busy = false, notice = "Your post was published.") }
                    refreshFeed()
                }
                .onFailure { fail(it, busy = false) }
        }
    }

    fun publishImage(uri: Uri, caption: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(busy = true) }
            runCatching { api.publishImage(uri, caption) }
                .onSuccess {
                    mutableState.update { it.copy(busy = false, notice = "Your photo was published.") }
                    refreshFeed()
                }
                .onFailure { fail(it, busy = false) }
        }
    }

    fun publishVideo(path: String, caption: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(busy = true) }
            runCatching { api.publishVideo(path, caption) }
                .onSuccess {
                    mutableState.update { it.copy(busy = false, notice = "Your video was published.") }
                    refreshFeed()
                }
                .onFailure { fail(it, busy = false) }
        }
    }

    fun startLive(title: String, mode: String, audience: String) {
        viewModelScope.launch {
            mutableState.update { it.copy(liveBusy = true, notice = null) }
            runCatching { nativeLive.start(title, mode, audience) }
                .onSuccess { live ->
                    mutableState.update { it.copy(
                        liveBusy = false,
                        liveActive = true,
                        liveRoomId = live.roomId,
                        liveRoomName = live.roomName,
                        liveTitle = live.title,
                        liveMode = live.mode,
                        liveAudience = live.audience,
                        liveMicrophoneEnabled = live.microphoneEnabled,
                        liveCameraEnabled = live.cameraEnabled,
                        notice = "Your TIKORA LIVE is connected."
                    ) }
                }
                .onFailure { error ->
                    mutableState.update { it.copy(liveBusy = false, notice = error.message ?: "TIKORA could not start LIVE.") }
                }
        }
    }

    fun attachLiveCameraRenderer(renderer: TextureViewRenderer): Boolean =
        nativeLive.attachLocalCameraRenderer(renderer)

    fun detachLiveCameraRenderer(renderer: TextureViewRenderer) =
        nativeLive.detachLocalCameraRenderer(renderer)

    fun toggleLiveMicrophone() {
        val enabled = !mutableState.value.liveMicrophoneEnabled
        viewModelScope.launch {
            runCatching { nativeLive.setMicrophoneEnabled(enabled) }
                .onSuccess { actual -> mutableState.update { it.copy(liveMicrophoneEnabled = actual) } }
                .onFailure { error -> mutableState.update { it.copy(notice = error.message ?: "Microphone control failed.") } }
        }
    }

    fun toggleLiveCamera() {
        val enabled = !mutableState.value.liveCameraEnabled
        viewModelScope.launch {
            runCatching { nativeLive.setCameraEnabled(enabled) }
                .onSuccess { actual -> mutableState.update { it.copy(liveCameraEnabled = actual) } }
                .onFailure { error -> mutableState.update { it.copy(notice = error.message ?: "Camera control failed.") } }
        }
    }

    fun endLive() {
        viewModelScope.launch {
            mutableState.update { it.copy(liveBusy = true) }
            val result = runCatching { nativeLive.end() }
            mutableState.update {
                it.copy(
                    liveBusy = false,
                    liveActive = false,
                    liveRoomId = null,
                    liveRoomName = null,
                    liveTitle = "",
                    liveMicrophoneEnabled = false,
                    liveCameraEnabled = false,
                    notice = result.exceptionOrNull()?.message ?: "Your TIKORA LIVE has ended."
                )
            }
        }
    }

    override fun onCleared() {
        nativeLive.disconnectForLifecycle()
        super.onCleared()
    }

    fun signOut() {
        viewModelScope.launch {
            runCatching { nativeLive.end() }
            api.signOut()
            mutableState.value = TikoraUiState(restoring = false)
        }
    }

    fun clearNotice() = mutableState.update { it.copy(notice = null) }

    private fun fail(error: Throwable, feedLoading: Boolean? = null, searching: Boolean? = null, busy: Boolean? = null) {
        mutableState.update {
            it.copy(
                feedLoading = feedLoading ?: it.feedLoading,
                searching = searching ?: it.searching,
                busy = busy ?: false,
                notice = error.message ?: "TIKORA could not complete that action."
            )
        }
    }

    class Factory(private val app: Application) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
            TikoraViewModel(app) as T
    }
}

private enum class MainTab(val label: String) {
    HOME("Home"), DISCOVER("Discover"), CREATE("Create"), INBOX("Inbox"), PROFILE("Profile"), SETTINGS("Settings")
}

@Composable
private fun TikoraApp(vm: TikoraViewModel, appLockEnabled: Boolean, onToggleAppLock: (Boolean) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.HOME.name) }
    val context = LocalContext.current

    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = TikoraPink,
            secondary = TikoraCyan,
            background = TikoraInk,
            surface = TikoraPanel
        )
    ) {
        Surface(Modifier.fillMaxSize(), color = TikoraInk) {
            when {
                state.restoring -> CenterMessage("TIKORA", "Restoring your secure session…")
                state.session == null -> SignInScreen(
                    configured = TikoraApi(context).isConfigured,
                    busy = state.busy,
                    notice = state.notice,
                    onSignIn = vm::signIn,
                    onSignUp = vm::signUp,
                    onDismissNotice = vm::clearNotice
                )
                else -> Scaffold(
                    containerColor = TikoraInk,
                    bottomBar = {
                        NavigationBar(containerColor = TikoraPanel, contentColor = Color.White) {
                            MainTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = selectedTab == tab.name,
                                    onClick = { selectedTab = tab.name },
                                    icon = {
                                        when (tab) {
                                            MainTab.HOME -> Icon(Icons.Default.Home, null)
                                            MainTab.DISCOVER -> Icon(Icons.Default.Search, null)
                                            MainTab.CREATE -> Icon(Icons.Default.CameraAlt, null)
                                            MainTab.INBOX -> Icon(Icons.Default.ChatBubble, null)
                                            MainTab.PROFILE -> Icon(Icons.Default.Person, null)
                                            MainTab.SETTINGS -> Icon(Icons.Default.Settings, null)
                                        }
                                    },
                                    label = { Text(tab.label, fontSize = 10.sp) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = TikoraPink,
                                        selectedTextColor = Color.White,
                                        indicatorColor = Color(0xFF303044),
                                        unselectedIconColor = Color.LightGray,
                                        unselectedTextColor = Color.LightGray
                                    )
                                )
                            }
                        }
                    }
                ) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        when (MainTab.valueOf(selectedTab)) {
                            MainTab.HOME -> HomeFeedScreen(state, vm)
                            MainTab.DISCOVER -> DiscoverScreen(state, vm)
                            MainTab.CREATE -> CreateScreen(state, vm)
                            MainTab.INBOX -> InboxScreen(state, vm)
                            MainTab.PROFILE -> ProfileScreen(state, vm)
                            MainTab.SETTINGS -> NativeSettingsDeviceScreen(onNavigateTab = { tab -> selectedTab = tab }, appLockEnabled = appLockEnabled, onToggleAppLock = onToggleAppLock)
                        }
                    }
                }
            }
            state.notice?.let { notice ->
                AlertDialog(
                    onDismissRequest = vm::clearNotice,
                    title = { Text("TIKORA") },
                    text = { Text(notice) },
                    confirmButton = { TextButton(onClick = vm::clearNotice) { Text("OK") } },
                    containerColor = TikoraPanel,
                    titleContentColor = Color.White,
                    textContentColor = Color.White
                )
            }
        }
    }
}

@Composable
private fun CenterMessage(title: String, subtitle: String) {
    Box(Modifier.fillMaxSize().background(TikoraInk), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Black, letterSpacing = 2.sp)
            CircularProgressIndicator(color = TikoraPink)
            Text(subtitle, color = Color.LightGray)
        }
    }
}

@Composable
private fun SignInScreen(
    configured: Boolean,
    busy: Boolean,
    notice: String?,
    onSignIn: (String, String) -> Unit,
    onSignUp: (String, String, String, String, String) -> Unit,
    onDismissNotice: () -> Unit
) {
    var createAccount by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var displayName by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var dateOfBirth by rememberSaveable { mutableStateOf("") }

    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF17182D), TikoraInk))), contentAlignment = Alignment.Center) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text("TIKORA", fontSize = 38.sp, fontWeight = FontWeight.Black, color = Color.White, letterSpacing = 3.sp)
            Text("Create. Connect. Go LIVE.", color = TikoraCyan, fontSize = 14.sp)
            Spacer(Modifier.height(12.dp))
            if (createAccount) {
                OutlinedTextField(displayName, { displayName = it }, label = { Text("Display name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(dateOfBirth, { dateOfBirth = it }, label = { Text("Date of birth (YYYY-MM-DD)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            OutlinedTextField(email, { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(password, { password = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (!configured) {
                Text(
                    "Backend not configured in this build. Set TIKORA_SUPABASE_URL and TIKORA_SUPABASE_ANON_KEY in CI/local Gradle properties.",
                    color = Color(0xFFFFC36B),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(
                onClick = {
                    if (createAccount) onSignUp(email, password, displayName, username, dateOfBirth)
                    else onSignIn(email, password)
                },
                enabled = configured && !busy && email.contains("@") && password.length >= 8 &&
                    (!createAccount || (displayName.isNotBlank() && username.length >= 3 && dateOfBirth.matches(Regex("\\d{4}-\\d{2}-\\d{2}")))),
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = TikoraPink)
            ) {
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
                else Text(if (createAccount) "Create account" else "Sign in", color = Color.White)
            }
            TextButton(onClick = { createAccount = !createAccount }) {
                Text(if (createAccount) "Already have an account? Sign in" else "Create a TIKORA account", color = TikoraCyan)
            }
            if (!notice.isNullOrBlank()) {
                Text(notice, color = Color(0xFFFFC36B))
                TextButton(onClick = onDismissNotice) { Text("Dismiss") }
            }
        }
    }
}

@Composable
private fun HomeFeedScreen(state: TikoraUiState, vm: TikoraViewModel) {
    var feedTab by rememberSaveable { mutableStateOf("for_you") }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { state.feed.size.coerceAtLeast(1) })
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().background(Color(0xDD080A12)).padding(horizontal = 18.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("following", "for_you", "friends").forEach { kind ->
                Text(
                    text = when (kind) { "for_you" -> "For You"; "following" -> "Following"; else -> "Friends" },
                    color = if (feedTab == kind) Color.White else Color.Gray,
                    fontWeight = if (feedTab == kind) FontWeight.Bold else FontWeight.Normal,
                    modifier = Modifier.clickable {
                        feedTab = kind
                        vm.refreshFeed(kind)
                    }.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }
        Box(Modifier.fillMaxSize()) {
            when {
                state.feedLoading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = TikoraPink)
                state.feed.isEmpty() -> Column(
                    Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Your feed is ready for its first stories.", color = Color.White, fontWeight = FontWeight.Bold)
                    Text("Follow creators and publish videos to build your For You experience.", color = Color.LightGray)
                    Button(onClick = { vm.refreshFeed(feedTab) }) { Text("Refresh feed") }
                }
                else -> VerticalPager(
                    state = pagerState,
                    modifier = Modifier.fillMaxSize(),
                    key = { index -> state.feed[index].id }
                ) { page ->
                    val post = state.feed[page]
                    FeedPostScreen(
                        post = post,
                        isCurrent = page == pagerState.currentPage,
                        comments = if (state.commentsPostId == post.id) state.comments else emptyList(),
                        commentsLoading = state.commentsPostId == post.id && state.commentsLoading,
                        onLoadComments = { vm.loadComments(post.id) },
                        onRecordView = { watched -> vm.recordView(post.id, watched) },
                        onLike = { vm.like(post) },
                        onBookmark = { vm.bookmark(post) },
                        onRepost = { vm.repost(post) },
                        onShare = {
                            val shareText = buildString {
                                append("Shared from TIKORA by @")
                                append(post.username)
                                if (post.body.isNotBlank()) {
                                    append("\n")
                                    append(post.body)
                                }
                            }
                            val sendIntent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(android.content.Intent.EXTRA_TEXT, shareText)
                            }
                            context.startActivity(android.content.Intent.createChooser(sendIntent, "Share TIKORA post"))
                        },
                        onComment = { text -> vm.comment(post.id, text) {} }
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedPostScreen(
    post: FeedPost,
    isCurrent: Boolean,
    comments: List<TikoraComment>,
    commentsLoading: Boolean,
    onLoadComments: () -> Unit,
    onRecordView: (Long) -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    onRepost: () -> Unit,
    onShare: () -> Unit,
    onComment: (String) -> Unit
) {
    var commentOpen by rememberSaveable(post.id) { mutableStateOf(false) }
    var commentText by rememberSaveable(post.id) { mutableStateOf("") }
    LaunchedEffect(commentOpen, post.id) {
        if (commentOpen) onLoadComments()
    }
    LaunchedEffect(post.id, isCurrent) {
        if (isCurrent) {
            val startedAt = SystemClock.elapsedRealtime()
            try {
                awaitCancellation()
            } finally {
                onRecordView(SystemClock.elapsedRealtime() - startedAt)
            }
        }
    }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF242840), Color(0xFF080A12))))) {
        if (post.mediaType == "video" && !post.mediaUrl.isNullOrBlank()) {
            NativeVideoPlayer(post.mediaUrl, Modifier.fillMaxSize(), isPlaying = isCurrent)
        } else if (post.mediaType == "image" && !post.mediaUrl.isNullOrBlank()) {
            AsyncImage(model = post.mediaUrl, contentDescription = "Photo post by @" + post.username, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(horizontal = 38.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(post.body, color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
            }
        }
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth(0.78f).padding(start = 16.dp, end = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text("@" + post.username, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            if (post.body.isNotBlank()) Text(post.body, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text("#" + post.topic.replace(" ", ""), color = Color.White.copy(alpha = .82f), fontSize = 12.sp)
        }
        Column(
            Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(17.dp)
        ) {
            ActionIcon(if (post.viewerLiked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder, post.likesCount.toString(), onLike, if (post.viewerLiked) TikoraPink else Color.White)
            ActionIcon(Icons.Default.ChatBubble, post.commentsCount.toString(), { commentOpen = true })
            ActionIcon(Icons.Default.Repeat, post.repostsCount.toString(), onRepost, if (post.viewerReposted) TikoraCyan else Color.White)
            ActionIcon(if (post.viewerBookmarked) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder, "Save", onBookmark)
            ActionIcon(Icons.Default.Share, "Share", onShare)
        }
    }
    if (commentOpen) {
        AlertDialog(
            onDismissRequest = { commentOpen = false },
            title = { Text("Comments • ${post.commentsCount}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when {
                        commentsLoading -> Box(Modifier.fillMaxWidth().height(72.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = TikoraPink)
                        }
                        comments.isEmpty() -> Text("No comments yet. Start the conversation.", color = Color.LightGray)
                        else -> LazyColumn(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(comments, key = { it.id }) { comment ->
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(comment.displayName + "  @" + comment.username, color = TikoraCyan, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                    Text(comment.body, color = Color.White)
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = commentText,
                        onValueChange = { if (it.length <= 500) commentText = it },
                        label = { Text("Write a comment") },
                        supportingText = { Text(commentText.length.toString() + "/500") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (commentText.isNotBlank()) onComment(commentText)
                    commentText = ""
                }, enabled = commentText.isNotBlank()) { Text("Post") }
            },
            dismissButton = { TextButton(onClick = { commentOpen = false }) { Text("Close") } },
            containerColor = TikoraPanel
        )
    }
}

@Composable
private fun ActionIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit, tint: Color = Color.White) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick).padding(4.dp)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(31.dp))
        Text(label, color = Color.White, fontSize = 11.sp)
    }
}

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
@Composable
private fun NativeVideoPlayer(url: String, modifier: Modifier = Modifier, isPlaying: Boolean) {
    val context = LocalContext.current
    val player = remember(url) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(TikoraMediaCache.dataSourceFactory(context)))
            .build().apply {
            setMediaItem(MediaItem.fromUri(url))
            repeatMode = ExoPlayer.REPEAT_MODE_ONE
            playWhenReady = isPlaying
            prepare()
        }
    }
    LaunchedEffect(player, isPlaying) {
        player.playWhenReady = isPlaying
        if (isPlaying) player.play() else player.pause()
    }
    DisposableEffect(player) { onDispose { player.release() } }
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            PlayerView(ctx).apply {
                this.player = player
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            }
        },
        update = { it.player = player }
    )
}

@Composable
private fun DiscoverScreen(state: TikoraUiState, vm: TikoraViewModel) {
    var query by rememberSaveable { mutableStateOf("") }
    var reportingCreator by remember { mutableStateOf<TikoraProfile?>(null) }
    var reportReason by rememberSaveable { mutableStateOf("Spam or unwanted messages") }
    var reportDetails by rememberSaveable { mutableStateOf("") }
    val reportReasons = listOf(
        "Spam or unwanted messages",
        "Harassment or bullying",
        "Hate or abusive content",
        "Impersonation",
        "Scam or fraud",
        "Other safety concern"
    )
    LaunchedEffect(Unit) { vm.loadTrendingHashtags() }
    Column(Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Discover", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it; vm.searchCreators(it) },
            modifier = Modifier.fillMaxWidth(),
            leadingIcon = { Icon(Icons.Default.Search, null) },
            placeholder = { Text("Search creators, posts and hashtags") },
            singleLine = true
        )
        if (query.isBlank() && state.trendingHashtags.isNotEmpty()) {
            Text("Trending this week", color = TikoraCyan, fontWeight = FontWeight.Bold)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.trendingHashtags, key = { it.hashtag }) { trend ->
                    AssistChip(
                        onClick = {
                            query = "#" + trend.hashtag
                            vm.searchCreators(query)
                        },
                        label = { Text("#" + trend.hashtag + " · " + trend.postCount) }
                    )
                }
            }
        }
        if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth(), color = TikoraPink)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.creators.isNotEmpty()) {
                item { Text("Creators", color = TikoraCyan, fontWeight = FontWeight.Bold) }
                items(state.creators, key = { it.id }) { creator ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(TikoraPanel).padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!creator.avatarUrl.isNullOrBlank()) {
                            AsyncImage(model = creator.avatarUrl, contentDescription = creator.displayName, modifier = Modifier.size(44.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                        } else {
                            Box(Modifier.size(44.dp).clip(CircleShape).background(Brush.linearGradient(listOf(TikoraPink, TikoraCyan))), contentAlignment = Alignment.Center) {
                                Text(creator.displayName.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        Column(Modifier.padding(start = 12.dp).weight(1f)) {
                            Text(creator.displayName, color = Color.White, fontWeight = FontWeight.Bold)
                            Text("@" + creator.username, color = Color.LightGray, fontSize = 12.sp)
                            if (creator.bio.isNotBlank()) Text(creator.bio, color = Color.Gray, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            when {
                                creator.followRequested -> OutlinedButton(onClick = {}, enabled = false) { Text("Requested") }
                                creator.isFollowing -> OutlinedButton(onClick = { vm.unfollowCreator(creator) }) { Text("Following") }
                                else -> Button(onClick = { vm.followCreator(creator) }) { Text("Follow") }
                            }
                            TextButton(onClick = {
                                reportingCreator = creator
                                reportReason = "Spam or unwanted messages"
                                reportDetails = ""
                            }) { Text("Report", color = Color(0xFFFF9B9B), fontSize = 11.sp) }
                        }
                    }
                }
            }
            if (state.searchPosts.isNotEmpty()) {
                item { Text("Posts and videos", color = TikoraCyan, fontWeight = FontWeight.Bold) }
                items(state.searchPosts, key = { it.id }) { post ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(TikoraPanel).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!post.mediaUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = post.mediaUrl,
                                contentDescription = "Post media by @" + post.username,
                                modifier = Modifier.size(width = 72.dp, height = 94.dp).clip(RoundedCornerShape(10.dp)),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Box(Modifier.size(72.dp, 94.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF303449)), contentAlignment = Alignment.Center) {
                                Text("T", color = TikoraCyan, fontWeight = FontWeight.Black, fontSize = 24.sp)
                            }
                        }
                        Column(Modifier.padding(start = 12.dp).weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("@" + post.username, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(post.body, color = Color.LightGray, fontSize = 12.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text("${post.likesCount} likes  •  ${post.viewsCount} views", color = Color.Gray, fontSize = 11.sp)
                        }
                    }
                }
            }
            if (query.trim().length >= 2 && !state.searching && state.creators.isEmpty() && state.searchPosts.isEmpty()) {
                item { Text("No matching TIKORA creators or posts were found.", color = Color.Gray) }
            }
        }
    }
    reportingCreator?.let { creator ->
        AlertDialog(
            onDismissRequest = { reportingCreator = null },
            title = { Text("Report @${creator.username}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("Choose the reason for your report.", color = Color.LightGray, fontSize = 12.sp)
                    reportReasons.forEach { reason ->
                        Row(
                            Modifier.fillMaxWidth().clickable { reportReason = reason },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = reportReason == reason, onClick = { reportReason = reason })
                            Text(reason, color = Color.White, fontSize = 13.sp)
                        }
                    }
                    OutlinedTextField(
                        value = reportDetails,
                        onValueChange = { if (it.length <= 2000) reportDetails = it },
                        label = { Text("Details (optional)") },
                        minLines = 2,
                        supportingText = { Text("${reportDetails.length}/2000") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.reportUser(creator.id, reportReason, reportDetails)
                    reportingCreator = null
                }) { Text("Submit report") }
            },
            dismissButton = {
                TextButton(onClick = { reportingCreator = null }) { Text("Cancel") }
            },
            containerColor = TikoraPanel
        )
    }
}

@Composable
private fun CreateScreen(state: TikoraUiState, vm: TikoraViewModel) {
    var caption by rememberSaveable { mutableStateOf("") }
    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    var recordedPath by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedPhotoUri by remember { mutableStateOf<Uri?>(null) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        selectedPhotoUri = uri
    }
    var showLiveSetup by rememberSaveable { mutableStateOf(false) }
    var liveTitle by rememberSaveable { mutableStateOf("") }
    var liveMode by rememberSaveable { mutableStateOf("camera") }
    var liveAudience by rememberSaveable { mutableStateOf("public") }
    val context = LocalContext.current
    val livePermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val microphoneGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val cameraGranted = liveMode != "camera" ||
            grants[Manifest.permission.CAMERA] == true ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (microphoneGranted && cameraGranted) {
            vm.startLive(liveTitle, liveMode, liveAudience)
            showLiveSetup = false
        }
    }
    if (state.liveActive) {
        LiveControlScreen(state, vm)
        return
    }
    if (cameraOpen) {
        CameraRecordScreen(
            onClose = { cameraOpen = false },
            onRecorded = { path -> recordedPath = path; cameraOpen = false }
        )
        return
    }
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(15.dp)
    ) {
        Text("Create", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
        Text("Native camera capture and publishing", color = Color.LightGray)
        Button(
            onClick = { showLiveSetup = !showLiveSetup },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB52657))
        ) {
            Icon(Icons.Default.VideoCall, null)
            Spacer(Modifier.width(8.dp))
            Text(if (showLiveSetup) "Close LIVE setup" else "Go LIVE")
        }
        if (showLiveSetup) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = TikoraPanel)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Set up your LIVE", color = Color.White, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = liveTitle,
                        onValueChange = { if (it.length <= 120) liveTitle = it },
                        label = { Text("LIVE title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Format", color = Color.LightGray)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = liveMode == "camera",
                            onClick = { liveMode = "camera" },
                            label = { Text("Camera") }
                        )
                        FilterChip(
                            selected = liveMode == "audio_only",
                            onClick = { liveMode = "audio_only" },
                            label = { Text("Audio only") }
                        )
                    }
                    Text("Audience", color = Color.LightGray)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("public", "followers", "private").forEach { value ->
                            FilterChip(
                                selected = liveAudience == value,
                                onClick = { liveAudience = value },
                                label = { Text(value.replaceFirstChar { it.uppercase() }) }
                            )
                        }
                    }
                    Button(
                        onClick = {
                            val needsMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            val needsCamera = liveMode != "camera" ||
                                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                            if (needsMic && needsCamera) {
                                vm.startLive(liveTitle, liveMode, liveAudience)
                                showLiveSetup = false
                            } else {
                                val permissions = buildList {
                                    if (!needsMic) add(Manifest.permission.RECORD_AUDIO)
                                    if (!needsCamera) add(Manifest.permission.CAMERA)
                                }.toTypedArray()
                                livePermissions.launch(permissions)
                            }
                        },
                        enabled = !state.liveBusy,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = TikoraPink)
                    ) {
                        if (state.liveBusy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        else Text("Start TIKORA LIVE")
                    }
                    Text(
                        "TIKORA verifies host access and requests a short-lived publishing token from its existing Supabase LiveKit service.",
                        color = Color.Gray,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        Button(
            onClick = { cameraOpen = true },
            modifier = Modifier.fillMaxWidth().height(54.dp),
            colors = ButtonDefaults.buttonColors(containerColor = TikoraPink)
        ) {
            Icon(Icons.Default.CameraAlt, null)
            Spacer(Modifier.width(8.dp))
            Text("Open camera")
        }
        OutlinedButton(
            onClick = { photoPicker.launch("image/*") },
            modifier = Modifier.fillMaxWidth().height(50.dp)
        ) {
            Icon(Icons.Default.CameraAlt, null)
            Spacer(Modifier.width(8.dp))
            Text("Choose photo")
        }
        selectedPhotoUri?.let { uri ->
            AsyncImage(
                model = uri,
                contentDescription = "Selected TIKORA photo",
                modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp)
                    .clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.Crop
            )
            TextButton(onClick = { selectedPhotoUri = null }) {
                Text("Remove selected photo", color = Color(0xFFFF9B9B))
            }
        }
        recordedPath?.let {
            Text("Video recorded and ready to publish.", color = TikoraCyan)
        }
        OutlinedTextField(
            value = caption,
            onValueChange = { if (it.length <= 280) caption = it },
            label = { Text("Caption or text post") },
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            supportingText = { Text(caption.length.toString() + "/280") }
        )
        Button(
            onClick = {
                when {
                    recordedPath != null -> vm.publishVideo(recordedPath!!, caption)
                    selectedPhotoUri != null -> vm.publishImage(selectedPhotoUri!!, caption)
                    else -> vm.publishText(caption)
                }
                caption = ""
                recordedPath = null
                selectedPhotoUri = null
            },
            enabled = !state.busy && caption.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (state.busy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            else Text(when { recordedPath != null -> "Publish video"; selectedPhotoUri != null -> "Publish photo"; else -> "Publish text post" })
        }
        Text(
            "TIKORA saves media to its existing private Supabase storage bucket and creates a post through the existing API.",
            color = Color.Gray,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun LiveControlScreen(state: TikoraUiState, vm: TikoraViewModel) {
    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("TIKORA LIVE", color = TikoraPink, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text(state.liveTitle.ifBlank { "Live on TIKORA" }, color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        if (state.liveMode == "camera") {
            AndroidView(
                factory = { context ->
                    TextureViewRenderer(context).also { renderer ->
                        vm.attachLiveCameraRenderer(renderer)
                    }
                },
                modifier = Modifier.fillMaxWidth().height(360.dp)
                    .clip(RoundedCornerShape(18.dp)),
                update = {},
                onRelease = { renderer -> vm.detachLiveCameraRenderer(renderer) }
            )
        } else {
            Box(
                Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(18.dp))
                    .background(TikoraPanel),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Icon(Icons.Default.VideoCall, contentDescription = null, tint = TikoraCyan, modifier = Modifier.size(44.dp))
                    Text("Audio-only LIVE", color = Color.White, fontWeight = FontWeight.Bold)
                    Text("Your microphone is publishing to the LIVE room.", color = Color.LightGray, fontSize = 12.sp)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFE94D82)))
            Text("CONNECTED • ${state.liveMode.replace('_', ' ')} • ${state.liveAudience}", color = TikoraCyan, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        Text("Room: ${state.liveRoomName.orEmpty()}", color = Color.LightGray, fontSize = 12.sp)
        Text("Room ID: ${state.liveRoomId.orEmpty()}", color = Color.Gray, fontSize = 11.sp)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = vm::toggleLiveMicrophone,
                modifier = Modifier.weight(1f)
            ) {
                Text(if (state.liveMicrophoneEnabled) "Mute mic" else "Unmute mic")
            }
            if (state.liveMode == "camera") {
                OutlinedButton(
                    onClick = vm::toggleLiveCamera,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (state.liveCameraEnabled) "Turn camera off" else "Turn camera on")
                }
            }
        }
        Button(
            onClick = vm::endLive,
            enabled = !state.liveBusy,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB52657))
        ) {
            if (state.liveBusy) CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
            else Text("End LIVE")
        }
        Text(
            "This native LIVE session uses TIKORA's existing room record, host membership, LiveKit token Edge Function and LiveKit project. Guest layouts, viewer discovery, gifts, recording and moderation controls are separate native feature work.",
            color = Color.Gray,
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun CameraRecordScreen(onClose: () -> Unit, onRecorded: (String) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var outputPath by remember { mutableStateOf<String?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = it[Manifest.permission.CAMERA] == true && it[Manifest.permission.RECORD_AUDIO] == true
    }
    if (!granted) {
        LaunchedEffect(Unit) { permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Camera and microphone permissions are required to record a TIKORA video.", color = Color.White)
                Button(onClick = { permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) }) { Text("Grant permissions") }
                TextButton(onClick = onClose) { Text("Cancel") }
            }
        }
        return
    }

    val previewView = remember {
        androidx.camera.view.PreviewView(context).apply {
            implementationMode = androidx.camera.view.PreviewView.ImplementationMode.COMPATIBLE
            scaleType = androidx.camera.view.PreviewView.ScaleType.FILL_CENTER
        }
    }
    var capture by remember { mutableStateOf<androidx.camera.video.VideoCapture<androidx.camera.video.Recorder>?>(null) }
    var recording by remember { mutableStateOf<androidx.camera.video.Recording?>(null) }
    var isRecording by remember { mutableStateOf(false) }
    var isPaused by remember { mutableStateOf(false) }
    var lensFacing by rememberSaveable { mutableStateOf(androidx.camera.core.CameraSelector.LENS_FACING_BACK) }
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }

    DisposableEffect(lifecycleOwner, granted, lensFacing) {
        val future = androidx.camera.lifecycle.ProcessCameraProvider.getInstance(context)
        val listener = Runnable {
            runCatching {
                val provider = future.get()
                val preview = androidx.camera.core.Preview.Builder().build().also {
                    it.surfaceProvider = previewView.surfaceProvider
                }
                val recorder = androidx.camera.video.Recorder.Builder()
                    .setQualitySelector(
                        androidx.camera.video.QualitySelector.from(
                            androidx.camera.video.Quality.HD,
                            androidx.camera.video.FallbackStrategy.lowerQualityOrHigherThan(androidx.camera.video.Quality.SD)
                        )
                    ).build()
                val videoCapture = androidx.camera.video.VideoCapture.withOutput(recorder)
                provider.unbindAll()
                provider.bindToLifecycle(
                    lifecycleOwner,
                    androidx.camera.core.CameraSelector.Builder()
                        .requireLensFacing(lensFacing)
                        .build(),
                    preview,
                    videoCapture
                )
                capture = videoCapture
            }
        }
        future.addListener(listener, mainExecutor)
        onDispose {
            recording?.stop()
            runCatching { future.get().unbindAll() }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        Row(
            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(18.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = onClose) { Text("Close", color = Color.White) }
            Text(if (isRecording) if (isPaused) "PAUSED" else "RECORDING" else "TIKORA CAMERA", color = if (isRecording) TikoraPink else Color.White, fontWeight = FontWeight.Bold)
            TextButton(
                onClick = {
                    lensFacing = if (lensFacing == androidx.camera.core.CameraSelector.LENS_FACING_BACK)
                        androidx.camera.core.CameraSelector.LENS_FACING_FRONT
                    else androidx.camera.core.CameraSelector.LENS_FACING_BACK
                },
                enabled = !isRecording
            ) { Text("Flip", color = if (isRecording) Color.Gray else TikoraCyan) }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            outputPath?.let { Text("Recording saved. Tap Done to use it.", color = TikoraCyan) }
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                if (isRecording) {
                    OutlinedButton(
                        onClick = {
                            if (isPaused) {
                                recording?.resume()
                                isPaused = false
                            } else {
                                recording?.pause()
                                isPaused = true
                            }
                        }
                    ) { Text(if (isPaused) "Resume" else "Pause") }
                    Button(
                        onClick = { recording?.stop(); recording = null; isRecording = false; isPaused = false },
                        colors = ButtonDefaults.buttonColors(containerColor = TikoraPink)
                    ) { Text("Stop") }
                } else {
                    Button(
                        onClick = {
                            val videoCapture = capture ?: return@Button
                            val file = File(context.cacheDir, "tikora-" + System.currentTimeMillis() + ".mp4")
                            val options = androidx.camera.video.FileOutputOptions.Builder(file).build()
                            recording = videoCapture.output.prepareRecording(context, options)
                                .withAudioEnabled()
                                .start(mainExecutor) { event ->
                                    if (event is androidx.camera.video.VideoRecordEvent.Finalize) {
                                        isRecording = false
                                        isPaused = false
                                        if (!event.hasError()) outputPath = file.absolutePath
                                    }
                                }
                            isRecording = true
                        },
                        enabled = capture != null,
                        colors = ButtonDefaults.buttonColors(containerColor = TikoraPink)
                    ) { Text("Record") }
                }
                if (outputPath != null) {
                    Button(onClick = { onRecorded(outputPath!!) }) { Text("Done") }
                }
            }
        }
    }
}

@Composable
private fun InboxScreen(state: TikoraUiState, vm: TikoraViewModel) {
    var peerId by rememberSaveable { mutableStateOf(state.inboxPeerId) }
    var userQuery by rememberSaveable { mutableStateOf("") }
    var message by rememberSaveable { mutableStateOf("") }
    val context = LocalContext.current
    val attachmentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && peerId.isNotBlank()) vm.sendAttachment(peerId, uri)
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Inbox", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
            TextButton(onClick = vm::loadInbox) { Text("Refresh", color = TikoraCyan) }
        }
        if (state.conversations.isNotEmpty()) {
            Text("Recent conversations", color = Color.LightGray, fontWeight = FontWeight.SemiBold)
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 190.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(state.conversations, key = { it.peerId }) { chat ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(TikoraPanel)
                            .clickable {
                                peerId = chat.peerId
                                vm.openConversation(chat.peerId)
                            }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!chat.avatarUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = chat.avatarUrl,
                                contentDescription = chat.displayName,
                                modifier = Modifier.size(42.dp).clip(CircleShape),
                                contentScale = ContentScale.Crop
                            )
                        } else {
                            Box(
                                Modifier.size(42.dp).clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(TikoraPink, TikoraCyan))),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(chat.displayName.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Text(chat.displayName, color = Color.White, fontWeight = FontWeight.Bold)
                            Text(
                                chat.lastMessage.ifBlank { "Media message" },
                                color = Color.LightGray,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (chat.unreadCount > 0) {
                            Text(
                                chat.unreadCount.coerceAtMost(99).toString(),
                                Modifier.clip(CircleShape).background(TikoraPink).padding(horizontal = 8.dp, vertical = 4.dp),
                                color = Color.White,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
        OutlinedTextField(
            userQuery,
            { userQuery = it; vm.searchCreators(it) },
            label = { Text("Find a TIKORA member") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        state.creators.take(5).forEach { creator ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(TikoraPanel).clickable {
                        peerId = creator.id
                        userQuery = ""
                        vm.searchCreators("")
                        vm.openConversation(creator.id)
                    }.padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!creator.avatarUrl.isNullOrBlank()) {
                    AsyncImage(model = creator.avatarUrl, contentDescription = creator.displayName,
                        modifier = Modifier.size(36.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                } else {
                    Box(Modifier.size(36.dp).clip(CircleShape).background(TikoraPink), contentAlignment = Alignment.Center) {
                        Text(creator.displayName.take(1), color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
                Column(Modifier.padding(start = 10.dp)) {
                    Text(creator.displayName, color = Color.White, fontWeight = FontWeight.Bold)
                    Text("@" + creator.username, color = Color.LightGray, fontSize = 12.sp)
                }
            }
        }
        OutlinedTextField(
            peerId,
            { peerId = it },
            label = { Text("Recipient account ID (advanced)") },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
        Button(onClick = { vm.openConversation(peerId) }, enabled = peerId.isNotBlank()) {
            Text("Open conversation")
        }
        HorizontalDivider(color = Color.DarkGray)
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.messages, key = { it.id }) { item ->
                val mine = item.senderId == state.session?.user?.id
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                    Column(
                        Modifier.clip(RoundedCornerShape(16.dp))
                            .background(if (mine) Color(0xFF4B2A48) else TikoraPanel)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (item.body.isNotBlank()) {
                            Text(item.body, color = Color.White)
                        }
                        if (!item.mediaUrl.isNullOrBlank()) {
                            if (item.mediaType?.startsWith("image/") == true) {
                                AsyncImage(
                                    model = item.mediaUrl,
                                    contentDescription = "Message attachment",
                                    modifier = Modifier.widthIn(max = 220.dp).heightIn(max = 220.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                    contentScale = ContentScale.Crop
                                )
                            } else {
                                TextButton(onClick = {
                                    val viewIntent = android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        Uri.parse(item.mediaUrl)
                                    ).apply {
                                        setDataAndType(Uri.parse(item.mediaUrl), item.mediaType ?: "*/*")
                                    }
                                    runCatching {
                                        context.startActivity(android.content.Intent.createChooser(viewIntent, "Open TIKORA attachment"))
                                    }.onFailure {
                                        vm.clearNotice()
                                    }
                                }) {
                                    Text(
                                        if (item.mediaType?.startsWith("video/") == true) "Play video attachment" else "Play audio attachment",
                                        color = Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { attachmentLauncher.launch(arrayOf("image/*", "video/*", "audio/*")) },
                enabled = peerId.isNotBlank()
            ) { Text("Attach", color = TikoraCyan) }
            OutlinedTextField(
                message,
                { message = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text("Message…") },
                maxLines = 3
            )
            IconButton(
                onClick = { vm.sendMessage(message); message = "" },
                enabled = peerId.isNotBlank() && message.isNotBlank()
            ) {
                Icon(Icons.Default.Send, "Send message", tint = TikoraPink)
            }
        }
    }
}

@Composable
private fun ProfileScreen(state: TikoraUiState, vm: TikoraViewModel) {
    val user = state.session?.user
    var editOpen by rememberSaveable(user?.id) { mutableStateOf(false) }
    var displayName by rememberSaveable(user?.id) { mutableStateOf(user?.displayName.orEmpty()) }
    var username by rememberSaveable(user?.id) { mutableStateOf(user?.username.orEmpty()) }
    var bio by rememberSaveable(user?.id) { mutableStateOf(user?.bio.orEmpty()) }
    val context = LocalContext.current

    LaunchedEffect(user?.id) {
        if (user != null) vm.loadProfilePosts()
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        if (!user?.avatarUrl.isNullOrBlank()) {
            AsyncImage(model = user?.avatarUrl, contentDescription = "Your TIKORA profile photo", modifier = Modifier.size(88.dp).clip(CircleShape), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.size(88.dp).clip(CircleShape).background(Brush.linearGradient(listOf(TikoraPink, TikoraCyan))), contentAlignment = Alignment.Center) {
                Text(user?.displayName?.take(1)?.uppercase() ?: "T", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(user?.displayName ?: "Tikora member", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("@" + (user?.username ?: "creator"), color = TikoraCyan)
        Text(user?.email.orEmpty(), color = Color.LightGray, fontSize = 12.sp)
        if (!user?.bio.isNullOrBlank()) {
            Text(user?.bio.orEmpty(), color = Color.White, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    displayName = user?.displayName.orEmpty()
                    username = user?.username.orEmpty()
                    bio = user?.bio.orEmpty()
                    editOpen = true
                },
                modifier = Modifier.weight(1f)
            ) { Text("Edit profile") }
            OutlinedButton(
                onClick = vm::signOut,
                modifier = Modifier.weight(1f)
            ) { Text("Sign out") }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Posts", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(state.profilePosts.size.toString(), color = Color.LightGray, fontSize = 12.sp)
        }
        when {
            state.profilePostsLoading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = TikoraPink)
            }
            state.profilePosts.isEmpty() -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.CameraAlt, contentDescription = null, tint = Color.Gray, modifier = Modifier.size(34.dp))
                    Text("Your TIKORA posts will appear here.", color = Color.Gray)
                    TextButton(onClick = vm::loadProfilePosts) { Text("Refresh posts", color = TikoraCyan) }
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                gridItems(state.profilePosts, key = { it.id }) { post ->
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(0.72f)
                            .clip(RoundedCornerShape(6.dp))
                            .background(TikoraPanel)
                            .clickable {
                                if (!post.mediaUrl.isNullOrBlank()) {
                                    val intent = android.content.Intent(
                                        android.content.Intent.ACTION_VIEW,
                                        Uri.parse(post.mediaUrl)
                                    ).apply {
                                        setDataAndType(Uri.parse(post.mediaUrl), if (post.mediaType == "video") "video/*" else "image/*")
                                    }
                                    runCatching { context.startActivity(android.content.Intent.createChooser(intent, "Open TIKORA post")) }
                                }
                            }
                    ) {
                        if (post.mediaType == "image" && !post.mediaUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = post.mediaUrl,
                                contentDescription = "TIKORA post photo",
                                modifier = Modifier.fillMaxSize(),
                                contentScale = ContentScale.Crop
                            )
                        } else if (post.mediaType == "video") {
                            Box(Modifier.fillMaxSize().background(Color(0xFF242840)), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.VideoCall, contentDescription = "Video post", tint = TikoraCyan, modifier = Modifier.size(34.dp))
                            }
                        } else {
                            Box(Modifier.fillMaxSize().padding(8.dp), contentAlignment = Alignment.Center) {
                                Text(post.body, color = Color.White, maxLines = 5, overflow = TextOverflow.Ellipsis, fontSize = 11.sp)
                            }
                        }
                        if (post.mediaType == "video") {
                            Text(
                                "▶",
                                Modifier.align(Alignment.BottomEnd).padding(6.dp),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }

    if (editOpen) {
        AlertDialog(
            onDismissRequest = { editOpen = false },
            title = { Text("Edit TIKORA profile") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = displayName,
                        onValueChange = { if (it.length <= 60) displayName = it },
                        label = { Text("Display name") },
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = username,
                        onValueChange = { if (it.length <= 24) username = it },
                        label = { Text("Username") },
                        singleLine = true,
                        prefix = { Text("@") }
                    )
                    OutlinedTextField(
                        value = bio,
                        onValueChange = { if (it.length <= 160) bio = it },
                        label = { Text("Biography") },
                        minLines = 3,
                        supportingText = { Text("${bio.length}/160") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy && displayName.isNotBlank() && username.length >= 3,
                    onClick = {
                        vm.saveProfile(displayName, username, bio)
                        editOpen = false
                    }
                ) { Text(if (state.busy) "Saving…" else "Save") }
            },
            dismissButton = {
                TextButton(onClick = { editOpen = false }) { Text("Cancel") }
            },
            containerColor = TikoraPanel
        )
    }
}
