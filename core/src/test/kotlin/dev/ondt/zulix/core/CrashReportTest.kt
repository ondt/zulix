package dev.ondt.zulix.core

import dev.ondt.zulix.core.crash.CrashFile
import dev.ondt.zulix.core.crash.CrashKind
import dev.ondt.zulix.core.crash.CrashReports
import dev.ondt.zulix.core.crash.CrashScrub
import dev.ondt.zulix.core.crash.DeviceInfo
import dev.ondt.zulix.core.crash.RecentLog
import dev.ondt.zulix.core.crash.Tombstone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.ZoneOffset

class CrashReportTest {
    private val device = DeviceInfo("0.11.39", 98, "14", 34, "Google", "Pixel 6")
    private val key = "aZ3kQ9pLm2Xv7Rt1Yb8Nc4Wd6Fe0Gh5J"

    // region Scrubbing

    @Test fun `known secrets go wherever they are`() {
        val text = CrashScrub.scrub("key $key and email me@example.org", listOf(key, "me@example.org"))
        assertEquals("key [removed] and email [removed]", text)
    }

    @Test fun `keys and tokens go by their shape`() {
        assertEquals("failed for [removed] now", CrashScrub.scrub("failed for $key now"))
        val fcm = "dXk3bQ:APA91bHqL0rT9z_xYw2Kp8sMn4Vb6Jc1Ld5Fg7Hh3Ze0Aq"
        assertFalse(CrashScrub.scrub(fcm).contains("APA91bHqL0rT9z"))
    }

    @Test fun `stack traces, thread names, build IDs and mangled names are kept`() {
        val lines = listOf(
            "\tat dev.ondt.zulix.ui.feed.FeedScreenKt.FeedScreen(FeedScreen.kt:123)",
            "Thread: DefaultDispatcher-worker-12",
            "  #00 pc 000000000001a2b4  /system/lib64/libc.so (abort+164) (BuildId: 3e2b9f5a8d1c4e7f0a6b2c9d8e1f4a3b)",
            "  #01 pc 0000000000012345  /lib/libart.so (_ZN3art6Thread14DumpJavaStackERNSt3__113basic_ostreamIcEE+12)",
            "id 123e4567-e89b-12d3-a456-426614174000",
            "java.lang.Object@5e2de80",
            "androidx.compose.runtime.ComposableSingletons\$ZulixAppKt\$lambda-1\$1.invoke(ZulixApp.kt:40)",
        )
        for (line in lines) assertEquals(line, CrashScrub.scrub(line))
    }

    @Test fun `URLs lose their query strings and logins`() {
        assertEquals(
            "GET https://chat.example.org/api/v1/messages?[removed] failed",
            CrashScrub.scrub("GET https://chat.example.org/api/v1/messages?anchor=newest&narrow=%5B%5D failed"),
        )
        assertEquals(
            "https://[removed]@chat.example.org/user_uploads/1/ab/file.png",
            CrashScrub.scrub("https://me:secret@chat.example.org/user_uploads/1/ab/file.png"),
        )
        assertEquals("see https://chat.example.org/?[removed] for", CrashScrub.scrub("see https://chat.example.org/#narrow/channel/1 for"))
    }

    @Test fun `emails, auth headers and passwords go`() {
        assertEquals("from [email removed]", CrashScrub.scrub("from someone.else+tag@mail.example.co.uk"))
        assertEquals("Authorization: [removed]", CrashScrub.scrub("Authorization: Basic bWVAZXhhbXBsZS5vcmc6c2VjcmV0"))
        assertEquals("with Bearer [removed]", CrashScrub.scrub("with Bearer abc.def-ghi"))
        assertEquals("password=[removed]&x", CrashScrub.scrub("password=hunter2&x"))
        assertEquals("{\"api_key\": \"[removed]\"}", CrashScrub.scrub("{\"api_key\": \"short\"}"))
    }

    @Test fun `quoted JSON and server replies, which can hold messages, go`() {
        assertEquals(
            "Unexpected JSON token at offset 12: x\nJSON input: [removed]\nnext",
            CrashScrub.scrub("Unexpected JSON token at offset 12: x\nJSON input: {\"content\":\"hello there\"}\nnext"),
        )
        assertEquals(
            "invalid: 400 Bad Request. Text: \"[removed]",
            CrashScrub.scrub("invalid: 400 Bad Request. Text: \"{\"msg\":\"your message text\"}\""),
        )
    }

    @Test fun `an API request's error keeps what failed but not the key, the query or the reply`() {
        val message = "Client request(GET https://chat.example.org/api/v1/messages?anchor=newest&api_key=$key) invalid: " +
            "401 Unauthorized. Text: \"{\"result\":\"error\",\"msg\":\"hello from a private message\"}\""
        assertEquals(
            "Client request(GET https://chat.example.org/api/v1/messages?[removed]) invalid: 401 Unauthorized. Text: \"[removed]",
            CrashScrub.scrub(message),
        )
    }

    @Test fun `keys in key=value and JSON shapes go, whatever their length`() {
        assertEquals("api_key=[removed] x", CrashScrub.scrub("api_key=abc x"))
        assertEquals("apiKey: [removed]", CrashScrub.scrub("apiKey: abc123"))
        assertEquals("push_token=[removed], next", CrashScrub.scrub("push_token=abcdef, next"))
        assertEquals("\"password\":\"[removed]\"", CrashScrub.scrub("\"password\":\"p4ss w\""))
        assertEquals("Cookie: [removed]", CrashScrub.scrub("Cookie: sessionid=abc; csrftoken=def"))
    }

    @Test fun `basic auth's encoded login goes even without its header`() {
        val encoded = java.util.Base64.getEncoder().encodeToString("me@example.org:$key".toByteArray())
        assertFalse(CrashScrub.scrub("credentials $encoded").contains(encoded.take(12)))
    }

    @Test fun `short secrets are left alone, so a short email part can't eat the report`() {
        assertEquals("abc in a frame", CrashScrub.scrub("abc in a frame", listOf("abc")))
    }

    @Test fun `the session's own log lines stay readable`() {
        val lines = listOf(
            "Connection: register failed after 1234 ms, failure 3, java.net.UnknownHostException: chat.example.org",
            "Connection: the server dropped queue 1734567890:42, starting over",
            "Topic previews: fetching 12 messages of channel 7 failed: java.io.IOException: closed",
        )
        for (line in lines) assertEquals(line, CrashScrub.scrub(line))
    }

    @Test fun `exits seen by Android are scrubbed too, traces included`() {
        val trace = "\"main\" prio=5 tid=1 Native\n  at x.y(Z.kt:1)\n  - waiting on https://chat.example.org/a?api_key=$key\n"
        val report = CrashReports.exit(
            CrashKind.ANR, 0, ZoneOffset.UTC, device.app, device,
            "Input dispatching timed out for me@example.org", "on screen", trace, listOf(key),
        )
        assertFalse(report.contains(key))
        assertFalse(report.contains("me@example.org"))
        assertTrue(report.contains("https://chat.example.org/a?[removed]"))
        assertTrue(report.contains("  at x.y(Z.kt:1)"))
    }

    // endregion

    // region Reports

    @Test fun `an uncaught crash's report has the details, causes and suppressed exceptions`() {
        val cause = IOException("socket closed")
        val error = IllegalStateException("couldn't show it", cause).apply { addSuppressed(RuntimeException("also this")) }
        val report = CrashReports.uncaught(
            timeMillis = 1_766_150_000_000,
            zone = ZoneOffset.UTC,
            device = device,
            threadName = "main",
            error = error,
            screens = "Home > About > Licenses",
            log = listOf("12:00:00.000 Connection: back on screen"),
            secrets = listOf(key),
        )
        assertTrue(report.startsWith("Zulix crash report\nKind: Crash (uncaught exception)\nTime: 2025-12-19 13:13:20.000 +00:00\n"))
        for (expected in listOf(
            "App: Zulix 0.11.39 (98)", "Android: 14 (API 34)", "Device: Google Pixel 6", "Thread: main",
            "Screens: Home > About > Licenses", "java.lang.IllegalStateException: couldn't show it",
            "Caused by: java.io.IOException: socket closed", "Suppressed: java.lang.RuntimeException: also this",
            "Recent Zulix log, oldest first:\n12:00:00.000 Connection: back on screen",
        )) {
            assertTrue(expected, report.contains(expected))
        }
    }

    @Test fun `a report never holds the key, even in an exception's message`() {
        val report = CrashReports.uncaught(0, ZoneOffset.UTC, device, "main", RuntimeException("key is $key"), null, emptyList(), listOf(key))
        assertFalse(report.contains(key))
    }

    @Test fun `an exception whose toString throws still gives its frames`() {
        val error = object : RuntimeException() {
            override fun toString(): String = throw IllegalStateException()
        }
        assertTrue(CrashReports.stackTrace(error).contains("\tat "))
    }

    @Test fun `exits seen by Android say what's known and cap long traces`() {
        val trace = "----- pid 123 at 2026-12-19 -----\n" + "x".repeat(CrashReports.MAX_TRACE_CHARS + 100)
        val report = CrashReports.exit(
            CrashKind.ANR, 0, ZoneOffset.UTC, "Zulix 0.11.38 (97)", device,
            "Input dispatching timed out", "in the foreground", trace, emptyList(),
        )
        assertTrue(report.contains("Kind: App not responding (ANR)\n"))
        assertTrue(report.contains("App: Zulix 0.11.38 (97)\n"))
        assertTrue(report.contains("Android says: Input dispatching timed out\n"))
        assertTrue(report.contains("ANR trace:\n----- pid 123"))
        assertTrue(report.contains("[... 134 more characters left out]"))
        assertTrue(report.length <= CrashReports.MAX_CHARS + 100)

        val crash = CrashReports.exit(CrashKind.CRASH, 0, ZoneOffset.UTC, device.app, device, null, null, null, emptyList())
        assertTrue(crash.contains("Android says: (nothing)\n"))
        assertTrue(crash.contains("no stack trace"))
    }

    @Test fun `file names round trip, and only the newest are kept`() {
        val file = CrashFile(1_766_150_000_000, CrashKind.NATIVE)
        assertEquals("crash-1766150000000-native.txt", file.name)
        assertEquals(file, CrashFile.parse(file.name))
        assertNull(CrashFile.parse("../crash-1-java.txt"))
        assertNull(CrashFile.parse("crash-1-other.txt"))
        assertNull(CrashFile.parse("state"))
        val names = (1..7).map { CrashFile(it.toLong(), CrashKind.JAVA).name } + "state"
        assertEquals(listOf(2L, 1L), CrashFile.beyond(names, keep = 5).map { CrashFile.parse(it)!!.timeMillis })
    }

    @Test fun `the recent log keeps its last lines, scrubbed`() {
        val log = RecentLog(capacity = 3).apply { secrets = listOf("me@example.org") }
        for (i in 1..5) log.add("line $i for me@example.org at https://x.example.org/a?b=c", atMillis = i * 1000L)
        assertEquals(
            listOf(
                "00:00:03.000 line 3 for [removed] at https://x.example.org/a?[removed]",
                "00:00:04.000 line 4 for [removed] at https://x.example.org/a?[removed]",
                "00:00:05.000 line 5 for [removed] at https://x.example.org/a?[removed]",
            ),
            log.snapshot(ZoneOffset.UTC),
        )
    }

    // endregion

    // region Tombstones

    @Test fun `a protobuf tombstone reads like a text one`() {
        fun frame(relPc: Long, function: String, offset: Long, file: String) = message {
            varint(1, relPc)
            string(4, function)
            varint(5, offset)
            string(6, file)
            string(8, "ab12cd")
        }
        fun thread(id: Int, name: String, vararg frames: ByteArray) = message {
            varint(1, id.toLong())
            string(2, name)
            frames.forEach { bytes(4, it) }
        }
        val tombstone = message {
            string(2, "google/oriole/oriole:14/AP2A/1:user/release-keys")
            varint(6, 200)
            string(9, "dev.ondt.zulix")
            bytes(
                10,
                message {
                    varint(1, 11)
                    string(2, "SIGSEGV")
                    string(4, "SEGV_MAPERR")
                    varint(8, 1)
                    varint(9, 0x10)
                },
            )
            string(14, "")
            bytes(15, message { string(1, "null pointer dereference") })
            bytes(
                16,
                message {
                    varint(1, 100)
                    bytes(2, thread(100, "main", frame(0x10, "epoll_wait", 8, "/system/lib64/libc.so")))
                },
            )
            bytes(
                16,
                message {
                    varint(1, 200)
                    bytes(
                        2,
                        thread(
                            200,
                            "DefaultDispatch",
                            frame(0x1a2b, "sodium_crypto", 44, "/data/app/lib/arm64/libsodium.so"),
                            frame(0x99, "", 0, "/data/app/lib/arm64/libjnidispatch.so"),
                        ),
                    )
                },
            )
            bytes(
                18,
                message {
                    string(1, "main")
                    string(2, "a private log line")
                },
            )
        }
        val text = Tombstone.toText(tombstone)
        assertEquals(
            """
            Process: dev.ondt.zulix
            Signal: SIGSEGV (SEGV_MAPERR), fault address 0x10
            Cause: null pointer dereference

            Thread "DefaultDispatch" (tid 200), crashed:
              #00 pc 0000000000001a2b  /data/app/lib/arm64/libsodium.so (sodium_crypto+44) (BuildId: ab12cd)
              #01 pc 0000000000000099  /data/app/lib/arm64/libjnidispatch.so (BuildId: ab12cd)

            Thread "main" (tid 100):
              #00 pc 0000000000000010  /system/lib64/libc.so (epoll_wait+8) (BuildId: ab12cd)

            """.trimIndent(),
            text,
        )
        assertFalse(text.contains("private log line"))
        // Read only so far: what came before the cut is still there.
        assertEquals(text, Tombstone.toText(tombstone.copyOf(tombstone.size - 5)))
    }

    @Test fun `a record of another shape lists its strings, without logs`() {
        val other = message {
            string(3, "something odd")
            bytes(5, message { string(1, "nested text") })
            bytes(18, message { string(2, "a log line") })
        }
        assertEquals("Text found in Android's record of it:\nsomething odd\nnested text", Tombstone.toText(other))
    }

    @Test fun `text traces stay as they are`() {
        val anr = "----- pid 123 at 2026-12-19 12:00:00 -----\nCmd line: dev.ondt.zulix\n"
        assertEquals(anr, Tombstone.toText(anr.toByteArray()))
    }

    // endregion

    private class Writer {
        val out = ByteArrayOutputStream()
        private fun raw(value: Long) {
            var v = value
            while (v and 0x7fL.inv() != 0L) {
                out.write(((v and 0x7f) or 0x80).toInt())
                v = v ushr 7
            }
            out.write(v.toInt())
        }
        fun varint(number: Int, value: Long) {
            raw((number shl 3).toLong())
            raw(value)
        }
        fun bytes(number: Int, value: ByteArray) {
            raw(((number shl 3) or 2).toLong())
            raw(value.size.toLong())
            out.write(value)
        }
        fun string(number: Int, value: String) = bytes(number, value.toByteArray())
    }

    private fun message(build: Writer.() -> Unit): ByteArray = Writer().apply(build).out.toByteArray()
}
