package com.skeler.scanely.core.reports

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class ExitTraceTest {
    @Test fun `a freeze names what the main thread was doing`() {
        val trace = """
            ----- pid 4242 at 2026-12-18 10:00:00 -----
            Cmd line: com.skeler.scanely
            "Signal Catcher" daemon prio=10 tid=6 Runnable
              at some.other.Thread.run(Thread.java:1)

            "main" prio=5 tid=1 Sleeping
              | group="main" sCount=1 ucsCount=0 flags=1 obj=0x71 self=0xb4
              native: #00 pc 000000000009ee0c  /apex/com.android.runtime/lib64/bionic/libc.so (syscall+28)
              at java.lang.Thread.sleep(Native method)
              - sleeping on <0x0c1> (a java.lang.Object)
              at com.skeler.scanely.ui.Home${'$'}load.invoke(SourceFile:120)
              at tu.l(SourceFile)

            "worker" prio=5 tid=9 Waiting
              at a.b.c(SourceFile:9)
        """.trimIndent().lineSequence()
        assertEquals(
            listOf("java.lang.Thread.sleep", "com.skeler.scanely.ui.Home\$load.invoke:120", "tu.l"),
            ExitTrace.anrFrames(trace)
        )
    }

    @Test fun `a native crash names the crashed thread's functions, without paths or arguments`() {
        val crashed = frame(8, "abort", 156, "/apex/com.android.runtime/lib64/bionic/libc.so") + frame(0x40, "render(char const*)", 24, "/data/app/~~x/com.skeler/base.apk!libscanlypdf.so") +
            frame(4096, "", 0, "/system/lib64/libfoo.so")
        val tombstone = number(6, 77) + bytes(14, "abort: salary.pdf".toByteArray()) +
            bytes(16, number(1, 76) + bytes(2, bytes(4, frame(1, "other", 1, "/libother.so")))) +
            bytes(16, number(1, 77) + bytes(2, crashed))
        assertEquals(listOf("libscanlypdf.so.render:24", "libfoo.so:4096"), ExitTrace.tombstoneFrames(tombstone))
    }

    @Test fun `an unreadable trace gives no frames`() {
        assertEquals(emptyList<String>(), ExitTrace.anrFrames(sequenceOf("nothing here")))
        assertEquals(emptyList<String>(), ExitTrace.tombstoneFrames("not a tombstone".toByteArray()))
        assertEquals(emptyList<String>(), ExitTrace.tombstoneFrames(byteArrayOf(0x30, -1)))
        assertEquals(emptyList<String>(), ExitTrace.tombstoneFrames(ByteArray(0)))
    }

    private fun frame(relPc: Long, function: String, offset: Long, file: String) = bytes(
        4, number(1, relPc) + bytes(4, function.toByteArray()) + number(5, offset) + bytes(6, file.toByteArray())
    )

    private fun number(field: Int, value: Long) = varint(field.toLong() shl 3) + varint(value)

    private fun bytes(field: Int, value: ByteArray) =
        varint((field.toLong() shl 3) or 2) + varint(value.size.toLong()) + value

    private fun varint(value: Long): ByteArray = ByteArrayOutputStream().apply {
        var rest = value
        while (rest > 0x7f) {
            write((rest.toInt() and 0x7f) or 0x80)
            rest = rest ushr 7
        }
        write(rest.toInt())
    }.toByteArray()
}
