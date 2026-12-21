package io.github.saltmango.navbeam.aa

import android.view.Surface

/**
 * Owns the video side of an Android Auto session: reassembles incoming video packets via [AapVideo],
 * decouples the AAP read thread via [AaVideoPipe], and decodes H.264 access units onto the attached
 * [Surface] via [VideoDecoder].
 */
internal class AaVideoSink(
    stats: AaStats? = null,
    compositorBusyMs: () -> Long = { 0L },
    private val requestKeyframe: () -> Unit,
) {
    private val decoder = VideoDecoder().apply {
        downstreamBusyMs = compositorBusyMs
        fallbackWidth = AaVideo.WIDTH
        fallbackHeight = AaVideo.HEIGHT
        onDecoderError = requestKeyframe
        onFrameLost = { why -> video.frameLost(why) }
        onDecoded = stats?.let { s -> { latencyUs -> s.decoded(latencyUs) } }
    }
    private val pipe: AaVideoPipe = AaVideoPipe(
        decode = decoder::decode,
        onDropped = { video.decoderBehind() },
        onFailed = { video.frameLost("the decoder failed on a frame") },
        decoderReady = { decoder.isRunning },
    ).apply { start() }
    private val video: AapVideo = AapVideo(decode = pipe::put, onFrameCorrupted = requestKeyframe, stats = stats)

    /** Attach or detach the target [Surface]. Passing `null` or a new surface stops any running codec cleanly. */
    fun setSurface(surface: Surface?) = decoder.setSurface(surface)

    fun process(message: AapMessage): Boolean = video.process(message)

    /** Deterministically stops the pipe, reassembler, and codec for session teardown. */
    fun release() {
        video.release()
        pipe.stop()
        decoder.stop("session over")
    }
}
