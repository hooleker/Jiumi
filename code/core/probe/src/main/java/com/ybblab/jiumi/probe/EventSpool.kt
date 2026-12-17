// SPDX-FileCopyrightText: 2026 ybblab
// SPDX-License-Identifier: Apache-2.0

package com.ybblab.jiumi.probe

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets

/**
 * Append-only record of what the monitor observed, kept until the app has read it.
 *
 * Events go into segment files named after their first sequence number. Segments the app has read
 * are deleted on its next read, so the spool only grows while the app is not opened. Beyond
 * [limitBytes] (0: no limit), or when free space falls below [MIN_FREE_BYTES], the oldest segment
 * is dropped; the app sees the gap in sequence numbers and reports the loss.
 */
internal class EventSpool(
    private val directory: File,
    private val segmentBytes: Long = SEGMENT_BYTES,
    private val openSegment: (File) -> FileOutputStream = { FileOutputStream(it, true) }
) {
    @Volatile var limitBytes = DEFAULT_LIMIT_BYTES
    @Volatile var exclusions = MonitoringExclusions()
    @Volatile var writeFailureCount = 0L
        private set
    @Volatile var lastWriteError: String? = null
        private set

    @Synchronized fun lastSequence(): Long = seq

    private var seq: Long
    private var current: File
    private var currentBytes: Long
    private var currentStream: FileOutputStream? = null
    private var writesSinceTrim = 0
    private val epoch: Long
    private var rotateAfterWriteFailure = false
    // Cached byte cursor for sequential paged reads, avoiding O(M^2/P) re-parsing of already-read lines.
    private var readCursorFile: File? = null
    private var readCursorSeq = 0L
    private var readCursorOffset = 0L

    init {
        directory.mkdirs()
        val existing = segments()
        val last = existing.lastOrNull()
        val tail = last?.let(::scanTail)
        seq = tail?.sequence ?: 0L
        // Leave a damaged line in its original segment so that later writes cannot join it.
        // An empty successor also records the gap if the probe exits again before writing.
        current = if (last != null && !endsWithNewline(last)) {
            if (tail?.validLastLine != true) seq++
            segmentFile(seq + 1).also { it.createNewFile() }
        } else last ?: segmentFile(seq + 1)
        currentBytes = if (current.exists()) current.length() else 0L
        val identity = File(directory, "events-epoch")
        epoch = (if (existing.isEmpty()) null else runCatching { identity.readText().toLong() }.getOrNull())
            ?: java.security.SecureRandom().nextLong().ushr(1).coerceAtLeast(1L).also {
                val temp = File(directory, ".events-epoch")
                temp.writeText(it.toString())
                java.nio.file.Files.move(temp.toPath(), identity.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            }
    }

    @Synchronized
    fun append(event: JSONObject) {
        if (exclusions.blocksEvent(event)) return
        event.put("seq", ++seq)
        val rotated = currentBytes >= segmentBytes || rotateAfterWriteFailure
        if (rotated) {
            closeStream()
            current = segmentFile(seq)
            currentBytes = 0L
        }
        if (rotated || ++writesSinceTrim >= TRIM_EVERY) {
            writesSinceTrim = 0
            trim()
        }
        val line = (event.toString() + "\n").toByteArray(StandardCharsets.UTF_8)
        rotateAfterWriteFailure = true
        try {
            writeBytes(line)
        } catch (error: IOException) {
            // The failed write may have reached disk in part or in full. Retry only after rolling it back.
            rollbackWrite(error)
            trim()
            try {
                writeBytes(line)
            } catch (retryError: IOException) {
                rollbackWrite(retryError)
                writeFailureCount++
                lastWriteError = "${retryError.javaClass.simpleName}: ${retryError.message.orEmpty().take(120)}"
                throw retryError
            }
        }
        rotateAfterWriteFailure = false
    }

    private fun writeBytes(bytes: ByteArray) {
        val stream = currentStream ?: openSegment(current).also { currentStream = it }
        stream.write(bytes)
        currentBytes += bytes.size
    }

    private fun rollbackWrite(writeError: IOException) {
        closeStream()
        if (current.length() <= currentBytes) return
        try {
            RandomAccessFile(current, "rw").use { it.setLength(currentBytes) }
        } catch (rollbackError: IOException) {
            writeError.addSuppressed(rollbackError)
            throw writeError
        }
    }

    private fun closeStream() {
        runCatching { currentStream?.close() }
        currentStream = null
    }

    /**
     * Events after [after], oldest first, at most [max]. [after] is what the app has stored, so
     * segments that end at or before it are deleted. "first" is the oldest sequence still kept.
     */
    @Synchronized
    fun read(knownEpoch: Long, cursor: Long, max: Int): JSONObject {
        val after = cursor.takeIf { knownEpoch == epoch && it in 0..seq } ?: 0L
        val all = segments()
        all.zipWithNext().forEach { (segment, next) ->
            // Older probes could also write the successor's first sequence into this segment.
            if (firstSequence(next) <= after) {
                if (segment == readCursorFile) readCursorFile = null
                segment.delete()
            }
        }
        val remaining = segments()
        val events = JSONArray()
        var more = false
        var lastReadFile: File? = null
        var lastReadSeq = after
        var lastReadOffset = 0L
        for (file in remaining) {
            val startOffset = if (file == readCursorFile && after == readCursorSeq && readCursorOffset <= file.length()) {
                readCursorOffset
            } else 0L
            RandomAccessFile(file, "r").use { raf ->
                if (startOffset > 0L) raf.seek(startOffset)
                val reader = LineReader(raf, startOffset)
                while (true) {
                    val lineStart = reader.position
                    val line = reader.readLineUtf8() ?: break
                    val lineEnd = reader.position
                    val quickSeq = extractSeq(line)
                    if (quickSeq != null && quickSeq <= lastReadSeq) continue
                    val event = runCatching { JSONObject(line) }.getOrNull() ?: continue
                    val eventSeq = event.optLong("seq")
                    // A segment from an older probe may hold a duplicate after a failed write.
                    if (eventSeq <= lastReadSeq) continue
                    if (events.length() >= max) {
                        more = true
                        // Record offset right before the unread event if nothing was read yet in this file
                        if (lastReadFile == null) {
                            lastReadFile = file
                            lastReadSeq = after
                            lastReadOffset = lineStart
                        }
                        break
                    }
                    events.put(event)
                    lastReadFile = file
                    lastReadSeq = eventSeq
                    lastReadOffset = lineEnd
                }
            }
            if (more) break
        }
        if (lastReadFile != null) {
            readCursorFile = lastReadFile
            readCursorSeq = lastReadSeq
            readCursorOffset = lastReadOffset
        }
        val first = remaining.firstOrNull()?.let(::firstSequence) ?: (seq + 1)
        return JSONObject().put("epoch", epoch).put("events", events).put("last", seq).put("first", first).put("more", more)
    }

    /** Fast-path extraction of numeric `"seq":<long>` from a JSONL line to skip already-read rows without JSON parsing. */
    private fun extractSeq(line: String): Long? {
        val key = line.indexOf("\"seq\":")
        if (key < 0) return null
        var i = key + 6
        val n = line.length
        while (i < n && line[i] == ' ') i++
        if (i >= n || line[i] !in '0'..'9') return null
        var v = 0L
        while (i < n) {
            val c = line[i]
            if (c !in '0'..'9') break
            v = v * 10L + (c - '0')
            i++
        }
        return v
    }

    /** Buffered UTF-8 line reader over [RandomAccessFile] that tracks exact byte offsets. */
    private class LineReader(private val raf: RandomAccessFile, startOffset: Long) {
        private val buf = ByteArray(16_384)
        private var bufPos = 0
        private var bufLen = 0
        private val line = ByteArrayOutputStream(512)
        var position = startOffset
            private set

        fun readLineUtf8(): String? {
            line.reset()
            var any = false
            while (true) {
                if (bufPos >= bufLen) {
                    bufLen = raf.read(buf)
                    bufPos = 0
                    if (bufLen <= 0) break
                }
                any = true
                var nl = -1
                for (i in bufPos until bufLen) {
                    if (buf[i] == '\n'.code.toByte()) { nl = i; break }
                }
                if (nl >= 0) {
                    val count = nl - bufPos
                    if (count > 0) line.write(buf, bufPos, count)
                    position += (count + 1).toLong()
                    bufPos = nl + 1
                    return line.toString(StandardCharsets.UTF_8.name()).trimEnd('\r')
                } else {
                    val count = bufLen - bufPos
                    line.write(buf, bufPos, count)
                    position += count.toLong()
                    bufPos = bufLen
                }
            }
            return if (any) line.toString(StandardCharsets.UTF_8.name()).trimEnd('\r') else null
        }

        private class ByteArrayOutputStream(initial: Int) : java.io.ByteArrayOutputStream(initial)
    }

    @Synchronized
    fun sizeBytes(): Long = segments().sumOf { it.length() }

    /** Drops the oldest segments while over the limit or short of space; the current one stays. */
    private fun trim() {
        var all = segments()
        var total = all.sumOf { it.length() }
        while (all.size > 1) {
            val over = limitBytes > 0 && total > limitBytes
            val short = directory.usableSpace < MIN_FREE_BYTES
            if (!over && !short) break
            val oldest = all.first()
            total -= oldest.length()
            if (oldest == readCursorFile) readCursorFile = null
            oldest.delete()
            all = all.drop(1)
        }
    }

    private fun segments(): List<File> =
        directory.listFiles { f -> f.name.startsWith(PREFIX) && f.name.endsWith(SUFFIX) }.orEmpty()
            .sortedBy(::firstSequence)

    private fun segmentFile(firstSeq: Long) = File(directory, "$PREFIX$firstSeq$SUFFIX")

    private fun firstSequence(file: File): Long = file.name.removePrefix(PREFIX).removeSuffix(SUFFIX).toLongOrNull() ?: 0L

    private data class Tail(val sequence: Long, val validLastLine: Boolean)

    private fun scanTail(file: File): Tail {
        var last = firstSequence(file) - 1
        var valid = false
        file.forEachLine { line ->
            val sequence = sequenceOf(line)
            valid = sequence != null
            if (sequence != null) last = sequence
        }
        return Tail(last, valid)
    }

    private fun sequenceOf(line: String): Long? =
        runCatching { JSONObject(line).getLong("seq") }.getOrNull()

    private fun endsWithNewline(file: File): Boolean {
        val length = file.length()
        if (length == 0L) return true
        return RandomAccessFile(file, "r").use {
            it.seek(length - 1)
            it.read() == '\n'.code
        }
    }

    companion object {
        private const val PREFIX = "events-"
        private const val SUFFIX = ".jsonl"
        const val SEGMENT_BYTES = 8L * 1024 * 1024
        const val DEFAULT_LIMIT_BYTES = 256L * 1024 * 1024
        /** Whatever the limit, the monitor never fills the phone. */
        const val MIN_FREE_BYTES = 512L * 1024 * 1024
        private const val TRIM_EVERY = 64
    }
}
