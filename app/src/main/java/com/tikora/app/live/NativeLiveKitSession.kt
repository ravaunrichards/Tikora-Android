package com.tikora.app.live

import android.content.Context
import io.livekit.android.LiveKit
import io.livekit.android.room.Room
import io.livekit.android.renderer.TextureViewRenderer
import io.livekit.android.room.track.Track
import io.livekit.android.room.track.VideoTrack
import com.tikora.app.data.NativeLiveRoomSession
import com.tikora.app.data.TikoraApi

data class ActiveNativeLive(
    val roomId: String,
    val roomName: String,
    val title: String,
    val mode: String,
    val audience: String,
    val microphoneEnabled: Boolean,
    val cameraEnabled: Boolean
)

/**
 * Native LiveKit host session.
 *
 * Room creation, host membership and short-lived publisher-token authorization
 * remain owned by the existing TIKORA Supabase project and livekit-token Edge
 * Function. No LiveKit server secret or token-signing code exists in Android.
 */
class NativeLiveKitSession(
    context: Context,
    private val api: TikoraApi
) {
    private val appContext = context.applicationContext
    private var room: Room? = null
    private var session: NativeLiveRoomSession? = null
    private var microphoneEnabled = false
    private var cameraEnabled = false

    suspend fun start(
        title: String,
        mode: String = "camera",
        audience: String = "public"
    ): ActiveNativeLive {
        check(room == null) { "A TIKORA LIVE session is already active on this device." }

        val prepared = api.prepareLiveRoom(title, mode, audience)
        val liveRoom = LiveKit.create(appContext)

        try {
            liveRoom.connect(prepared.liveKitUrl, prepared.liveKitToken)

            // Native LiveKit uses Android's camera/microphone capture stack.
            // Runtime permissions must be granted by the calling Activity first.
            val micStarted = liveRoom.localParticipant.setMicrophoneEnabled(true)
            val cameraStarted = if (prepared.mode == "camera") {
                liveRoom.localParticipant.setCameraEnabled(true)
            } else {
                false
            }

            check(micStarted) { "LiveKit could not publish the microphone track." }
            if (prepared.mode == "camera") {
                check(cameraStarted) { "LiveKit could not publish the camera track." }
            }

            if (!prepared.alreadyLive) {
                api.activateLiveRoom(prepared.roomId)
            }

            room = liveRoom
            session = prepared
            microphoneEnabled = micStarted
            cameraEnabled = prepared.mode == "camera" && cameraStarted

            return snapshot()
        } catch (error: Exception) {
            liveRoom.disconnect()
            liveRoom.release()
            if (!prepared.alreadyLive) {
                runCatching { api.abandonScheduledLiveRoom(prepared.roomId) }
            }
            throw error
        }
    }

    /**
     * Attach the local published camera track to a native LiveKit renderer.
     * The renderer is initialized with the Room's EGL context so the WebRTC
     * video frames use the same context as the camera capture pipeline.
     */
    fun attachLocalCameraRenderer(renderer: TextureViewRenderer): Boolean {
        val activeRoom = room ?: return false
        activeRoom.initVideoRenderer(renderer)
        val track = activeRoom.localParticipant
            .getTrackPublication(Track.Source.CAMERA)
            ?.track as? VideoTrack ?: return false
        track.addRenderer(renderer)
        return true
    }

    fun detachLocalCameraRenderer(renderer: TextureViewRenderer) {
        val activeRoom = room
        val track = activeRoom?.localParticipant
            ?.getTrackPublication(Track.Source.CAMERA)
            ?.track as? VideoTrack
        track?.removeRenderer(renderer)
        renderer.release()
    }

    suspend fun setMicrophoneEnabled(enabled: Boolean): Boolean {
        val activeRoom = room ?: throw IllegalStateException("There is no active TIKORA LIVE session.")
        val result = activeRoom.localParticipant.setMicrophoneEnabled(enabled)
        microphoneEnabled = result
        return result
    }

    suspend fun setCameraEnabled(enabled: Boolean): Boolean {
        val activeRoom = room ?: throw IllegalStateException("There is no active TIKORA LIVE session.")
        val current = session ?: throw IllegalStateException("The active LIVE room metadata is missing.")
        require(current.mode == "camera") { "Camera controls are unavailable in an audio-only LIVE." }
        val result = activeRoom.localParticipant.setCameraEnabled(enabled)
        cameraEnabled = result
        return result
    }

    suspend fun end() {
        val current = session
        val activeRoom = room
        try {
            if (current != null) api.endLiveRoom(current.roomId)
        } finally {
            activeRoom?.disconnect()
            activeRoom?.release()
            room = null
            session = null
            microphoneEnabled = false
            cameraEnabled = false
        }
    }

    fun snapshot(): ActiveNativeLive {
        val current = session ?: throw IllegalStateException("There is no active TIKORA LIVE session.")
        return ActiveNativeLive(
            roomId = current.roomId,
            roomName = current.roomName,
            title = current.title,
            mode = current.mode,
            audience = current.audience,
            microphoneEnabled = microphoneEnabled,
            cameraEnabled = cameraEnabled
        )
    }

    fun disconnectForLifecycle() {
        room?.disconnect()
        room?.release()
        room = null
        session = null
        microphoneEnabled = false
        cameraEnabled = false
    }
}
