package com.skeler.scanely.core.reports

/**
 * Code locations from the traces Android keeps for a freeze (text) and a native crash (a protobuf
 * `Tombstone`, AOSP system/core/debuggerd/proto/tombstone.proto). Both also hold memory, log lines
 * and file paths; only class, function and library names are read out.
 */
internal object ExitTrace {
    const val FRAME_COUNT = 5
    private const val NAME_MAX = 160
    private val NAME_CHARS = Regex("[^A-Za-z0-9_.$<>]")
    private val JAVA_FRAME = Regex("""^\s+at ([^\s(]+)\((?:[^:)]*:(\d+))?.*""")

    /** The main thread's top frames: it is the thread that stopped answering. */
    fun anrFrames(lines: Sequence<String>): List<String> = lines
        .dropWhile { !it.startsWith("\"main\"") }
        .takeWhile { it.isNotBlank() }
        .mapNotNull(JAVA_FRAME::matchEntire)
        .take(FRAME_COUNT)
        .map { frame(it.groupValues[1], it.groupValues[2].toLongOrNull() ?: 0) }
        .toList()

    /** The crashed thread's top frames, or nothing when the trace is not a readable tombstone. */
    fun tombstoneFrames(bytes: ByteArray): List<String> = try {
        val tombstone = ProtoFields(bytes)
        val crashed = tombstone.number(TOMBSTONE_TID)
        val thread = tombstone.messages(TOMBSTONE_THREADS).firstOrNull { it.number(MAP_KEY) == crashed }
            ?.messages(MAP_VALUE)?.firstOrNull()
        val frames = thread?.messages(THREAD_BACKTRACE).orEmpty()
        frames.dropWhile { library(it) in ABORT_LIBRARIES }.ifEmpty { frames }.take(FRAME_COUNT).map(::nativeFrame)
    } catch (_: IndexOutOfBoundsException) {
        emptyList()
    } catch (_: IllegalArgumentException) {
        emptyList()
    }

    private fun library(frame: ProtoFields) = frame.text(FRAME_FILE).substringAfterLast('/').substringAfterLast('!')

    private fun nativeFrame(frame: ProtoFields): String {
        val function = frame.text(FRAME_FUNCTION).substringBefore('(')
        return if (function.isEmpty()) {
            frame(library(frame), frame.number(FRAME_REL_PC))
        } else {
            frame("${library(frame)}.$function", frame.number(FRAME_FUNCTION_OFFSET))
        }
    }

    /** `name:position`; the Worker takes a position of at most ten digits that does not start with 0. */
    private fun frame(name: String, position: Long): String {
        val safe = FailureReporter.safe(name, NAME_CHARS, NAME_MAX)
        return if (position in 1..Int.MAX_VALUE) "$safe:$position" else safe
    }

    /** What every abort passes through on its way down; the code that failed is the frame below them. */
    private val ABORT_LIBRARIES = setOf("libc.so", "libart.so", "libbase.so", "libc++_shared.so")

    private const val TOMBSTONE_TID = 6
    private const val TOMBSTONE_THREADS = 16
    private const val MAP_KEY = 1
    private const val MAP_VALUE = 2
    private const val THREAD_BACKTRACE = 4
    private const val FRAME_REL_PC = 1
    private const val FRAME_FUNCTION = 4
    private const val FRAME_FUNCTION_OFFSET = 5
    private const val FRAME_FILE = 6
}

/** The fields of one protobuf message: enough of the wire format to read a tombstone. */
private class ProtoFields(private val bytes: ByteArray, private var at: Int = 0, private val end: Int = bytes.size) {
    private val numbers = HashMap<Int, Long>()
    private val blocks = HashMap<Int, MutableList<IntRange>>()

    init {
        while (at < end) {
            val tag = varint()
            val field = (tag ushr TYPE_BITS).toInt()
            when ((tag and TYPE_MASK).toInt()) {
                VARINT -> numbers[field] = varint()
                FIXED64 -> at += Long.SIZE_BYTES
                BLOCK -> {
                    val size = varint()
                    require(size in 0..(end - at).toLong())
                    blocks.getOrPut(field) { mutableListOf() } += at until at + size.toInt()
                    at += size.toInt()
                }
                FIXED32 -> at += Int.SIZE_BYTES
                else -> throw IllegalArgumentException("Unknown wire type")
            }
        }
    }

    fun number(field: Int): Long = numbers[field] ?: 0

    fun text(field: Int): String =
        blocks[field]?.last()?.let { String(bytes, it.first, it.last - it.first + 1, Charsets.UTF_8) }.orEmpty()

    fun messages(field: Int): List<ProtoFields> =
        blocks[field].orEmpty().map { ProtoFields(bytes, it.first, it.last + 1) }

    private fun varint(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            require(shift < Long.SIZE_BITS)
            val byte = bytes[at++].toInt()
            value = value or ((byte and VARINT_PAYLOAD).toLong() shl shift)
            if (byte >= 0) return value
            shift += VARINT_PAYLOAD_BITS
        }
    }

    private companion object {
        const val TYPE_BITS = 3
        const val TYPE_MASK = 7L
        const val VARINT = 0
        const val FIXED64 = 1
        const val BLOCK = 2
        const val FIXED32 = 5
        const val VARINT_PAYLOAD = 0x7f
        const val VARINT_PAYLOAD_BITS = 7
    }
}
