package io.github.therepos.stacks

import java.io.InputStream
import java.util.zip.ZipInputStream

/** A repo that holds compose files, one stack per file. `token` is empty for a public repo. */
data class Repo(val slug: String, val branch: String, val token: String) {
    val url get() = "https://github.com/$slug"
    /** Two entries are the same repo when these match; the token may differ. */
    val key get() = "${slug.lowercase()}@$branch"
}

/** One stack to deploy: `<app>-compose.yml` and, when it sits next to it, `<app>.env`. */
data class ComposeFile(val app: String, val path: String, val text: String, val env: String?) {
    val envName get() = "$app.env"
    val vars by lazy { Compose.vars(text, env) }
}

/** A variable to fill before a deploy. */
data class Var(
    val name: String,
    val value: String,
    /** The stack is not complete without it. */
    val needed: Boolean,
    /** What the compose file uses when nothing is set. */
    val default: String,
    val hint: String,
    /** The hint asks for a generated value. */
    val random: Boolean,
    /** The value came from the .env file. */
    val fromFile: Boolean,
)

/** Reads compose files and .env files. Pure code: unit-tested. */
object Compose {
    data class EnvLine(val name: String, val value: String, val hint: String)
    private class Use(val name: String, val op: String, val default: String, val hint: String)

    private val file = Regex("""^(?:.*/)?([^/]+)-compose\.ya?ml$""", RegexOption.IGNORE_CASE)
    private val pair = Regex("""^(?:export\s+)?([A-Za-z_][A-Za-z0-9_.]*)\s*=(.*)$""")
    private val nameChar = Regex("[A-Za-z0-9_]")
    private const val FILE_LIMIT = 512 * 1024
    private const val ZIP_LIMIT = 80L * 1024 * 1024

    /** The name Portainer will accept for the stack in "places-compose.yml"; null for any other file. */
    fun appName(path: String): String? = file.find(path)?.groupValues?.get(1)

    fun stackName(s: String): String =
        s.trim().lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }.trimStart('-', '_')

    /**
     * "owner/repo" from what the person typed, "" when it is an address but not on GitHub,
     * null when it is not an address at all.
     */
    fun repoSlug(input: String): String? {
        val s = input.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.")
        if (s.isEmpty() || s.contains(' ')) return null
        val parts = s.trimEnd('/').split('/')
        val path = when {
            parts[0].equals("github.com", true) -> parts.drop(1)
            parts.size == 2 && !parts[0].contains('.') && !parts[0].contains(':') -> parts
            else -> return ""
        }
        if (path.size < 2) return null
        val slug = path[0] + "/" + path[1].removeSuffix(".git")
        return if (Regex("[A-Za-z0-9-]+/[A-Za-z0-9._-]+").matches(slug)) slug else null
    }

    /** Splits a line into its content and its comment. A # inside quotes, or inside a word, is content. */
    private fun split(line: String): Pair<String, String> {
        var quote = ' '
        line.forEachIndexed { i, ch ->
            when {
                quote != ' ' -> if (ch == quote && !(quote == '"' && line[i - 1] == '\\')) quote = ' '
                (ch == '"' || ch == '\'') && (i == 0 || !line[i - 1].isLetterOrDigit()) -> quote = ch
                ch == '#' && (i == 0 || line[i - 1].isWhitespace()) -> return line.substring(0, i) to line.substring(i + 1).trim()
            }
        }
        return line to ""
    }

    /** "SMTP_PASSWORD=" is empty, and so are stand-ins such as ${SMTP_PASSWORD} or <app password>. */
    private fun standIn(v: String) = v.isBlank() || Regex("""\$\{[^}]*\}|<[^>]*>""").matches(v.trim())

    private fun unquote(raw: String): String {
        val v = raw.trim()
        if (v.length < 2 || v.first() != v.last()) return v
        val inner = v.substring(1, v.length - 1)
        return when (v.first()) {
            '\'' -> inner
            '"' -> Regex("""\\(.)""").replace(inner) { m ->
                when (val c = m.groupValues[1]) { "n" -> "\n"; "r" -> "\r"; "t" -> "\t"; "\"", "\\", "$" -> c; else -> "\\" + c }
            }
            else -> v
        }
    }

    /** The lines of a .env file. The comment above a line, or after its value, becomes its hint. */
    fun env(text: String): List<EnvLine> {
        val out = LinkedHashMap<String, EnvLine>()
        val above = ArrayList<String>()
        text.removePrefix("\uFEFF").lineSequence().map { it.trim() }.forEach { line ->
            if (line.startsWith("#")) {
                val words = line.trimStart('#').trim()
                // Skip rulers and settings that are commented out.
                val plain = words.any { it.isLetterOrDigit() } && !pair.matches(words) && !Regex("""[A-Z0-9_]+(\s*\(.*\))?""").matches(words)
                if (plain) above.add(words)
                return@forEach
            }
            val m = pair.find(line)
            if (m != null) {
                val (raw, comment) = split(m.groupValues[2])
                val value = unquote(raw)
                out[m.groupValues[1]] = EnvLine(m.groupValues[1], if (standIn(value)) "" else value, comment.ifEmpty { above.joinToString(" ") })
            }
            above.clear()
        }
        return out.values.toList()
    }

    /** Finds ${X}, ${X:-default}, ${X:?message} and $X in one line; $$ is a plain dollar sign. */
    private fun scan(s: String, hint: String, out: MutableList<Use>) {
        var i = 0
        while (i < s.length - 1) {
            if (s[i] != '$') { i++; continue }
            if (s[i + 1] == '$') { i += 2; continue }
            val braced = s[i + 1] == '{'
            val from = if (braced) i + 2 else i + 1
            var at = from
            while (at < s.length && nameChar.matches(s[at].toString())) at++
            if (at == from || s[from].isDigit()) { i++; continue }
            val name = s.substring(from, at)
            if (!braced) {
                out.add(Use(name, "", "", hint))
                i = at
                continue
            }
            var depth = 1
            var end = at
            while (end < s.length) {
                if (s[end] == '{') depth++
                if (s[end] == '}' && --depth == 0) break
                end++
            }
            val rest = s.substring(at, end)
            val op = rest.trimStart(':').take(1)
            val word = rest.trimStart(':').drop(1)
            if (rest.isEmpty() || op in listOf("-", "?", "+")) out.add(Use(name, op, if (op == "-") word else "", hint))
            if (op == "-" || op == "+") scan(word, hint, out)
            i = end + 1
        }
    }

    private fun uses(compose: String): List<Use> {
        val out = ArrayList<Use>()
        compose.lineSequence().forEach { line ->
            val (code, comment) = split(line)
            scan(code, comment, out)
        }
        return out
    }

    /** True when containers read every variable of the stack, not only those named in the compose file. */
    private fun readsAll(compose: String) = compose.lineSequence().any { split(it).first.contains("stack.env") }

    private fun tidy(hint: String) = hint.replace(Regex("""^hint:\s*""", RegexOption.IGNORE_CASE), "").trim()
    private fun random(hint: String) = tidy(hint).split(';').any { it.trim().startsWith("random", true) }
    private fun optional(hint: String) = tidy(hint).startsWith("optional", true)

    /** Every variable the compose file asks for, filled from the .env file that belongs to it. */
    fun vars(compose: String, env: String?): List<Var> {
        val lines = env(env ?: "").associateBy { it.name }
        val named = uses(compose).groupBy { it.name }.map { (name, all) ->
            val line = lines[name]
            val inFile = all.map { it.hint }.filter { it.isNotEmpty() }
            val hints = listOfNotNull(line?.hint?.ifEmpty { null }) + inFile
            val default = all.firstOrNull { it.default.isNotEmpty() }?.default ?: ""
            val must = all.any { it.op == "?" }
            // Listed in the .env file with nothing after the "=": the file's way of saying "fill this in".
            val blank = line != null && line.value.isEmpty() && default.isEmpty()
            val needed = must || (hints.none { optional(it) } && (blank || all.any { it.op == "" }))
            val hint = hints.map { tidy(it).split(';').map(String::trim).filterNot { p -> p.equals("random", true) }.joinToString("; ") }.firstOrNull { it.isNotEmpty() } ?: ""
            Var(name, line?.value ?: "", needed, default, hint, hints.any { random(it) }, !line?.value.isNullOrEmpty())
        }
        val known = named.map { it.name }.toSet()
        // COMPOSE_PROFILES and the like steer compose itself, so they count as used.
        val extra = lines.values.filter { it.name !in known && (readsAll(compose) || it.name.startsWith("COMPOSE_")) }
            .map { Var(it.name, it.value, false, "", tidy(it.hint), random(it.hint), it.value.isNotEmpty()) }
        return named + extra
    }

    /** Fills variables with matching names. Returns the new list and how many were filled. */
    fun fill(vars: List<Var>, values: List<EnvVar>): Pair<List<Var>, Int> {
        val by = values.filter { !standIn(it.value) }.associate { it.name to it.value }
        return vars.map { v -> by[v.name]?.let { v.copy(value = it) } ?: v } to vars.count { it.name in by }
    }

    fun toSend(vars: List<Var>): List<EnvVar> = vars.filter { it.value.isNotEmpty() }.map { EnvVar(it.name, it.value) }

    /** 32 letters and digits, safe in any file or address. */
    fun generate(): String {
        val letters = ('a'..'z') + ('A'..'Z') + ('0'..'9')
        val r = java.security.SecureRandom()
        return (1..32).map { letters[r.nextInt(letters.size)] }.joinToString("")
    }

    /** "9 variables · places.env found" */
    fun about(f: ComposeFile): String {
        val n = f.vars.size
        return when {
            n == 0 -> "No variables needed"
            f.env != null -> "$n variable${if (n == 1) "" else "s"} · ${f.envName} found"
            f.vars.any { it.needed } -> "$n variable${if (n == 1) "" else "s"} · no ${f.envName}"
            else -> "$n variable${if (n == 1) "" else "s"}"
        }
    }

    private class Counted(private val s: InputStream) : InputStream() {
        private var n = 0L
        private fun add(k: Int): Int {
            if (k > 0) n += k
            if (n > ZIP_LIMIT) throw ApiError(0, "This repo is too large to read on a phone. Keep the compose files in a repo of their own.")
            return k
        }
        override fun read(): Int = s.read().also { if (it >= 0) add(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = add(s.read(b, off, len))
        override fun close() = s.close()
    }

    /** The compose files, each with its .env, in a repo that GitHub packed as a zip. */
    fun fromZip(input: InputStream): List<ComposeFile> {
        val texts = HashMap<String, String>()
        ZipInputStream(Counted(input)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                val path = e.name.substringAfter('/') // the first folder is GitHub's own
                if (e.isDirectory || !(path.endsWith(".env") || appName(path) != null)) continue
                val buf = java.io.ByteArrayOutputStream()
                val part = ByteArray(8192)
                while (buf.size() <= FILE_LIMIT) {
                    val n = zip.read(part)
                    if (n < 0) break
                    buf.write(part, 0, n)
                }
                if (buf.size() <= FILE_LIMIT) texts[path] = String(buf.toByteArray(), Charsets.UTF_8)
            }
        }
        return texts.keys.mapNotNull { path ->
            val app = appName(path) ?: return@mapNotNull null
            val folder = path.substringBeforeLast('/', "")
            ComposeFile(app, path, texts.getValue(path), texts[if (folder.isEmpty()) "$app.env" else "$folder/$app.env"])
        }.sortedBy { it.app.lowercase() }
    }
}
