package com.foxnet.app.ui.logs

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant
import java.time.ZoneOffset

class DiagnosticExportTest {
    @get:Rule val temp = TemporaryFolder()
    private val now = Instant.parse("2026-03-05T12:00:00Z")
    private fun export(hours: Int) = DiagnosticExport.write(
        temp.root, File(temp.root, "cache"), "test", hours, now, ZoneOffset.UTC,
    )

    @Test fun wholeWindowAcrossMidnightAndBackups() {
        temp.newFile("2026-03-04.log.bak1").writeText("2026-03-04 12:00:00|I|FptnService|State transition -> CONNECTED\n")
        temp.newFile("2026-03-04.log").writeText("2026-03-04 23:59:59.999|I|NetDiag|ws_failed node=1\n")
        temp.newFile("2026-03-05.log").writeText("2026-03-05 00:01:00.024|I|NetDiag|auto_result code=609 ms=726\n")
        temp.newFile("2026-03-03.log").writeText("2026-03-03 02:00:00|I|NetDiag|app build=1\n")
        val lines = export(24)!!.readLines()
        assertEquals(4, lines.size)
        assertTrue(lines[1].endsWith("CONNECTED"))
        assertTrue(lines[2].endsWith("node=1"))
        assertTrue(lines[3].endsWith("ms=726"))
        assertEquals(5, export(168)!!.readLines().size)
    }

    @Test fun dropsPrivateDataAndKeepsCodes() {
        temp.newFile("2026-03-05.log").writeText(
            listOf(
                "D|SharedPrefUtils|Saved packages=secret",
                "I|TcpRelay|Relay opened [dst=192.0.2.1:443]",
                "I|NetDiag|api token=secret",
                "W|Other|password=secret",
                "E|SpeedTestUtils|Speed test execution failed: Login failed for 192.0.2.1 [code=609]",
                "I|NetDiag|traffic connection=1 node=3 tunIn=0 tunOut=33 lastRxAgoMs=-1 open=true",
            ).joinToString("\n") { "2026-03-05 11:00:00.001|" + it },
        )
        val content = export(24)!!.readText()
        assertFalse(content.contains("secret"))
        assertFalse(content.contains("192.0.2.1"))
        assertTrue(content.contains("609"))
        assertTrue(content.contains("lastRxAgoMs=-1"))
    }

    @Test fun recoveryAndLifecycleIncludeOnlySafeMetadata() {
        val records = listOf(
            "selection mode=PINNED",
            "selection mode=AUTO",
            "restore_failed node=1 login=true used=3 max=35 threshold=15 next=SCAN",
            "auto_alternatives skipped=1 candidates=7",
            "auto_retry used=5 max=35 delaySec=2 code=ALL_SERVERS_UNREACHABLE",
            "dns_config connection=1 mode=CUSTOM dnsV6=false tunV6=true perApp=ONLY_ALLOWED",
            "lifecycle event=STOP source=HOME state=RECONNECTING",
            "previous_exit timeMs=1 reason=3 status=0 importance=100",
            "recovery action=REBUILD node=1 used=4",
            "wait_caps network=CELLULAR notSuspended=false",
            "channel_ready connection=1 node=3 index=2 sessionMs=540000 protected=true",
            "first_rx connection=1 node=3 afterMs=271",
            "package_event action=ADDED replacing=false listed=true connection=1",
        )
        val input = records + listOf("package_event package=private", "lifecycle phone=123",
            "recovery token=private", "channel_ready address=private",
            "dns_config address=private", "dns_config ip=192.0.2.1", "selection username=private")
        temp.newFile("2026-03-05.log").writeText(
            input.joinToString("\n") { "2026-03-05 11:00:00.001|I|NetDiag|" + it },
        )
        assertEquals(records, export(24)!!.readLines().drop(1).map { it.substringAfterLast('|') })
    }

    @Test fun rejectsEmptyAndOldData() {
        temp.newFile("2026-03-04.log").writeText("2026-03-04 11:59:59.999|I|NetDiag|app build=2\n")
        assertNull(export(24))
        assertTrue(File(temp.root, "cache").listFiles()!!.isEmpty())
    }

    @Test fun streamsPastOldSizeLimit() {
        val file = temp.newFile("2026-03-05.log")
        file.bufferedWriter().use { writer ->
            repeat(12000) {
                writer.appendLine("2026-03-05 08:05:01.100|I|NetDiag|ping_result node=2 ms=820 result=ok")
            }
        }
        assertTrue(file.length() > 524288)
        assertEquals(12001, export(24)!!.useLines { it.count() })
    }
}
