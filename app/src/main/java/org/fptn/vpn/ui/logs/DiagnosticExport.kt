package com.foxnet.app.ui.logs

import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Stream a private snapshot. Only controlled diagnostic records and known legacy events leave the app. */
internal object DiagnosticExport {
    private val source = Regex("""(\d{4}-\d{2}-\d{2})\.log(?:\.bak[.]?(\d*)|\.(\d+))?""")
    private val events = setOf(
        "selection", "restore_failed", "auto_alternatives", "auto_retry", "dns_config",
        "lifecycle", "previous_exit", "package_event", "recovery", "wait_caps", "channel_ready", "first_rx",
        "app", "candidate", "connect_start", "default_lost", "capabilities", "link", "wait_network", "connect_node",
        "state", "policy", "disconnect", "auto_start", "auto_probe", "auto_result", "auto_failed",
        "auto_selected", "auto_cancelled", "auto_timeout", "api", "api_cached", "api_invalid",
        "ping_start", "ping_result", "session_start", "tun_ready", "traffic", "ws_open", "ws_failed", "retry",
    )
    private val diagnostic = Regex("""[a-z_]+(?: [A-Za-z0-9_=-]+)*""")
    private val forbidden = Regex("""(?i)(?:token|password|secret|username|domain|ssid|host|address|body|package|phone|number)=""")
    private val legacyTags = setOf("FptnService", "FptnConnection", "SpeedTestUtils")
    private val legacy = Regex(
        """State transition -> [A-Z_]+(?: \[attempt \d+])?|DISCONNECT REASON: explicit STOP|""" +
            """\[id=\d+] (?:Reconnecting \[attempt \d+/\d+]|WebSocket connected \[reconnectCount=\d+]|""" +
            """Connection failure detected \[wsStarted=\w+, tunValid=\w+, reconnectActive=\w+])|""" +
            """Testing \d+/\d+ servers via login|Network offline — entering WAITING_FOR_NETWORK \[pendingServerId=-?\d+]""",
    )
    private val date = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss[.SSS]", Locale.ROOT)

    // Old XLog backups are numbered newest-first, the active .log comes last.
    private fun order(file: File): Int {
        val groups = source.matchEntire(file.name)?.groupValues ?: return 0
        return (groups[2] + groups[3]).toIntOrNull() ?: if (file.name.endsWith(".bak")) 1 else 0
    }

    private fun safe(line: String): String? {
        val fields = line.split('|', limit = 4)
        if (fields.size != 4 || fields[1].length != 1 || fields[1][0] !in "VDIWEA") return null
        val tag = fields[2].substringAfterLast('.')
        val msg = fields[3]
        val text = when {
            fields[2] == "NetDiag" && msg.length <= 640 && msg.substringBefore(' ') in events &&
                diagnostic.matches(msg) && !forbidden.containsMatchIn(msg) -> msg
            tag in legacyTags && legacy.matches(msg) -> msg
            tag == "SpeedTestUtils" && msg.startsWith("Speed test execution failed:") &&
                msg.endsWith("[code=609]") -> "Login probe failed [code=609]"
            tag == "HomeActivityViewModel" && msg.startsWith("VPN error [code=") ->
                msg.substringBefore("]:").takeIf { it.removePrefix("VPN error [code=").matches(Regex("[A-Z_]+")) }
                    ?.plus("]") ?: return null
            else -> return null
        }
        return fields[0] + "|" + fields[1] + "|" + tag + "|" + text
    }

    fun write(
        logs: File,
        cache: File,
        version: String,
        hours: Int,
        now: Instant = Instant.now(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): File? {
        require(hours == 24 || hours == 168)
        val start = LocalDateTime.ofInstant(now.minusSeconds(hours * 3600L), zone)
        val end = LocalDateTime.ofInstant(now, zone)
        val files = logs.listFiles()?.filter { it.isFile && source.matches(it.name) }
            ?.sortedWith(compareBy<File> { it.name.take(10) }.thenByDescending { order(it) })
            ?: return null
        if (!cache.isDirectory && !cache.mkdirs()) throw IOException("Cache unavailable")
        cache.listFiles()?.filter { now.toEpochMilli() - it.lastModified() > 86400000L }?.forEach { it.delete() }
        val output = File.createTempFile("FoxNet-" + hours + "h-", ".log", cache)
        var count = 0
        var done = false
        try {
            output.bufferedWriter().use { writer ->
                writer.appendLine("# FoxNet VPN · exportBuild=$version · hours=$hours · zone=$zone · end=$end")
                for (file in files) {
                    if (file.name.take(10) < start.toLocalDate().toString()) continue
                    file.bufferedReader().useLines { lines ->
                        for (line in lines) {
                            val clean = safe(line) ?: continue
                            val ts = try {
                                LocalDateTime.parse(clean.substringBefore('|'), date)
                            } catch (_: java.time.format.DateTimeParseException) {
                                continue
                            }
                            if (ts < start || ts > end) continue
                            writer.appendLine(clean)
                            count++
                        }
                    }
                }
            }
            done = count != 0
            return if (done) output else null
        } finally {
            if (!done) output.delete()
        }
    }
}
