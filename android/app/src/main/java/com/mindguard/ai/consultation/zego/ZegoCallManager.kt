package com.mindguard.ai.consultation.zego

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.util.Log
import android.view.View
import com.mindguard.ai.BuildConfig
import im.zego.zegoexpress.ZegoExpressEngine
import im.zego.zegoexpress.callback.IZegoEventHandler
import im.zego.zegoexpress.constants.ZegoPlayerState
import im.zego.zegoexpress.constants.ZegoPublisherState
import im.zego.zegoexpress.constants.ZegoRoomStateChangedReason
import im.zego.zegoexpress.constants.ZegoScenario
import im.zego.zegoexpress.constants.ZegoUpdateType
import im.zego.zegoexpress.entity.ZegoCanvas
import im.zego.zegoexpress.entity.ZegoEngineProfile
import im.zego.zegoexpress.entity.ZegoRoomConfig
import im.zego.zegoexpress.entity.ZegoStream
import im.zego.zegoexpress.entity.ZegoUser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class CallConnectionState {
    IDLE,
    CONNECTING,
    WAITING_FOR_PEER,
    CONNECTED,
    RECONNECTING,
    FAILED,
    ENDED
}

data class ZegoCallUiState(
    val connectionState: CallConnectionState = CallConnectionState.IDLE,
    val isConnected: Boolean = false,
    val isMicMuted: Boolean = false,
    val isVideoDisabled: Boolean = false,
    val isFrontCamera: Boolean = true,
    val isSpeakerOn: Boolean = true,
    val durationSeconds: Long = 0L,
    val startedAtMillis: Long? = null,
    val roomId: String = "",
    val networkQuality: String = "Connecting...",
    val errorMessage: String? = null,
    val hasRemoteUser: Boolean = false,
    val everConnectedWithRemoteOrRoom: Boolean = false,
    val remoteStreamId: String? = null
)

class ZegoCallManager(private val context: Context) {

    val appID: Long = BuildConfig.ZEGO_APP_ID
    val appSign: String = BuildConfig.ZEGO_APP_SIGN

    private var engine: ZegoExpressEngine? = null

    private val _callState = MutableStateFlow(ZegoCallUiState())
    val callState: StateFlow<ZegoCallUiState> = _callState.asStateFlow()

    private var timerJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var currentLocalStreamId: String? = null
    private var currentRemoteStreamId: String? = null
    private var attachedRemoteView: View? = null
    private var isEngineInitialized: Boolean = false

    fun hasValidCredentials(): Boolean {
        return appID > 0L && appSign.isNotBlank()
    }

    private fun ensureEngineInitialized(): Boolean {
        if (isEngineInitialized && engine != null) return true
        if (!hasValidCredentials()) {
            _callState.value = _callState.value.copy(
                connectionState = CallConnectionState.FAILED,
                isConnected = false,
                errorMessage = "ZegoCloud credentials are missing. Configure zego.appId and zego.appSign in android/local.properties.",
                networkQuality = "Configuration Required"
            )
            return false
        }

        return try {
            val app = context.applicationContext as? Application
                ?: return false
            val profile = ZegoEngineProfile().apply {
                appID = this@ZegoCallManager.appID
                appSign = this@ZegoCallManager.appSign
                scenario = ZegoScenario.STANDARD_VIDEO_CALL
                application = app
            }
            engine = ZegoExpressEngine.createEngine(profile, null)
            setupEventHandler()
            isEngineInitialized = engine != null
            isEngineInitialized
        } catch (e: Throwable) {
            Log.w("ZegoCallManager", "ZegoExpressEngine init failed: ${e.message}")
            _callState.value = _callState.value.copy(
                connectionState = CallConnectionState.FAILED,
                isConnected = false,
                errorMessage = "Audio/video engine could not start: ${e.message ?: "Device error"}",
                networkQuality = "Engine Error"
            )
            false
        }
    }

    private fun setupEventHandler() {
        engine?.setEventHandler(object : IZegoEventHandler() {
            override fun onRoomStateChanged(
                roomID: String?,
                reason: ZegoRoomStateChangedReason?,
                errorCode: Int,
                extendedData: JSONObject?
            ) {
                super.onRoomStateChanged(roomID, reason, errorCode, extendedData)
                Log.d("ZegoCallManager", "onRoomStateChanged: room=$roomID, reason=$reason, errorCode=$errorCode")

                if (errorCode != 0 ||
                    reason == ZegoRoomStateChangedReason.LOGIN_FAILED ||
                    reason == ZegoRoomStateChangedReason.RECONNECT_FAILED ||
                    reason == ZegoRoomStateChangedReason.KICK_OUT
                ) {
                    timerJob?.cancel()
                    _callState.value = _callState.value.copy(
                        connectionState = CallConnectionState.FAILED,
                        isConnected = false,
                        errorMessage = "Room connection failed (code $errorCode: ${reason?.name ?: "Error"})",
                        networkQuality = "Failed ($errorCode)"
                    )
                    return
                }

                when (reason) {
                    ZegoRoomStateChangedReason.LOGINING -> {
                        _callState.value = _callState.value.copy(
                            connectionState = CallConnectionState.CONNECTING,
                            isConnected = false,
                            networkQuality = "Connecting...",
                            errorMessage = null
                        )
                    }
                    ZegoRoomStateChangedReason.LOGINED,
                    ZegoRoomStateChangedReason.RECONNECTED -> {
                        val current = _callState.value
                        val nextState = if (current.hasRemoteUser) {
                            CallConnectionState.CONNECTED
                        } else {
                            CallConnectionState.WAITING_FOR_PEER
                        }
                        val startedAt = current.startedAtMillis ?: System.currentTimeMillis()
                        _callState.value = current.copy(
                            connectionState = nextState,
                            isConnected = true,
                            everConnectedWithRemoteOrRoom = true,
                            startedAtMillis = startedAt,
                            networkQuality = "Good",
                            errorMessage = null
                        )
                        if (timerJob == null || timerJob?.isActive != true) {
                            startCallTimer()
                        }
                    }
                    ZegoRoomStateChangedReason.RECONNECTING -> {
                        _callState.value = _callState.value.copy(
                            connectionState = CallConnectionState.RECONNECTING,
                            isConnected = false,
                            networkQuality = "Reconnecting..."
                        )
                    }
                    ZegoRoomStateChangedReason.LOGOUT -> {
                        timerJob?.cancel()
                        _callState.value = _callState.value.copy(
                            connectionState = CallConnectionState.ENDED,
                            isConnected = false,
                            networkQuality = "Ended"
                        )
                    }
                    else -> Unit
                }
            }

            override fun onRoomUserUpdate(
                roomID: String?,
                updateType: ZegoUpdateType?,
                userList: ArrayList<ZegoUser>?
            ) {
                super.onRoomUserUpdate(roomID, updateType, userList)
                Log.d("ZegoCallManager", "onRoomUserUpdate: updateType=$updateType, users=${userList?.size}")
                if (updateType == ZegoUpdateType.ADD && !userList.isNullOrEmpty()) {
                    _callState.value = _callState.value.copy(
                        hasRemoteUser = true,
                        connectionState = CallConnectionState.CONNECTED,
                        everConnectedWithRemoteOrRoom = true
                    )
                } else if (updateType == ZegoUpdateType.DELETE && currentRemoteStreamId == null) {
                    _callState.value = _callState.value.copy(
                        hasRemoteUser = false,
                        connectionState = CallConnectionState.WAITING_FOR_PEER
                    )
                }
            }

            override fun onRoomStreamUpdate(
                roomID: String?,
                updateType: ZegoUpdateType?,
                streamList: ArrayList<ZegoStream>?,
                extendedData: JSONObject?
            ) {
                super.onRoomStreamUpdate(roomID, updateType, streamList, extendedData)
                if (updateType == ZegoUpdateType.ADD && !streamList.isNullOrEmpty()) {
                    val stream = streamList[0]
                    currentRemoteStreamId = stream.streamID
                    val startedAt = _callState.value.startedAtMillis ?: System.currentTimeMillis()
                    _callState.value = _callState.value.copy(
                        connectionState = CallConnectionState.CONNECTED,
                        isConnected = true,
                        hasRemoteUser = true,
                        everConnectedWithRemoteOrRoom = true,
                        startedAtMillis = startedAt,
                        remoteStreamId = stream.streamID,
                        networkQuality = "Good",
                        errorMessage = null
                    )
                    if (timerJob == null || timerJob?.isActive != true) {
                        startCallTimer()
                    }
                    playRemoteStream(stream.streamID, attachedRemoteView)
                } else if (updateType == ZegoUpdateType.DELETE) {
                    streamList?.forEach { stream ->
                        try {
                            engine?.stopPlayingStream(stream.streamID)
                        } catch (_: Throwable) {}
                    }
                    if (streamList?.any { it.streamID == currentRemoteStreamId } == true) {
                        currentRemoteStreamId = null
                        _callState.value = _callState.value.copy(
                            hasRemoteUser = false,
                            remoteStreamId = null,
                            connectionState = if (_callState.value.isConnected) {
                                CallConnectionState.WAITING_FOR_PEER
                            } else {
                                _callState.value.connectionState
                            }
                        )
                    }
                }
            }

            override fun onPublisherStateUpdate(
                streamID: String?,
                state: ZegoPublisherState?,
                errorCode: Int,
                extendedData: JSONObject?
            ) {
                super.onPublisherStateUpdate(streamID, state, errorCode, extendedData)
                if (errorCode != 0) {
                    Log.w("ZegoCallManager", "onPublisherStateUpdate error: $errorCode")
                    _callState.value = _callState.value.copy(
                        errorMessage = "Microphone/camera publish error (code $errorCode)"
                    )
                }
            }

            override fun onPlayerStateUpdate(
                streamID: String?,
                state: ZegoPlayerState?,
                errorCode: Int,
                extendedData: JSONObject?
            ) {
                super.onPlayerStateUpdate(streamID, state, errorCode, extendedData)
                if (errorCode != 0) {
                    Log.w("ZegoCallManager", "onPlayerStateUpdate error: $errorCode")
                    _callState.value = _callState.value.copy(
                        errorMessage = "Remote stream playback error (code $errorCode)"
                    )
                }
            }

            override fun onDebugError(errorCode: Int, funcName: String?, info: String?) {
                super.onDebugError(errorCode, funcName, info)
                Log.w("ZegoCallManager", "onDebugError: code=$errorCode, func=$funcName, info=$info")
            }
        })
    }

    fun joinRoom(
        roomId: String,
        userId: String,
        userName: String,
        isVideo: Boolean = true,
        localView: View? = null,
        remoteView: View? = null
    ) {
        if (roomId.isBlank() || userId.isBlank()) {
            _callState.value = _callState.value.copy(
                connectionState = CallConnectionState.FAILED,
                isConnected = false,
                errorMessage = "Invalid consultation room or participant identity."
            )
            return
        }

        if (!ensureEngineInitialized()) return

        Log.d("ZegoCallManager", "Joining Zego room $roomId for user $userId ($userName)")
        attachedRemoteView = remoteView

        // Start in CONNECTING; real Zego callbacks transition to WAITING_FOR_PEER / CONNECTED / FAILED
        _callState.value = ZegoCallUiState(
            connectionState = CallConnectionState.CONNECTING,
            isConnected = false,
            roomId = roomId,
            isVideoDisabled = !isVideo,
            durationSeconds = 0L,
            startedAtMillis = null,
            hasRemoteUser = false,
            everConnectedWithRemoteOrRoom = false,
            networkQuality = "Connecting..."
        )

        val effectiveName = userName.ifBlank { "MindGuard Participant" }

        try {
            val user = ZegoUser(userId, effectiveName)
            val config = ZegoRoomConfig().apply {
                isUserStatusNotify = true
            }
            engine?.loginRoom(roomId, user, config)

            engine?.enableCamera(isVideo)
            engine?.muteMicrophone(false)

            if (localView != null && isVideo) {
                val canvas = ZegoCanvas(localView)
                engine?.startPreview(canvas)
            }

            val streamId = "${roomId}_${userId}"
            currentLocalStreamId = streamId
            engine?.startPublishingStream(streamId)

            currentRemoteStreamId?.let { rStreamId ->
                playRemoteStream(rStreamId, remoteView)
            }
        } catch (e: Throwable) {
            Log.w("ZegoCallManager", "joinRoom error: ${e.message}")
            _callState.value = _callState.value.copy(
                connectionState = CallConnectionState.FAILED,
                isConnected = false,
                errorMessage = "Could not connect to call room: ${e.message ?: "Unknown error"}"
            )
            return
        }

        setSpeakerphoneOn(true)
    }

    private fun playRemoteStream(streamId: String, remoteView: View?) {
        try {
            if (remoteView != null) {
                val canvas = ZegoCanvas(remoteView)
                engine?.startPlayingStream(streamId, canvas)
            } else {
                engine?.startPlayingStream(streamId)
            }
        } catch (e: Throwable) {
            Log.w("ZegoCallManager", "playRemoteStream error: ${e.message}")
        }
    }

    fun attachRemoteView(remoteView: View) {
        attachedRemoteView = remoteView
        currentRemoteStreamId?.let { streamId ->
            playRemoteStream(streamId, remoteView)
        }
    }

    private fun startCallTimer() {
        timerJob?.cancel()
        timerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                _callState.value = _callState.value.copy(
                    durationSeconds = _callState.value.durationSeconds + 1
                )
            }
        }
    }

    fun toggleMic() {
        val newMute = !_callState.value.isMicMuted
        _callState.value = _callState.value.copy(isMicMuted = newMute)
        try {
            engine?.muteMicrophone(newMute)
        } catch (e: Throwable) {
            Log.w("ZegoCallManager", "muteMicrophone error: ${e.message}")
        }
    }

    fun toggleVideo() {
        val newVideo = !_callState.value.isVideoDisabled
        _callState.value = _callState.value.copy(isVideoDisabled = newVideo)
        try {
            engine?.enableCamera(!newVideo)
        } catch (e: Throwable) {
            Log.w("ZegoCallManager", "enableCamera error: ${e.message}")
        }
    }

    fun switchCamera() {
        val newFront = !_callState.value.isFrontCamera
        _callState.value = _callState.value.copy(isFrontCamera = newFront)
        try {
            engine?.useFrontCamera(newFront)
        } catch (e: Throwable) {
            Log.w("ZegoCallManager", "useFrontCamera error: ${e.message}")
        }
    }

    fun toggleSpeaker() {
        val newSpeaker = !_callState.value.isSpeakerOn
        setSpeakerphoneOn(newSpeaker)
        _callState.value = _callState.value.copy(isSpeakerOn = newSpeaker)
    }

    private fun setSpeakerphoneOn(on: Boolean) {
        try {
            engine?.setAudioRouteToSpeaker(on)
        } catch (e: Throwable) {
            Log.w("ZegoCallManager", "setAudioRouteToSpeaker error: ${e.message}")
        }
        try {
            audioManager?.mode = AudioManager.MODE_IN_COMMUNICATION
            @Suppress("DEPRECATION")
            audioManager?.isSpeakerphoneOn = on
        } catch (_: Exception) {}
    }

    data class LeaveResult(
        val durationSeconds: Long,
        val startedAtMillis: Long?,
        val endedAtMillis: Long,
        val wasConnected: Boolean
    )

    fun leaveRoom(): LeaveResult {
        timerJob?.cancel()
        timerJob = null
        val snapshot = _callState.value
        val endedAt = System.currentTimeMillis()
        val result = LeaveResult(
            durationSeconds = snapshot.durationSeconds,
            startedAtMillis = snapshot.startedAtMillis,
            endedAtMillis = endedAt,
            wasConnected = snapshot.everConnectedWithRemoteOrRoom
        )

        releaseMediaResources(snapshot.roomId)
        _callState.value = ZegoCallUiState(
            connectionState = CallConnectionState.ENDED,
            isConnected = false
        )
        return result
    }

    fun releaseMediaIfActive() {
        val state = _callState.value
        if (state.connectionState != CallConnectionState.IDLE &&
            state.connectionState != CallConnectionState.ENDED
        ) {
            leaveRoom()
        } else {
            timerJob?.cancel()
            timerJob = null
        }
    }

    private fun releaseMediaResources(roomId: String) {
        try {
            engine?.stopPreview()
            engine?.stopPublishingStream()
            currentRemoteStreamId?.let { streamId ->
                engine?.stopPlayingStream(streamId)
            }
            if (roomId.isNotBlank()) {
                engine?.logoutRoom(roomId)
            } else {
                engine?.logoutRoom()
            }
        } catch (e: Throwable) {
            Log.w("ZegoCallManager", "leaveRoom error: ${e.message}")
        }

        try {
            audioManager?.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {}

        currentLocalStreamId = null
        currentRemoteStreamId = null
        attachedRemoteView = null
    }
}
