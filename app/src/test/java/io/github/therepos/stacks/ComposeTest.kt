package io.github.therepos.stacks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ComposeTest {
    private fun env(text: String) = Compose.env(text).associate { it.name to it.value }

    @Test fun envValues() {
        val got = env(
            "\uFEFFA=1\r\nexport B = two words  # note\nC=\"quoted # not a comment\" # note\nD='single \$X'\n" +
                "E=p#ss\nF=\nG=\"line\\nbreak\"\nnot a line\n# H=commented\nI=a=b\nURL=https://x.example.com/#/home\n"
        )
        assertEquals(
            mapOf(
                "A" to "1", "B" to "two words", "C" to "quoted # not a comment", "D" to "single \$X", "E" to "p#ss",
                "F" to "", "G" to "line\nbreak", "I" to "a=b", "URL" to "https://x.example.com/#/home",
            ), got
        )
    }

    @Test fun standInsCountAsEmpty() {
        assertEquals(mapOf("A" to "", "B" to "", "C" to "x\${D}"), env("A=\${A}   # 64-char\nB=<Update this>\nC=x\${D}"))
    }

    @Test fun hintsComeFromComments() {
        val text = "# File title\n\n# App password.\n# Made at example.com.\nP=\nQ=\${Q}  # 64-char\n# =====\n# OLD=1\n# OLD_KEY (32 chars)\nR=1\n"
        val got = Compose.env(text).associate { it.name to it.hint }
        assertEquals("App password. Made at example.com.", got["P"])
        assertEquals("64-char", got["Q"])
        assertEquals("", got["R"])
    }

    @Test fun variablesInAComposeFile() {
        val text = listOf(
            "# \${COMMENTED} is not used",
            "services:",
            "  a:",
            "    command: sh -c 'echo $\$SHELL $\${ALSO_SHELL}'",
            "    environment:",
            "      A: \${A}  # hint: random",
            "      B: \${B:-plain}",
            "      C: \${C:?set it}",
            "      D: \${D:-\${E}}",
            "      F: \$F/\${A}",
        ).joinToString("\n")
        val v = Compose.vars(text, null).associateBy { it.name }
        assertEquals(setOf("A", "B", "C", "D", "E", "F"), v.keys)
        assertTrue(v.getValue("A").random)
        assertEquals("", v.getValue("A").hint)
        assertEquals("plain", v.getValue("B").default)
        assertEquals(setOf("A", "C", "E", "F"), v.values.filter { it.needed }.map { it.name }.toSet())
    }

    /** The shape of places.env: some filled, one to type, one marked optional. */
    @Test fun filledNeededAndOptional() {
        val compose = "x: [\"\${HOST:-}\", \"\${PASSWORD:-}\", \"\${PROXY:-}\", \"\${DOMAIN:-https://d.example.com}\"]"
        val file = "HOST=smtp.example.com\n# App password.\nPASSWORD=\n# Optional. Seen in the logs.\nPROXY=\nDOMAIN=https://p.example.com\nOTHER=1\n"
        val v = Compose.vars(compose, file).associateBy { it.name }
        assertEquals(setOf("HOST", "PASSWORD", "PROXY", "DOMAIN"), v.keys)
        assertTrue(v.getValue("HOST").fromFile)
        assertEquals("https://p.example.com", v.getValue("DOMAIN").value)
        assertEquals(listOf("PASSWORD"), v.values.filter { it.needed && it.value.isEmpty() }.map { it.name })
        assertEquals(
            listOf(EnvVar("HOST", "smtp.example.com"), EnvVar("DOMAIN", "https://p.example.com")),
            Compose.toSend(v.values.toList())
        )
    }

    @Test fun stackEnvNeedsEveryLine() {
        val v = Compose.vars("services:\n  a:\n    env_file:\n      - stack.env\n", "A=1\nB=\n")
        assertEquals(listOf("A", "B"), v.map { it.name })
        assertFalse(v.any { it.needed })
        assertTrue(Compose.vars("services: {}", "A=1\n").isEmpty())
        assertEquals(listOf("COMPOSE_PROFILES"), Compose.vars("services: {}", "COMPOSE_PROFILES=gpu\n").map { it.name })
    }

    @Test fun hintWithExampleAndRandom() {
        val v = Compose.vars("K: \${K}  # hint: e.g. abc123; random", null).single()
        assertEquals("e.g. abc123", v.hint)
        assertTrue(v.random)
        assertTrue(Compose.vars("K: \${K}  # hint: random (openssl rand -hex 32)", null).single().random)
        assertTrue(Regex("[A-Za-z0-9]{32}").matches(Compose.generate()))
    }

    @Test fun fillMatchesNamesOnly() {
        val v = Compose.vars("a: \${A}\nb: \${B}", null)
        val (filled, n) = Compose.fill(v, listOf(EnvVar("B", "2"), EnvVar("Z", "9"), EnvVar("A", "")))
        assertEquals(1, n)
        assertEquals(listOf("", "2"), filled.map { it.value })
    }

    @Test fun names() {
        assertEquals("places", Compose.appName("places-compose.yml"))
        assertEquals("a-b", Compose.appName("x/a-b-compose.yaml"))
        assertNull(Compose.appName("docker-compose.yml.bak"))
        assertNull(Compose.appName("README.md"))
        assertEquals("myapp_1", Compose.stackName(" My.App_1 "))
        assertEquals("", Compose.stackName("--"))
    }

    @Test fun repoAddresses() {
        listOf(
            "https://github.com/therepos/docker", "github.com/therepos/docker.git", "therepos/docker",
            "https://www.github.com/therepos/docker/tree/main",
        ).forEach { assertEquals("therepos/docker", Compose.repoSlug(it)) }
        assertEquals("", Compose.repoSlug("https://git.example.com/me/repo"))
        assertNull(Compose.repoSlug(""))
        assertNull(Compose.repoSlug("https://github.com/therepos"))
    }

    @Test fun zipPairsFilesInTheSameFolder() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(path: String, text: String) {
                z.putNextEntry(ZipEntry("owner-repo-abc/$path"))
                z.write(text.toByteArray())
                z.closeEntry()
            }
            put("README.md", "hello")
            put("b-compose.yml", "x: \${X}")
            put("a-compose.yml", "x: 1")
            put("b.env", "X=1")
            put("sub/a.env", "Y=1")
            put("sub/c-compose.yml", "y: \${Y}")
        }
        val files = Compose.fromZip(out.toByteArray().inputStream())
        assertEquals(listOf("a", "b", "c"), files.map { it.app })
        assertEquals(listOf(null, "X=1", null), files.map { it.env })
        assertEquals("sub/c-compose.yml", files[2].path)
        assertEquals(listOf("No variables needed", "1 variable · b.env found", "1 variable · no c.env"), files.map { Compose.about(it) })
    }
}
