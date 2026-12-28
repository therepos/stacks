package io.github.therepos.stacks

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class RulesTest {
    private fun c(name: String, state: String = "running", status: String = "Up 2 days", project: String? = null) =
        Container("id-$name", name, "img", state, status, project, emptyList())

    private fun stack(name: String, active: Boolean = true) = Stack(1, name, 1, active, null, emptyList(), 0)

    @Test fun addressAddsHttpsAndTrims() {
        assertEquals("https://portainer.example.com", Rules.address(" portainer.example.com/ "))
        assertEquals("http://192.168.1.10:9000", Rules.address("http://192.168.1.10:9000"))
        assertEquals("https://p.example.com", Rules.address("https://p.example.com/#!/home"))
        assertEquals("https://example.com/portainer", Rules.address("example.com/portainer/"))
    }

    @Test fun addressRejectsNonsense() {
        assertNull(Rules.address(""))
        assertNull(Rules.address("my server"))
        assertNull(Rules.address("https://"))
        assertNull(Rules.address("http://bad_host!"))
        assertEquals("http://nas:9000", Rules.address("http://nas:9000/"))
    }

    @Test fun exitCodeAndSince() {
        assertEquals(137, Rules.exitCode("Exited (137) 2 hours ago"))
        assertNull(Rules.exitCode("Up 3 days"))
        assertEquals("8 minutes ago", Rules.since("Exited (1) 8 minutes ago"))
    }

    @Test fun problemsAreOnlyRealFaults() {
        assertNull(Rules.problem(c("ok")))
        assertNull("a job that finished cleanly is not a fault", Rules.problem(c("job", "exited", "Exited (0) 1 hour ago")))
        assertNotNull(Rules.problem(c("crash", "exited", "Exited (1) 8 minutes ago")))
        assertNotNull(Rules.problem(c("loop", "restarting", "Restarting (1) 3 seconds ago")))
        assertNotNull(Rules.problem(c("sick", "running", "Up 20 minutes (unhealthy)")))
        assertNull(Rules.problem(c("well", "running", "Up 20 minutes (healthy)")))
    }

    @Test fun summaryOfAStack() {
        val s = stack("media")
        assertEquals(Summary("2 running", Tone.OK), Rules.summary(s, listOf(c("a"), c("b"))))
        assertEquals(Summary("1 of 2 running", Tone.BAD), Rules.summary(s, listOf(c("a"), c("b", "exited", "Exited (1) 1 minute ago"))))
        assertEquals(Tone.OFF, Rules.summary(s, listOf(c("a", "exited", "Exited (0) 1 minute ago"))).tone)
        assertEquals(Summary("Stopped", Tone.OFF), Rules.summary(stack("media", active = false), emptyList()))
        assertEquals(Tone.BAD, Rules.summary(s, listOf(c("a", "running", "Up 1 hour (unhealthy)"))).tone)
    }

    @Test fun unmanagedProjectsBecomeStacks() {
        val cs = listOf(c("a", project = "media"), c("b", project = "Homepage"), c("c"))
        val all = Rules.withUnmanaged(listOf(stack("media"), stack("other").copy(endpointId = 9)), cs, 1)
        assertEquals(listOf("Homepage", "media"), all.map { it.name })
        assertFalse(all.first { it.name == "Homepage" }.managed)
        assertTrue(all.first { it.name == "media" }.managed)
        val snap = Snapshot(all, cs)
        assertEquals(1, snap.of(all.first { it.name == "media" }).size)
        assertEquals(listOf("c"), snap.loose.map { it.name })
    }

    @Test fun secretNames() {
        assertTrue(Rules.secret("SMTP_PASSWORD"))
        assertTrue(Rules.secret("google_places_api_key"))
        assertFalse(Rules.secret("SMTP_HOST"))
    }

    @Test fun demuxFramedAndPlain() {
        fun frame(kind: Int, s: String): ByteArray {
            val b = s.toByteArray()
            return byteArrayOf(kind.toByte(), 0, 0, 0, 0, 0, (b.size shr 8).toByte(), b.size.toByte()) + b
        }
        assertEquals("hello\nworld\n", Rules.demux(frame(1, "hello\n") + frame(2, "world\n")))
        assertEquals("plain text\n", Rules.demux("plain text\n".toByteArray()))
        assertEquals("", Rules.demux(ByteArray(0)))
    }

    @Test fun logLinesSplitTimeAndFlagErrors() {
        val text = "2026-12-28T04:41:02.123456789Z Backup started\n2026-12-28T04:42:00Z Error: no space left\n\u001B[31mno stamp here\u001B[0m\n"
        val lines = Rules.logLines(text, ZoneId.of("Asia/Singapore"))
        assertEquals(3, lines.size)
        assertEquals(LogLine("12:41:02", "Backup started", false), lines[0])
        assertTrue(lines[1].error)
        assertEquals("12:42:00", lines[1].time)
        assertEquals(LogLine("", "no stamp here", false), lines[2])
    }

    @Test fun cpuAndMemory() {
        val stats = JSONObject(
            """{"cpu_stats":{"cpu_usage":{"total_usage":300},"system_cpu_usage":2000,"online_cpus":4},
               "precpu_stats":{"cpu_usage":{"total_usage":100},"system_cpu_usage":1000},
               "memory_stats":{"usage":1000,"limit":4000,"stats":{"inactive_file":200}}}"""
        )
        assertEquals(80.0, Rules.cpuPercent(stats)!!, 0.001)
        assertEquals(800L to 4000L, Rules.memory(stats))
        assertNull(Rules.cpuPercent(JSONObject("{}")))
    }

    @Test fun bytesAndDay() {
        assertEquals("812 MB", Rules.bytes(812L shl 20))
        assertEquals("64.9 GB", Rules.bytes((64.9 * (1L shl 30)).toLong()))
        val zone = ZoneId.of("UTC")
        val now = 1798416000L // 2026-12-28
        assertEquals("today", Rules.day(now, now, zone))
        assertEquals("14 Dec", Rules.day(now - 14 * 86400, now, zone))
        assertEquals("28 Dec 2025", Rules.day(now - 365 * 86400, now, zone))
        assertEquals("", Rules.day(0, now, zone))
    }

    @Test fun repoName() {
        assertEquals("therepos/docker", Rules.repoName("https://github.com/therepos/docker.git"))
        assertEquals("therepos/docker", Rules.repoName("https://github.com/therepos/docker/"))
    }
}

class ParseTest {
    @Test fun containers() {
        val json = """[
          {"Id":"abc","Names":["/jellyfin"],"Image":"jellyfin/jellyfin","State":"running","Status":"Up 12 days",
           "Labels":{"com.docker.compose.project":"media"},"Ports":[{"PrivatePort":8096,"PublicPort":8096},{"PrivatePort":8096,"PublicPort":8096},{"PrivatePort":1900}]},
          {"Id":"def","Names":["/Adguard"],"Image":"adguard","State":"exited","Status":"Exited (0) 1 hour ago","Labels":{},"Ports":[]}
        ]"""
        val list = Parse.containers(json)
        assertEquals(listOf("Adguard", "jellyfin"), list.map { it.name })
        val j = list[1]
        assertEquals("media", j.project)
        assertEquals(listOf("8096"), j.ports)
        assertNull(list[0].project)
    }

    @Test fun stacks() {
        val json = """[
          {"Id":3,"Name":"media","EndpointId":1,"Status":1,"UpdateDate":1797200000,"CreationDate":1790000000,
           "Env":[{"name":"TZ","value":"Asia/Singapore"}],
           "GitConfig":{"URL":"https://github.com/therepos/docker","ReferenceName":"refs/heads/main","ConfigFilePath":"media-compose.yml","Authentication":{"Username":"me"}}},
          {"Id":4,"Name":"adguard","EndpointId":1,"Status":2,"CreationDate":1790000000,"Env":null}
        ]"""
        val list = Parse.stacks(json)
        assertEquals(listOf("adguard", "media"), list.map { it.name })
        val media = list[1]
        assertTrue(media.active)
        assertEquals(1797200000L, media.updated)
        assertEquals(listOf(EnvVar("TZ", "Asia/Singapore")), media.env)
        assertEquals(GitInfo("https://github.com/therepos/docker", "refs/heads/main", "media-compose.yml", true, "me"), media.git)
        assertFalse(list[0].active)
        assertNull(list[0].git)
        assertTrue(list[0].env.isEmpty())
    }

    @Test fun errorText() {
        assertEquals("Invalid credentials", Parse.errorText("""{"message":"Invalid credentials","details":"Invalid credentials"}"""))
        assertEquals("Unable to deploy: pull access denied", Parse.errorText("""{"message":"Unable to deploy","details":"pull access denied"}"""))
        assertNull(Parse.errorText("<html>"))
    }

    @Test fun jwtUserId() {
        val payload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("""{"id":7,"username":"toor"}""".toByteArray())
        assertEquals(7, Parse.jwtUserId("xx.$payload.yy"))
        assertNull(Parse.jwtUserId("nonsense"))
    }
}
