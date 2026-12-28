package io.github.therepos.stacks

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** What Portainer and Docker report, reduced to what the screens show. Pure code: unit-tested. */

data class Container(
    val id: String,
    val name: String,
    val image: String,
    /** Docker's word: running, exited, restarting, paused, created, dead. */
    val state: String,
    /** Docker's sentence, e.g. "Up 3 days (healthy)" or "Exited (1) 8 minutes ago". */
    val status: String,
    /** The compose project (stack) it belongs to, if any. */
    val project: String?,
    val ports: List<String>,
)

data class EnvVar(val name: String, val value: String)

data class GitInfo(val url: String, val ref: String, val path: String, val auth: Boolean, val username: String)

data class Stack(
    val id: Int,
    val name: String,
    val endpointId: Int,
    /** False when the stack was stopped in Portainer. */
    val active: Boolean,
    val git: GitInfo?,
    val env: List<EnvVar>,
    /** Seconds since 1970 of the last deploy, 0 when unknown. */
    val updated: Long,
    /** False for a compose project Portainer did not create: it can be restarted, not redeployed. */
    val managed: Boolean = true,
)

data class Environment(val id: Int, val name: String, val type: Int)

data class Snapshot(val stacks: List<Stack>, val containers: List<Container>) {
    fun of(stack: Stack) = containers.filter { it.project.equals(stack.name, ignoreCase = true) }
    val loose get() = containers.filter { it.project == null }
}

enum class Tone { OK, BAD, OFF }

data class Summary(val text: String, val tone: Tone)

data class Problem(val container: Container, val title: String, val text: String)

data class LogLine(val time: String, val text: String, val error: Boolean)

object Parse {
    fun containers(json: String): List<Container> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val labels = o.optJSONObject("Labels") ?: JSONObject()
            val names = o.optJSONArray("Names")
            val name = (if (names != null && names.length() > 0) names.getString(0) else o.optString("Id").take(12)).trimStart('/')
            val project = labels.optString("com.docker.compose.project").ifEmpty { labels.optString("com.docker.stack.namespace") }
            val ports = o.optJSONArray("Ports") ?: JSONArray()
            Container(
                id = o.getString("Id"),
                name = name,
                image = o.optString("Image"),
                state = o.optString("State"),
                status = o.optString("Status"),
                project = project.ifEmpty { null },
                ports = (0 until ports.length()).mapNotNull { p ->
                    val port = ports.getJSONObject(p)
                    if (port.has("PublicPort")) port.getInt("PublicPort").toString() else null
                }.distinct(),
            )
        }.sortedBy { it.name.lowercase() }
    }

    fun stacks(json: String): List<Stack> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val g = o.optJSONObject("GitConfig")
            val auth = g?.optJSONObject("Authentication")
            val env = o.optJSONArray("Env") ?: JSONArray()
            Stack(
                id = o.getInt("Id"),
                name = o.optString("Name"),
                endpointId = o.optInt("EndpointId"),
                active = o.optInt("Status", 1) != 2,
                git = if (g == null || g.optString("URL").isEmpty()) null else GitInfo(
                    url = g.optString("URL"),
                    ref = g.optString("ReferenceName"),
                    path = g.optString("ConfigFilePath"),
                    auth = auth != null,
                    username = auth?.optString("Username") ?: "",
                ),
                env = (0 until env.length()).map { e ->
                    val v = env.getJSONObject(e)
                    EnvVar(v.optString("name"), v.optString("value"))
                },
                updated = maxOf(o.optLong("UpdateDate"), o.optLong("CreationDate")),
            )
        }.sortedBy { it.name.lowercase() }
    }

    fun environments(json: String): List<Environment> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Environment(o.getInt("Id"), o.optString("Name"), o.optInt("Type"))
        }
    }

    /** Portainer's error replies carry "message" and sometimes "details". */
    fun errorText(body: String): String? = try {
        val o = JSONObject(body)
        val m = o.optString("message")
        val d = o.optString("details")
        when {
            d.isNotEmpty() && m.isNotEmpty() && d != m -> "$m: $d"
            m.isNotEmpty() -> m
            d.isNotEmpty() -> d
            else -> null
        }
    } catch (e: Exception) {
        null
    }

    /** The user's number inside a Portainer sign-in token (the middle part of a JWT). */
    fun jwtUserId(jwt: String): Int? = try {
        val part = jwt.split(".")[1]
        val o = JSONObject(String(Base64.getUrlDecoder().decode(part), Charsets.UTF_8))
        if (o.has("id")) o.getInt("id") else null
    } catch (e: Exception) {
        null
    }
}

object Rules {
    /** Turns what the person typed into a full address, or null when it cannot be one. */
    fun address(input: String): String? {
        var s = input.trim()
        if (s.isEmpty() || s.contains(' ')) return null
        if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "https://$s"
        val scheme = s.substringBefore("://").lowercase()
        // Portainer's own page address ends in /#!/... : keep only what comes before it.
        val rest = s.substringAfter("://").substringBefore("/#").trimEnd('/')
        val host = rest.substringBefore('/').substringBefore(':')
        if (host.isEmpty() || !host.all { it.isLetterOrDigit() || it == '.' || it == '-' }) return null
        return "$scheme://$rest"
    }

    /** Compose projects that run on the server but were not made in Portainer. */
    fun withUnmanaged(stacks: List<Stack>, containers: List<Container>, endpointId: Int): List<Stack> {
        val mine = stacks.filter { it.endpointId == endpointId }
        val known = mine.map { it.name.lowercase() }.toSet()
        val extra = containers.mapNotNull { it.project }.distinctBy { it.lowercase() }
            .filter { it.lowercase() !in known }
            .mapIndexed { i, name -> Stack(-1 - i, name, endpointId, true, null, emptyList(), 0, managed = false) }
        return (mine + extra).sortedBy { it.name.lowercase() }
    }

    fun summary(stack: Stack, mine: List<Container>): Summary {
        val running = mine.count { it.state == "running" }
        return when {
            !stack.active || (mine.isNotEmpty() && running == 0) -> Summary("Stopped", Tone.OFF)
            mine.isEmpty() -> Summary("No containers", Tone.OFF)
            running == mine.size && mine.none { problem(it) != null } -> Summary("$running running", Tone.OK)
            running == mine.size -> Summary("Needs a look", Tone.BAD)
            else -> Summary("$running of ${mine.size} running", Tone.BAD)
        }
    }

    /** "Exited (137) 2 hours ago" gives 137. */
    fun exitCode(status: String): Int? =
        Regex("""^Exited \((\d+)\)""").find(status)?.groupValues?.get(1)?.toIntOrNull()

    /** Docker's "Exited (1) 8 minutes ago" gives "8 minutes ago". */
    fun since(status: String): String = status.substringAfter(") ", "").ifEmpty { status }

    fun problem(c: Container): Problem? {
        val code = exitCode(c.status)
        return when {
            c.state == "restarting" -> Problem(c, "Keeps restarting", "It starts, fails and starts again.")
            c.state == "dead" -> Problem(c, "Broken", "Docker could not stop or remove it.")
            c.state == "exited" && code != null && code != 0 ->
                Problem(c, "Stopped with an error", "Stopped ${since(c.status)} (code $code).")
            c.state == "running" && c.status.contains("(unhealthy)") ->
                Problem(c, "Failing its health check", "It is running, but its own check says something is wrong.")
            else -> null
        }
    }

    fun stateWord(c: Container): Summary = when {
        problem(c) != null && c.state == "running" -> Summary("Unhealthy", Tone.BAD)
        c.state == "running" -> Summary("Running", Tone.OK)
        c.state == "restarting" -> Summary("Restarting", Tone.BAD)
        c.state == "paused" -> Summary("Paused", Tone.OFF)
        problem(c) != null -> Summary("Stopped", Tone.BAD)
        else -> Summary("Stopped", Tone.OFF)
    }

    fun secret(name: String): Boolean {
        val n = name.uppercase()
        return listOf("PASSWORD", "PASSWD", "SECRET", "TOKEN", "KEY", "CREDENTIAL", "PRIVATE").any { n.contains(it) }
    }

    /**
     * Docker sends logs either as plain text or in frames of [kind, 0, 0, 0, length x4] + bytes.
     * Returns the text either way.
     */
    fun demux(b: ByteArray): String {
        fun framed(at: Int) = at + 8 <= b.size && b[at].toInt() in 0..2 && b[at + 1].toInt() == 0 && b[at + 2].toInt() == 0 && b[at + 3].toInt() == 0
        if (!framed(0)) return String(b, Charsets.UTF_8)
        val out = java.io.ByteArrayOutputStream(b.size)
        var i = 0
        while (framed(i)) {
            val len = ((b[i + 4].toInt() and 0xff) shl 24) or ((b[i + 5].toInt() and 0xff) shl 16) or
                ((b[i + 6].toInt() and 0xff) shl 8) or (b[i + 7].toInt() and 0xff)
            val end = minOf(i + 8 + len, b.size)
            if (len < 0) break
            out.write(b, i + 8, end - (i + 8))
            i = end
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private val errorWords = Regex("""\b(error|fatal|panic|exception|failed|denied|refused)\b""", RegexOption.IGNORE_CASE)
    private val stamp = Regex("""^(\d{4}-\d{2}-\d{2})T(\d{2}:\d{2}:\d{2})\S*\s?(.*)$""")
    private val clock = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
    private val ansi = Regex("\u001B\\[[0-9;?]*[A-Za-z]")

    /** Splits log text into lines; Docker's leading timestamp becomes the short clock time. */
    fun logLines(text: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<LogLine> =
        text.split('\n').map { it.trimEnd('\r') }.filter { it.isNotEmpty() }.map { raw ->
            val line = ansi.replace(raw, "")
            val m = stamp.find(line)
            if (m == null) LogLine("", line, errorWords.containsMatchIn(line)) else {
                val body = m.groupValues[3]
                val time = try {
                    clock.format(java.time.Instant.parse(line.substringBefore(' ')).atZone(zone))
                } catch (e: Exception) {
                    m.groupValues[2]
                }
                LogLine(time, body, errorWords.containsMatchIn(body))
            }
        }

    /** Processor use in percent of one core set, from Docker's stats reply. */
    fun cpuPercent(stats: JSONObject): Double? {
        val cpu = stats.optJSONObject("cpu_stats") ?: return null
        val pre = stats.optJSONObject("precpu_stats") ?: return null
        val total = (cpu.optJSONObject("cpu_usage")?.optLong("total_usage") ?: 0) - (pre.optJSONObject("cpu_usage")?.optLong("total_usage") ?: 0)
        val system = cpu.optLong("system_cpu_usage") - pre.optLong("system_cpu_usage")
        if (system <= 0 || total < 0) return null
        val cores = cpu.optInt("online_cpus", 1).coerceAtLeast(1)
        return total.toDouble() / system.toDouble() * cores * 100.0
    }

    /** Memory in use and the limit, in bytes. */
    fun memory(stats: JSONObject): Pair<Long, Long>? {
        val m = stats.optJSONObject("memory_stats") ?: return null
        val usage = m.optLong("usage")
        if (usage <= 0) return null
        val cache = m.optJSONObject("stats")?.let { if (it.has("inactive_file")) it.optLong("inactive_file") else it.optLong("cache") } ?: 0
        return (usage - cache).coerceAtLeast(0) to m.optLong("limit")
    }

    fun bytes(n: Long): String = when {
        n >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", n / (1L shl 30).toDouble())
        n >= 1L shl 20 -> "${n shr 20} MB"
        else -> "${n shr 10} KB"
    }

    /** "14 Dec" this year, "14 Dec 2025" otherwise. */
    fun day(epochSeconds: Long, now: Long = System.currentTimeMillis() / 1000, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
        if (epochSeconds <= 0) return ""
        val d = java.time.Instant.ofEpochSecond(epochSeconds).atZone(zone).toLocalDate()
        val today = java.time.Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
        val month = d.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH)
        return when {
            d == today -> "today"
            d.year == today.year -> "${d.dayOfMonth} $month"
            else -> "${d.dayOfMonth} $month ${d.year}"
        }
    }

    /** The file name at the end of a git address, for "media-compose.yml in owner/repo". */
    fun repoName(url: String): String = url.trimEnd('/').removeSuffix(".git").split('/').takeLast(2).joinToString("/")
}
