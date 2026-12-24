// Copyright (C) 2026 bkNobabka
// SPDX-License-Identifier: GPL-3.0-only

package io.bk.nekodive.model.skydive

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.bk.nekodive.R
import io.bk.nekodive.i18n.AppLocaleManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RTCStatsReport
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.RtpSender
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.round

internal class SkydiveRtcClient(
    private val context: Context,
    private val eglBase: EglBase,
    private val enableMicrophone: Boolean,
    private val onDataChannelOpen: () -> Unit,
    private val onDataChannelMessage: (String) -> Unit,
    private val onConnectionStateChanged: (PeerConnection.PeerConnectionState) -> Unit,
    private val onLogStats: ((String) -> Unit)? = null,
) {
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null
    private var videoSender: RtpSender? = null
    private var audioSource: AudioSource? = null
    private var audioTrack: AudioTrack? = null
    private var dataChannel: DataChannel? = null
    @Volatile
    private var closed = false

    @Volatile
    private var lastStatsMs: Long = 0L
    @Volatile
    private var lastFramesSent: Long = -1L
    @Volatile
    private var lastBytesSent: Long = -1L
    @Volatile
    private var lastFramesEncoded: Long = -1L
    @Volatile
    private var lastTotalEncodeTimeSec: Double = -1.0

    fun videoCapturerObserver() = videoSource?.capturerObserver

    suspend fun prepareOffer(capturer: SkydiveProjectionCapturer): String {
        ensureFactoryInitialized(context.applicationContext)
        val f = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglBase.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglBase.eglBaseContext))
            .createPeerConnectionFactory()
        factory = f

        val firstCandidate = CompletableDeferred<Unit>()
        val gatheringDone = CompletableDeferred<Unit>()
        val rtcConfig = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_ONCE
        }
        val pc = f.createPeerConnection(
            rtcConfig,
            object : PeerConnection.Observer {
                override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
                override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
                override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
                override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
                    if (state == PeerConnection.IceGatheringState.COMPLETE) {
                        firstCandidate.complete(Unit)
                        gatheringDone.complete(Unit)
                    }
                }
                override fun onIceCandidate(candidate: IceCandidate) {
                    firstCandidate.complete(Unit)
                }
                override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
                override fun onAddStream(stream: MediaStream) = Unit
                override fun onRemoveStream(stream: MediaStream) = Unit
                override fun onDataChannel(dc: DataChannel) = Unit
                override fun onRenegotiationNeeded() = Unit
                override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) = Unit
                override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
                    onConnectionStateChanged(newState)
                }
            },
        ) ?: error(AppLocaleManager.string(context, R.string.rt_skydive_rtc_pc_failed))
        peerConnection = pc

        val aSource = f.createAudioSource(
            MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            },
        )
        audioSource = aSource
        val aTrack = f.createAudioTrack("audio0", aSource).apply {
            setEnabled(enableMicrophone)
        }
        audioTrack = aTrack
        pc.addTrack(aTrack, listOf("stream0"))

        val vSource = f.createVideoSource(true)
        videoSource = vSource
        updateVideoOutputFormat(capturer.currentGeometry())
        capturer.start(vSource.capturerObserver)
        val vTrack = f.createVideoTrack("video0", vSource)
        videoTrack = vTrack
        val sender = pc.addTrack(vTrack, listOf("stream0"))
        videoSender = sender
        applyVideoSenderParameters(sender)
        pc.transceivers
            .firstOrNull { it.mediaType == MediaStreamTrackTypeVideo && it.sender.id() == sender?.id() }
            ?.let(::preferH264Codec)

        val dcInit = DataChannel.Init().apply { ordered = true }
        val dc = pc.createDataChannel(SkydiveModels.DATA_CHANNEL_LABEL, dcInit)
            ?: error(AppLocaleManager.string(context, R.string.rt_skydive_rtc_dc_failed))
        dataChannel = dc
        dc.registerObserver(
            object : DataChannel.Observer {
                override fun onBufferedAmountChange(previousAmount: Long) = Unit
                override fun onStateChange() {
                    if (dc.state() == DataChannel.State.OPEN) {
                        onDataChannelOpen()
                    }
                }
                override fun onMessage(buffer: DataChannel.Buffer) {
                    val data = buffer.data
                    val bytes = ByteArray(data.remaining())
                    data.get(bytes)
                    if (!buffer.binary) {
                        onDataChannelMessage(String(bytes, Charsets.UTF_8))
                    }
                }
            },
        )

        val offer = createOfferSdp(pc)
        val preferredOffer = SessionDescription(offer.type, prioritizeH264InSdp(offer.description))
        setLocalSdp(pc, preferredOffer)
        withTimeoutOrNull(ICE_GATHER_TIMEOUT_MS) {
            firstCandidate.await()
            withTimeoutOrNull(ICE_AFTER_FIRST_CANDIDATE_MS) { gatheringDone.await() }
        }
        return pc.localDescription?.description
            ?: error(AppLocaleManager.string(context, R.string.rt_skydive_rtc_missing_sdp))
    }

    suspend fun applyAnswer(answerSdp: String) {
        if (!answerSupportsH264(answerSdp)) {
            error(AppLocaleManager.string(context, R.string.rt_skydive_rtc_no_h264))
        }
        val pc = peerConnection ?: error(AppLocaleManager.string(context, R.string.rt_skydive_rtc_pc_uninitialized))
        val hintedAnswer = applyVideoBitrateHintsToAnswer(answerSdp)
        if (hintedAnswer != answerSdp) {
            try {
                setRemoteSdp(pc, SessionDescription(SessionDescription.Type.ANSWER, hintedAnswer))
            } catch (_: IllegalStateException) {
                setRemoteSdp(pc, SessionDescription(SessionDescription.Type.ANSWER, answerSdp))
            }
        } else {
            setRemoteSdp(pc, SessionDescription(SessionDescription.Type.ANSWER, answerSdp))
        }
        // Re-apply after SDP negotiation so bitrate/fps/degradation preferences stay enforced.
        applyVideoSenderParameters(videoSender)
    }

    fun requestStatsLog(extra: String? = null) {
        val pc = peerConnection ?: return
        if (closed) return
        val nowMs = SystemClock.elapsedRealtime()
        runCatching {
            pc.getStats { report ->
                if (closed) return@getStats
                val summary = formatStatsSummary(report, nowMs, extra) ?: return@getStats
                Log.i(STATS_TAG, summary)
                onLogStats?.invoke(summary)
            }
        }.onFailure { }
    }

    fun updateVideoOutputFormat(geometry: SkydiveGeometry) {
        val vSource = videoSource ?: return
        val landscapeW = maxOf(geometry.videoWidth, geometry.videoHeight)
        val landscapeH = minOf(geometry.videoWidth, geometry.videoHeight)
        runCatching {
            // Configure both landscape and portrait targets so device rotation never crops or distorts frames.
            vSource.adaptOutputFormat(
                landscapeW,
                landscapeH,
                landscapeH,
                landscapeW,
                TARGET_FPS,
            )
        }.onFailure { }
    }

    fun setMicrophoneEnabled(enabled: Boolean) {
        runCatching { audioTrack?.setEnabled(enabled) }.onFailure { }
    }

    fun sendText(payload: String): Boolean {
        val dc = dataChannel ?: return false
        if (dc.state() != DataChannel.State.OPEN) return false
        val bytes = payload.toByteArray(Charsets.UTF_8)
        return runCatching {
            dc.send(DataChannel.Buffer(ByteBuffer.wrap(bytes), false))
        }.getOrDefault(false)
    }

    fun close() {
        if (closed) return
        closed = true
        runCatching {
            if (dataChannel?.state() == DataChannel.State.OPEN) {
                sendText(SkydiveEvents.buildSessionClose())
            }
        }.onFailure { }
        runCatching { dataChannel?.dispose() }.onFailure { }
        dataChannel = null
        videoSender = null
        runCatching { peerConnection?.close() }.onFailure { }
        runCatching { peerConnection?.dispose() }.onFailure { }
        peerConnection = null
        runCatching { videoTrack?.dispose() }.onFailure { }
        videoTrack = null
        runCatching { videoSource?.dispose() }.onFailure { }
        videoSource = null
        runCatching { audioTrack?.dispose() }.onFailure { }
        audioTrack = null
        runCatching { audioSource?.dispose() }.onFailure { }
        audioSource = null
        runCatching { factory?.dispose() }.onFailure { }
        factory = null
    }

    private fun applyVideoSenderParameters(sender: RtpSender?) {
        if (sender == null) return
        runCatching {
            val params = sender.parameters
            // Preserve native stream resolution during motion so small tablet UI text and game labels stay sharp.
            params.degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
            if (params.encodings.isNotEmpty()) {
                for (encoding in params.encodings) {
                    encoding.maxFramerate = TARGET_FPS
                    encoding.minBitrateBps = MIN_VIDEO_BITRATE_BPS
                    encoding.maxBitrateBps = MAX_VIDEO_BITRATE_BPS
                    encoding.scaleResolutionDownBy = 1.0
                }
            }
            sender.parameters = params
        }.onFailure { }
    }

    private fun preferH264Codec(transceiver: RtpTransceiver) {
        runCatching {
            val capabilities = factory?.getRtpSenderCapabilities(org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO)
                ?: return
            val h264 = capabilities.codecs.filter { codec ->
                codec.name.equals("H264", ignoreCase = true)
            }.sortedByDescending { codec ->
                val fmtp = codec.parameters["profile-level-id"]?.lowercase().orEmpty()
                val packetMode = codec.parameters["packetization-mode"]
                when {
                    fmtp.startsWith("42e01f") && packetMode == "1" -> 3
                    fmtp.startsWith("42e01f") -> 2
                    else -> 1
                }
            }
            if (h264.isNotEmpty()) {
                val others = capabilities.codecs.filterNot { it.name.equals("H264", ignoreCase = true) }
                transceiver.setCodecPreferences(h264 + others)
            }
        }.onFailure { }
    }

    private fun formatStatsSummary(
        report: RTCStatsReport,
        nowMs: Long,
        extra: String?,
    ): String? {
        var framesSent = -1L
        var framesEncoded = -1L
        var bytesSent = -1L
        var keyFramesEncoded = -1L
        var totalEncodeTimeSec = -1.0
        var reportedFps = -1.0
        var frameWidth = 0
        var frameHeight = 0
        var limReason = "none"
        var encoderImpl: String? = null
        var rttMs = -1.0
        var availKbps = -1L
        var srcFrames = -1L

        for (stat in report.statsMap.values) {
            val m = stat.members
            when (stat.type) {
                "outbound-rtp" -> {
                    val kind = (m["kind"] ?: m["mediaType"]) as? String
                    if (kind == "video") {
                        framesSent = m.longOr("framesSent", framesSent)
                        framesEncoded = m.longOr("framesEncoded", framesEncoded)
                        bytesSent = m.longOr("bytesSent", bytesSent)
                        keyFramesEncoded = m.longOr("keyFramesEncoded", keyFramesEncoded)
                        totalEncodeTimeSec = m.doubleOr("totalEncodeTime", totalEncodeTimeSec)
                        reportedFps = m.doubleOr("framesPerSecond", reportedFps)
                        frameWidth = m.longOr("frameWidth", frameWidth.toLong()).toInt()
                        frameHeight = m.longOr("frameHeight", frameHeight.toLong()).toInt()
                        (m["qualityLimitationReason"] as? String)?.takeIf(String::isNotBlank)?.let {
                            limReason = it
                        }
                        (m["encoderImplementation"] as? String)?.takeIf(String::isNotBlank)?.let {
                            encoderImpl = it
                        }
                    }
                }
                "candidate-pair" -> {
                    val state = m["state"] as? String
                    val nominated = m["nominated"] as? Boolean == true
                    if (nominated || state == "succeeded") {
                        val rttSec = m.doubleOr("currentRoundTripTime", -1.0)
                        if (rttSec >= 0.0) rttMs = rttSec * 1000.0
                        val availBps = m.doubleOr("availableOutgoingBitrate", -1.0)
                        if (availBps >= 0.0) availKbps = (availBps / 1000.0).toLong()
                    }
                }
                "media-source" -> {
                    val kind = m["kind"] as? String
                    if (kind == "video") {
                        srcFrames = m.longOr("frames", srcFrames)
                    }
                }
            }
        }

        if (framesSent < 0L && rttMs < 0.0) return null

        val prevMs = lastStatsMs
        val elapsedSec = if (prevMs > 0L && nowMs > prevMs) (nowMs - prevMs) / 1000.0 else 0.0
        var fps = reportedFps
        var kbps = -1L
        var avgEncMs = -1.0
        if (elapsedSec >= 0.5) {
            if (framesSent >= 0L && lastFramesSent >= 0L && framesSent >= lastFramesSent) {
                fps = (framesSent - lastFramesSent) / elapsedSec
            }
            if (bytesSent >= 0L && lastBytesSent >= 0L && bytesSent >= lastBytesSent) {
                kbps = ((bytesSent - lastBytesSent) * 8.0 / elapsedSec / 1000.0).toLong()
            }
            if (totalEncodeTimeSec >= 0.0 && lastTotalEncodeTimeSec >= 0.0 &&
                framesEncoded >= 0L && lastFramesEncoded >= 0L &&
                framesEncoded > lastFramesEncoded
            ) {
                avgEncMs = ((totalEncodeTimeSec - lastTotalEncodeTimeSec) / (framesEncoded - lastFramesEncoded)) * 1000.0
            }
        }
        lastStatsMs = nowMs
        if (framesSent >= 0L) lastFramesSent = framesSent
        if (bytesSent >= 0L) lastBytesSent = bytesSent
        if (totalEncodeTimeSec >= 0.0) lastTotalEncodeTimeSec = totalEncodeTimeSec
        if (framesEncoded >= 0L) lastFramesEncoded = framesEncoded

        return buildString(128) {
            if (frameWidth > 0 && frameHeight > 0) append("res=").append(frameWidth).append('x').append(frameHeight).append(' ')
            if (fps >= 0.0) append("fps=").append(formatOneDecimal(fps)).append(' ')
            if (kbps >= 0L) append("kbps=").append(kbps).append(' ')
            if (rttMs >= 0.0) append("rttMs=").append(rttMs.toLong()).append(' ')
            if (avgEncMs >= 0.0) append("encMs=").append(formatOneDecimal(avgEncMs)).append(' ')
            if (framesSent >= 0L) append("sent=").append(framesSent).append(' ')
            if (keyFramesEncoded >= 0L) append("kf=").append(keyFramesEncoded).append(' ')
            if (srcFrames >= 0L && framesSent >= 0L && srcFrames >= framesSent) {
                append("drop=").append(srcFrames - framesSent).append(' ')
            }
            append("lim=").append(limReason)
            if (!encoderImpl.isNullOrBlank()) append(" enc=").append(encoderImpl)
            if (availKbps >= 0L) append(" availKbps=").append(availKbps)
            if (!extra.isNullOrBlank()) append(' ').append(extra)
        }
    }

    private suspend fun createOfferSdp(pc: PeerConnection): SessionDescription =
        suspendCancellableCoroutine { cont ->
            val constraints = MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
                mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            }
            pc.createOffer(
                object : SdpObserver {
                    override fun onCreateSuccess(sdp: SessionDescription) {
                        if (cont.isActive) cont.resume(sdp)
                    }
                    override fun onSetSuccess() = Unit
                    override fun onCreateFailure(error: String?) {
                        if (cont.isActive) {
                            cont.resumeWithException(
                                IllegalStateException(
                                    AppLocaleManager.string(
                                        context,
                                        R.string.rt_skydive_rtc_create_offer_failed,
                                        error.orEmpty(),
                                    ),
                                ),
                            )
                        }
                    }
                    override fun onSetFailure(error: String?) = Unit
                },
                constraints,
            )
        }

    private suspend fun setLocalSdp(pc: PeerConnection, sdp: SessionDescription) =
        suspendCancellableCoroutine<Unit> { cont ->
            pc.setLocalDescription(
                object : SdpObserver {
                    override fun onCreateSuccess(sdp: SessionDescription) = Unit
                    override fun onSetSuccess() {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    override fun onCreateFailure(error: String?) = Unit
                    override fun onSetFailure(error: String?) {
                        if (cont.isActive) {
                            cont.resumeWithException(
                                IllegalStateException(
                                    AppLocaleManager.string(
                                        context,
                                        R.string.rt_skydive_rtc_set_local_failed,
                                        error.orEmpty(),
                                    ),
                                ),
                            )
                        }
                    }
                },
                sdp,
            )
        }

    private suspend fun setRemoteSdp(pc: PeerConnection, sdp: SessionDescription) =
        suspendCancellableCoroutine<Unit> { cont ->
            pc.setRemoteDescription(
                object : SdpObserver {
                    override fun onCreateSuccess(sdp: SessionDescription) = Unit
                    override fun onSetSuccess() {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    override fun onCreateFailure(error: String?) = Unit
                    override fun onSetFailure(error: String?) {
                        if (cont.isActive) {
                            cont.resumeWithException(
                                IllegalStateException(
                                    AppLocaleManager.string(
                                        context,
                                        R.string.rt_skydive_rtc_set_remote_failed,
                                        error.orEmpty(),
                                    ),
                                ),
                            )
                        }
                    }
                },
                sdp,
            )
        }

    companion object {
        const val TARGET_FPS = SkydiveProjectionCapturer.DEFAULT_TARGET_FPS
        const val STATS_INTERVAL_MS = 10_000L
        private const val STATS_TAG = "SkydiveStats"
        private const val MIN_VIDEO_BITRATE_BPS = 1_000_000
        private const val START_VIDEO_BITRATE_KBPS = 3_000
        private const val MAX_VIDEO_BITRATE_BPS = 10_000_000
        private const val ICE_GATHER_TIMEOUT_MS = 2_000L
        private const val ICE_AFTER_FIRST_CANDIDATE_MS = 450L

        private val MediaStreamTrackTypeVideo = org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO

        @Volatile
        private var factoryInitialized = false

        @Synchronized
        private fun ensureFactoryInitialized(appContext: Context) {
            if (factoryInitialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(appContext)
                    .createInitializationOptions(),
            )
            factoryInitialized = true
        }

        private fun Map<String, Any>.longOr(key: String, fallback: Long): Long =
            (this[key] as? Number)?.toLong() ?: fallback

        private fun Map<String, Any>.doubleOr(key: String, fallback: Double): Double =
            (this[key] as? Number)?.toDouble() ?: fallback

        private fun formatOneDecimal(value: Double): String {
            val tenths = round(value * 10.0).toLong()
            val whole = tenths / 10L
            val frac = abs(tenths % 10L)
            return "$whole.$frac"
        }

        fun answerSupportsH264(answerSdp: String): Boolean {
            var inVideo = false
            for (raw in answerSdp.lineSequence()) {
                val line = raw.trim()
                if (line.startsWith("m=", ignoreCase = true)) {
                    val cols = line.drop(2).split(Regex("\\s+"))
                    inVideo = cols.getOrNull(0)?.equals("video", ignoreCase = true) == true && cols.getOrNull(1) != "0"
                } else if (inVideo && line.startsWith("a=rtpmap:", ignoreCase = true) && line.contains("H264/90000", ignoreCase = true)) {
                    return true
                }
            }
            return false
        }

        private fun prioritizeH264InSdp(sdp: String): String {
            val lines = sdp.lines().toMutableList()
            var mVideoIdx = -1
            val h264Payloads = mutableListOf<String>()
            val preferredPayloads = mutableListOf<String>()
            var inVideo = false
            for (i in lines.indices) {
                val line = lines[i].trim()
                if (line.startsWith("m=", ignoreCase = true)) {
                    inVideo = line.startsWith("m=video ", ignoreCase = true)
                    if (inVideo) mVideoIdx = i
                } else if (inVideo && line.startsWith("a=rtpmap:", ignoreCase = true) && line.contains("H264/90000", ignoreCase = true)) {
                    val pt = line.substringAfter(':').substringBefore(' ')
                    h264Payloads.add(pt)
                } else if (inVideo && line.startsWith("a=fmtp:", ignoreCase = true)) {
                    val pt = line.substringAfter(':').substringBefore(' ')
                    if (pt in h264Payloads && line.contains("42e01f", ignoreCase = true)) {
                        preferredPayloads.add(pt)
                    }
                }
            }
            if (mVideoIdx < 0 || h264Payloads.isEmpty()) return sdp
            val parts = lines[mVideoIdx].split(Regex("\\s+"))
            if (parts.size <= 3) return sdp
            val header = parts.take(3)
            val payloads = parts.drop(3)
            val orderedH264 = (preferredPayloads + h264Payloads).distinct().filter { it in payloads }
            val rest = payloads.filterNot { it in orderedH264 }
            lines[mVideoIdx] = (header + orderedH264 + rest).joinToString(" ")
            return lines.joinToString("\r\n")
        }

        // Apply bitrate hints only to the local remote-description copy so the outgoing offer stays clean.
        private fun applyVideoBitrateHintsToAnswer(sdp: String): String {
            val lines = sdp.lines().toMutableList()
            var inVideo = false
            val h264Payloads = HashSet<String>()
            var modified = false
            for (i in lines.indices) {
                val line = lines[i].trim()
                if (line.startsWith("m=", ignoreCase = true)) {
                    inVideo = line.startsWith("m=video ", ignoreCase = true)
                } else if (inVideo && line.startsWith("a=rtpmap:", ignoreCase = true) && line.contains("H264/90000", ignoreCase = true)) {
                    h264Payloads.add(line.substringAfter(':').substringBefore(' '))
                } else if (inVideo && line.startsWith("a=fmtp:", ignoreCase = true)) {
                    val pt = line.substringAfter(':').substringBefore(' ')
                    if (pt in h264Payloads) {
                        val lower = line.lowercase()
                        val extras = mutableListOf<String>()
                        if ("x-google-min-bitrate=" !in lower) {
                            extras.add("x-google-min-bitrate=${MIN_VIDEO_BITRATE_BPS / 1000}")
                        }
                        if ("x-google-start-bitrate=" !in lower) {
                            extras.add("x-google-start-bitrate=$START_VIDEO_BITRATE_KBPS")
                        }
                        if ("x-google-max-bitrate=" !in lower) {
                            extras.add("x-google-max-bitrate=${MAX_VIDEO_BITRATE_BPS / 1000}")
                        }
                        if (extras.isNotEmpty()) {
                            val sep = if (line.endsWith(";")) "" else ";"
                            lines[i] = line + sep + extras.joinToString(";")
                            modified = true
                        }
                    }
                }
            }
            return if (modified) lines.joinToString("\r\n") else sdp
        }
    }
}
