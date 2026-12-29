@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package net.streamdek.mobile.nativeapp

import android.net.Uri
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.SeekMap
import androidx.media3.extractor.SeekPoint
import androidx.media3.extractor.SniffFailure
import androidx.media3.extractor.TrackOutput
import androidx.media3.extractor.mkv.MatroskaExtractor
import kotlin.math.abs

// MPV seek rules for the inbuilt ExoPlayer (KING
// 2026-12-28), ported from StremBox's Exo engine where
// MPV is the seek benchmark:
// - in-buffer / small seek: EXACT frame, instant.
// - far out-of-buffer seek (>60s away): CLOSEST_SYNC
//   keyframe, so the host gets one range request at a
//   keyframe instead of exact-frame decode from far
//   behind.
// - target clamped to [0, duration] when known; a seek
//   after ENDED back into the title resumes playback.
// Returns true when the seek is a far out-of-buffer seek
// (the caller coalesces those for 300ms, like StremBox,
// so rapid far seeks do not each fire a range request).
internal fun ExoPlayer.isInBufferSeek(targetMs: Long): Boolean {
    val positionMs = currentPosition.coerceAtLeast(0L)
    return targetMs <= bufferedPosition.coerceAtLeast(0L) &&
        targetMs >= positionMs - 32_000L
}

internal fun ExoPlayer.isFarOutOfBufferSeek(targetMs: Long): Boolean {
    val positionMs = currentPosition.coerceAtLeast(0L)
    return !isInBufferSeek(targetMs) && abs(targetMs - positionMs) > 60_000L
}

internal fun ExoPlayer.seekWithMpvRule(targetMs: Long, logLabel: String) {
    val durationMs = duration
    val clampedMs = if (durationMs > 0L) {
        targetMs.coerceIn(0L, durationMs)
    } else {
        targetMs.coerceAtLeast(0L)
    }
    val farSeek = isFarOutOfBufferSeek(clampedMs)
    // Explicit setter call: the Java getter is non-null
    // and the setter nullable, so Kotlin exposes
    // seekParameters as a read-only val.
    setSeekParameters(
        if (farSeek) SeekParameters.CLOSEST_SYNC else SeekParameters.EXACT,
    )
    InAppLogger.info(
        "ExoPlayer/Android",
        "$logLabel fromMs=${currentPosition.coerceAtLeast(0L)} targetMs=$clampedMs " +
            "mode=${if (farSeek) "closestSync" else "exact"}",
    )
    val wasEnded = playbackState == Player.STATE_ENDED
    seekTo(clampedMs)
    if (wasEnded && clampedMs < durationMs) {
        playWhenReady = true
    }
}

// MPV-style estimate seek: FFmpeg seeks an index-less MKV
// by estimating the byte offset from duration + file
// size, then resyncing to the next cluster. Stock Media3
// instead reports an unseekable seek map and every seek
// restarts at 0. EstimateSeekExtractor reproduces the
// FFmpeg path: an unseekable Matroska source with known
// duration and content length gets an estimate SeekMap
// (byte = length * time / duration), and on seek the
// input is scanned forward to the next cluster header
// before the delegate extractor reads, because
// MatroskaExtractor.seek() only parses cleanly from a
// cluster boundary (the same alignment cues give).
// Landing time is approximate on VBR (sample timestamps
// then report the true position), exactly like MPV
// estimate seek. If no cluster sync exists within the
// scan limit, playback restarts from 0 instead of
// feeding garbage to the extractor and killing the
// source. Other containers keep their stock seek maps.
//
// Wiring: this wrapper sits outermost around the whole
// extractors factory and is Rewrappable, so the libass
// and AIOStreams innermost-Matroska replacements rebuild
// it around their extractor instead of dropping it; the
// Matroska check goes through underlyingImplementation
// for the same reason. The unseekable check uses
// isSeekable rather than the Unseekable type because
// AIOStreams wraps the seek map (read-back) before it
// reaches here.
internal fun ExtractorsFactory.withEstimateSeek(): ExtractorsFactory {
    val delegate = this
    return object : ExtractorsFactory {
        override fun createExtractors(): Array<Extractor> =
            wrap(delegate.createExtractors())

        override fun createExtractors(
            uri: Uri,
            responseHeaders: Map<String, List<String>>,
        ): Array<Extractor> = wrap(delegate.createExtractors(uri, responseHeaders))

        private fun wrap(extractors: Array<Extractor>): Array<Extractor> =
            Array<Extractor>(extractors.size) { EstimateSeekExtractor(extractors[it]) }
    }
}

private class EstimateSeekMap(
    private val durationUs: Long,
    private val contentLength: Long,
) : SeekMap {
    override fun isSeekable(): Boolean = true
    override fun getDurationUs(): Long = durationUs
    override fun getSeekPoints(timeUs: Long): SeekMap.SeekPoints {
        val clamped = timeUs.coerceIn(0L, durationUs)
        val byte = (contentLength.toDouble() * clamped.toDouble() /
            durationUs.toDouble()).toLong()
            .coerceIn(0L, maxOf(0L, contentLength - 1L))
        return SeekMap.SeekPoints(SeekPoint(clamped, byte))
    }
}

private class EstimateSeekExtractor(
    private val delegate: Extractor,
) : Extractor {

    private var contentLength = -1L
    private var estimateActive = false
    private var resyncPending = false

    override fun sniff(input: ExtractorInput): Boolean =
        delegate.sniff(input)

    override fun getSniffFailureDetails(): List<SniffFailure> =
        delegate.sniffFailureDetails

    override fun getUnderlyingImplementation(): Extractor =
        delegate.underlyingImplementation

    override fun init(output: ExtractorOutput) {
        delegate.init(object : ExtractorOutput {
            override fun track(id: Int, type: Int): TrackOutput =
                output.track(id, type)

            override fun endTracks() = output.endTracks()

            override fun seekMap(seekMap: SeekMap) {
                val durationUs = seekMap.durationUs
                if (delegate is MatroskaExtractor &&
                    !seekMap.isSeekable &&
                    durationUs > 0L && contentLength > 0L
                ) {
                    if (!estimateActive) {
                        InAppLogger.info(
                            "ExoPlayer/Android",
                            "estimate seek active durationUs=$durationUs contentLength=$contentLength",
                        )
                    }
                    estimateActive = true
                    output.seekMap(
                        EstimateSeekMap(durationUs, contentLength),
                    )
                } else {
                    output.seekMap(seekMap)
                }
            }
        })
    }

    override fun read(
        input: ExtractorInput,
        seekPosition: PositionHolder,
    ): Int {
        val remaining = input.length
        if (remaining > 0L) {
            val total = input.position + remaining
            if (total > contentLength) contentLength = total
        }
        if (resyncPending) {
            resyncPending = false
            if (!scanForCluster(input)) {
                InAppLogger.info(
                    "ExoPlayer/Android",
                    "estimate seek resync failed, restarting from 0",
                )
                delegate.seek(0L, 0L)
                seekPosition.position = 0L
                return Extractor.RESULT_SEEK
            }
        }
        return delegate.read(input, seekPosition)
    }

    override fun seek(position: Long, timeUs: Long) {
        resyncPending = estimateActive && position > 0L
        delegate.seek(position, timeUs)
    }

    override fun release() = delegate.release()

    // Scan forward to the next Matroska cluster header
    // (ID 1F43B675 + size varint + a plausible first
    // child element: Timestamp/SimpleBlock/BlockGroup/
    // PrevSize/Position). Peek-only until found, so no
    // bytes are consumed on a miss.
    private fun scanForCluster(input: ExtractorInput): Boolean {
        val buf = ByteArray(64 * 1024)
        var scanned = 0L
        val limit = 16L * 1024L * 1024L
        while (scanned < limit) {
            val remaining = input.length
            val window = if (remaining in 1L until buf.size.toLong()) {
                remaining.toInt()
            } else {
                buf.size
            }
            input.resetPeekPosition()
            if (!input.peekFully(buf, 0, window, true)) {
                input.resetPeekPosition()
                return false
            }
            val idx = findCluster(buf, window)
            input.resetPeekPosition()
            if (idx >= 0) {
                if (idx > 0) input.skipFully(idx, true)
                return true
            }
            if (window < buf.size) return false
            val step = buf.size - 16
            if (!input.skipFully(step, true)) return false
            scanned += step
        }
        return false
    }

    private fun findCluster(buf: ByteArray, length: Int): Int {
        var i = 0
        while (i + 16 <= length) {
            if (buf[i] == 0x1F.toByte() &&
                buf[i + 1] == 0x43.toByte() &&
                buf[i + 2] == 0xB6.toByte() &&
                buf[i + 3] == 0x75.toByte()
            ) {
                val sizeFirst = buf[i + 4].toInt() and 0xFF
                if (sizeFirst != 0) {
                    val varintLen =
                        Integer.numberOfLeadingZeros(sizeFirst) - 23
                    val childPos = i + 4 + varintLen
                    if (childPos < length) {
                        val childId = buf[childPos].toInt() and 0xFF
                        if (childId == 0xE7 || childId == 0xA3 ||
                            childId == 0xA0 || childId == 0xAB ||
                            childId == 0xA7
                        ) {
                            return i
                        }
                    }
                }
            }
            i++
        }
        return -1
    }
}
