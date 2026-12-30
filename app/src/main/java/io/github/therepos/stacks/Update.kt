package io.github.therepos.stacks

import org.json.JSONArray
import org.json.JSONObject

/** What Settings says about Portainer's own version. */
data class UpdateCheck(val kind: Kind, val current: String, val latest: String, val why: String) {
    enum class Kind { AVAILABLE, CURRENT, RUNNING, NO }
}

/** How far an update is. */
data class UpdateState(
    val phase: Phase,
    /** The version now running, once known. */
    val version: String = "",
    /** How long Portainer did not answer, 0 when not seen. */
    val away: Int = 0,
    /** Why it went wrong, in plain words. */
    val why: String = "",
    /** The last lines of the version that did not start. */
    val log: String = "",
) {
    enum class Phase { DOWNLOADING, AWAY, DONE, BACK, UNCHANGED, LOST }
    val over get() = phase != Phase.DOWNLOADING && phase != Phase.AWAY
}

/**
 * Updates Portainer through Portainer. It cannot replace its own container, so:
 *  1. it downloads the newest image, and a second container is made from it with the same settings
 *     (made, not started: nothing has changed yet);
 *  2. a small helper container stops the old one, copies its data, starts the new one and waits for it
 *     to answer. If it does not, the helper puts the data and the old container back.
 * The helper runs on the server, so it finishes even when the phone is gone.
 */
class Updater(private val api: Api, private val env: Int, private val pause: (Long) -> Unit = { Thread.sleep(it) }) {
    private class Own(val id: String, val ref: String, val full: JSONObject)

    private fun docker(method: String, path: String, body: JSONObject? = null, readMs: Int = 60_000) = api.docker(env, method, path, body, readMs)

    private fun find(name: String): JSONObject? = try {
        JSONObject(docker("GET", "/containers/$name/json"))
    } catch (e: ApiError) {
        if (e.code == 404) null else throw e
    }

    private fun own(): Own? {
        val all = JSONArray(docker("GET", "/containers/json"))
        val o = (0 until all.length()).map { all.getJSONObject(it) }.firstOrNull { it.optBoolean("IsPortainer") } ?: return null
        val full = JSONObject(docker("GET", "/containers/${o.getString("Id")}/json"))
        return Own(o.getString("Id"), full.getJSONObject("Config").getString("Image"), full)
    }

    fun check(): UpdateCheck {
        val (current, latest) = api.versions()
        fun no(why: String) = UpdateCheck(UpdateCheck.Kind.NO, current, "", why)
        if (find(HELPER) != null) return UpdateCheck(UpdateCheck.Kind.RUNNING, current, "", "")
        val own = own() ?: return no("Portainer does not run in this environment.")
        Swap.unsupported(own.full)?.let { return no(it) }
        val ref = Swap.ref(own.ref) ?: return no("Installed as one exact image, so it stays on this version.")
        val remote = JSONObject(docker("GET", "/distribution/${ref.first}:${ref.second}/json")).getJSONObject("Descriptor").getString("digest")
        val local = try {
            JSONObject(docker("GET", "/images/${own.full.getString("Image")}/json")).optJSONArray("RepoDigests")
        } catch (e: ApiError) {
            if (e.code == 404) null else throw e
        }
        val same = local != null && (0 until local.length()).any { local.getString(it).endsWith("@$remote") }
        val newer = if (Swap.newer(latest, current)) latest else ""
        return when {
            !same -> UpdateCheck(UpdateCheck.Kind.AVAILABLE, current, newer, "")
            newer.isNotEmpty() && ref.second.first().isDigit() -> no("Installed as fixed version ${ref.second}, so it stays there.")
            else -> UpdateCheck(UpdateCheck.Kind.CURRENT, current, "", "")
        }
    }

    /**
     * Runs the whole update, or with `resume` follows one that was started before. Blocks for minutes:
     * call from Bg. `say` gets every change.
     */
    fun run(resume: Boolean, say: (UpdateState) -> Unit): UpdateState {
        try {
            val helper = find(HELPER)
            if (helper == null || (!resume && !helper.getJSONObject("State").optBoolean("Running"))) {
                say(UpdateState(UpdateState.Phase.DOWNLOADING))
                begin()
            }
        } catch (e: ApiError) {
            return UpdateState(UpdateState.Phase.UNCHANGED, why = e.message ?: "")
        }
        return watch(say)
    }

    private fun pull(repo: String, tag: String) {
        val said = docker("POST", "/images/create?fromImage=${java.net.URLEncoder.encode(repo, "UTF-8")}&tag=$tag", readMs = 900_000)
        // Docker answers 200 and reports a failed download inside the text.
        said.lineSequence().filter { it.contains("\"error\"") }.firstOrNull()?.let {
            throw ApiError(0, "The download failed: " + (try { JSONObject(it).optString("error") } catch (e: Exception) { "unknown reason" }))
        }
    }

    private fun drop(name: String) {
        try {
            docker("DELETE", "/containers/$name")
        } catch (e: ApiError) {
            if (e.code != 404) throw e
        }
    }

    private fun begin() {
        val own = own() ?: throw ApiError(0, "Portainer does not run in this environment.")
        Swap.unsupported(own.full)?.let { throw ApiError(0, it) }
        val (repo, tag) = Swap.ref(own.ref) ?: throw ApiError(0, "Installed as one exact image, so it stays on this version.")
        // Read before the download: afterwards the old image has lost its name.
        val oldImage = JSONObject(docker("GET", "/images/${own.full.getString("Image")}/json"))
        pull(repo, tag)
        val newImage = JSONObject(docker("GET", "/images/$repo:$tag/json"))
        if (newImage.getString("Id") == own.full.getString("Image")) throw ApiError(0, "Portainer is already on the newest version.")
        pull(HELPER_REPO, HELPER_TAG)
        // What an earlier update may have left. None of these is running.
        listOf(HELPER, NEXT, OLD).forEach { drop(it) }
        try {
            val body = Swap.clone(own.full, oldImage.optJSONObject("Config") ?: JSONObject(), "$repo:$tag")
            val next = JSONObject(docker("POST", "/containers/create?name=$NEXT", body)).getString("Id")
            Swap.otherNetworks(own.full).forEach { (net, conf) ->
                docker("POST", "/networks/$net/connect", JSONObject().put("Container", next).put("EndpointConfig", conf))
            }
            val helper = JSONObject(docker("POST", "/containers/create?name=$HELPER", Swap.helper(own.full, next, "$HELPER_REPO:$HELPER_TAG"))).getString("Id")
            docker("POST", "/containers/$helper/start")
        } catch (e: ApiError) {
            // Nothing was stopped yet: clear away what was made.
            listOf(HELPER, NEXT).forEach { runCatching { drop(it) } }
            throw e
        }
    }

    private fun watch(say: (UpdateState) -> Unit): UpdateState {
        val began = System.currentTimeMillis()
        var gone = 0L
        var away = 0
        say(UpdateState(UpdateState.Phase.AWAY))
        while (System.currentTimeMillis() - began < 12 * 60_000) {
            pause(3_000)
            val helper = try {
                find(HELPER) ?: return UpdateState(UpdateState.Phase.DONE, api.versions().first, away)
            } catch (e: ApiError) {
                if (gone == 0L) gone = System.currentTimeMillis()
                continue
            }
            if (gone > 0L && away == 0) away = ((System.currentTimeMillis() - gone) / 1000).toInt()
            if (helper.getJSONObject("State").optBoolean("Running")) continue
            val said = try {
                Rules.demux(api.dockerBytes(env, "/containers/$HELPER/logs?stdout=true&stderr=true"))
            } catch (e: ApiError) {
                continue
            }
            val end = Swap.outcome(said)
            val version = try { api.versions().first } catch (e: ApiError) { continue }
            runCatching { drop(HELPER) }
            if (end.phase == UpdateState.Phase.UNCHANGED) runCatching { drop(NEXT) }
            return end.copy(version = version, away = away)
        }
        return UpdateState(UpdateState.Phase.LOST)
    }

    companion object {
        const val HELPER = "stacks-portainer-update"
        const val NEXT = "stacks-portainer-next"
        const val OLD = "stacks-portainer-old"
        private const val HELPER_REPO = "docker"
        private const val HELPER_TAG = "28-cli"
    }
}

/** The decisions and the texts behind an update. Pure code: unit-tested. */
object Swap {
    /** "repo:tag" in two parts, null when the container was made from an exact image. */
    fun ref(image: String): Pair<String, String>? {
        if (image.contains('@') || image.startsWith("sha256:")) return null
        val name = image.substringAfterLast('/')
        return if (':' in name) image.substringBeforeLast(':') to name.substringAfter(':') else image to "latest"
    }

    /** True when version a is higher than b, as in 2.45.10 and 2.45.9. */
    fun newer(a: String, b: String): Boolean {
        val x = a.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: return false }
        val y = b.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: return false }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private fun mounts(c: JSONObject): List<JSONObject> = c.optJSONArray("Mounts")?.let { a -> (0 until a.length()).map { a.getJSONObject(it) } } ?: emptyList()
    private fun at(c: JSONObject, where: String) = mounts(c).firstOrNull { it.optString("Destination") == where }
    /** A mount's own side: a folder, or the name of a Docker volume. */
    private fun source(m: JSONObject) = if (m.optString("Type") == "volume") m.optString("Name") else m.optString("Source")

    /** Why this Portainer cannot be updated from here, or null when it can. */
    fun unsupported(c: JSONObject): String? {
        val host = c.getJSONObject("HostConfig")
        val labels = c.getJSONObject("Config").optJSONObject("Labels")
        return when {
            labels?.has("com.docker.swarm.service.id") == true -> "Portainer runs as a Swarm service. Update it on the server."
            at(c, SOCK) == null -> "Portainer does not manage its own server. Update it on the server."
            at(c, "/data") == null -> "Portainer's data folder was not found. Update it on the server."
            host.optBoolean("AutoRemove") -> "Portainer was started to be removed when it stops. Update it on the server."
            host.optString("NetworkMode").startsWith("container:") -> "Portainer shares another container's network. Update it on the server."
            else -> null
        }
    }

    private fun strings(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }

    /**
     * The settings of a container, ready to make another like it from a newer image. What only came from
     * the old image is left out, so the new image brings its own.
     */
    fun clone(c: JSONObject, image: JSONObject, ref: String): JSONObject {
        val id = c.getString("Id")
        val conf = JSONObject(c.getJSONObject("Config").toString()).put("Image", ref)
        val host = JSONObject(c.getJSONObject("HostConfig").toString())
        val mode = host.optString("NetworkMode")

        if (conf.optString("Hostname") == id.take(12) || mode == "host") conf.remove("Hostname")
        fun same(k: String) = conf.opt(k)?.toString() == image.opt(k)?.toString()
        // A start command of one's own also switches off the image's arguments, so they go together.
        if (same("Entrypoint")) {
            conf.remove("Entrypoint")
            if (same("Cmd")) conf.remove("Cmd")
        }
        listOf("WorkingDir", "User", "StopSignal", "Healthcheck").forEach { if (same(it)) conf.remove(it) }
        val given = strings(image.optJSONArray("Env")).toSet()
        conf.put("Env", JSONArray(strings(conf.optJSONArray("Env")).filter { it !in given }))
        listOf("Labels", "ExposedPorts", "Volumes").forEach { k ->
            val mine = conf.optJSONObject(k) ?: return@forEach
            val theirs = image.optJSONObject(k) ?: return@forEach
            theirs.keys().asSequence().toList().forEach { if (mine.has(it) && mine.get(it).toString() == theirs.get(it).toString()) mine.remove(it) }
        }

        // A volume Docker made by itself is not in the settings: name it, or the data would stay behind.
        val binds = strings(host.optJSONArray("Binds")).toMutableList()
        val named = binds.map { it.split(':').getOrElse(1) { "" } }.toSet() +
            (host.optJSONArray("Mounts")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("Target") } } ?: emptyList())
        mounts(c).filter { it.optString("Type") == "volume" && it.optString("Destination") !in named }
            .forEach { binds.add("${it.optString("Name")}:${it.optString("Destination")}") }
        host.put("Binds", JSONArray(binds))

        val body = conf.put("HostConfig", host)
        val nets = c.optJSONObject("NetworkSettings")?.optJSONObject("Networks")
        if (mode !in PLAIN && nets?.has(mode) == true) {
            body.put("NetworkingConfig", JSONObject().put("EndpointsConfig", JSONObject().put(mode, endpoint(nets.getJSONObject(mode), id))))
        }
        return body
    }

    /** Networks beyond the first: they are joined one by one, which every Docker version allows. */
    fun otherNetworks(c: JSONObject): List<Pair<String, JSONObject>> {
        val mode = c.getJSONObject("HostConfig").optString("NetworkMode")
        val first = if (mode == "default") "bridge" else mode
        val nets = c.optJSONObject("NetworkSettings")?.optJSONObject("Networks") ?: return emptyList()
        return nets.keys().asSequence().toList().filter { it != first && it != "host" && it != "none" }.map { it to endpoint(nets.getJSONObject(it), c.getString("Id")) }
    }

    private fun endpoint(n: JSONObject, id: String) = JSONObject().apply {
        listOf("IPAMConfig", "Links", "DriverOpts").forEach { k -> if (!n.isNull(k)) put(k, n.get(k)) }
        put("Aliases", JSONArray(strings(n.optJSONArray("Aliases")).filter { it != id.take(12) }))
    }

    /** The helper: a small container that can reach Docker and Portainer's data, nothing else. */
    fun helper(c: JSONObject, next: String, image: String): JSONObject {
        val old = c.getJSONObject("HostConfig")
        val host = JSONObject()
            .put("Binds", JSONArray(listOf("${source(at(c, SOCK) ?: JSONObject())}:$SOCK", "${source(at(c, "/data") ?: JSONObject())}:/data")))
            .put("NetworkMode", "host") // reaches Portainer whichever network it is on
        listOf("SecurityOpt", "Privileged", "UsernsMode").forEach { k -> if (!old.isNull(k)) host.put(k, old.get(k)) }
        return JSONObject()
            .put("Image", image)
            .put("Entrypoint", JSONArray(listOf("sh", "-c")))
            .put("Cmd", JSONArray(listOf(SCRIPT)))
            .put("Env", JSONArray(listOf(
                "OLD=${c.getString("Id")}", "NEW=$next", "NAME=${c.getString("Name").trimStart('/')}",
                "ON_HOST=" + if (old.optString("NetworkMode") == "host") "127.0.0.1" else "",
            )))
            .put("HostConfig", host)
    }

    /** Reads what the helper wrote. */
    fun outcome(said: String): UpdateState {
        val lines = said.lineSequence().map { it.trimEnd('\r') }.filter { it.startsWith("stacks:") }.map { it.removePrefix("stacks:") }.toList()
        val log = Rules.logLines(lines.filter { it.startsWith("log:") }.joinToString("\n") { it.removePrefix("log:") }).joinToString("\n") { it.text }
        val back = lines.lastOrNull { it.startsWith("back:") }?.removePrefix("back:")
        val same = lines.lastOrNull { it.startsWith("same:") }?.removePrefix("same:")
        return when {
            "done" in lines -> UpdateState(UpdateState.Phase.DONE)
            back != null -> UpdateState(UpdateState.Phase.BACK, why = back, log = log)
            same != null -> UpdateState(UpdateState.Phase.UNCHANGED, why = same)
            else -> UpdateState(UpdateState.Phase.UNCHANGED, why = "The update stopped before it began." + if (said.isBlank()) "" else " " + said.trim().takeLast(300))
        }
    }

    private const val SOCK = "/var/run/docker.sock"
    private val PLAIN = listOf("", "default", "bridge", "host", "none")

    /**
     * Runs in the helper (busybox sh and the docker command). Whatever goes wrong, it ends with a
     * Portainer running: the new one, or the old one with its data as it was.
     */
    val SCRIPT = """
say() { echo "stacks:${'$'}1"; }
answers() {
  for h in ${'$'}ON_HOST ${'$'}(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}} {{end}}' "${'$'}1" 2>/dev/null); do
    for u in "http://${'$'}h:9000" "https://${'$'}h:9443"; do
      wget -q -T 4 --no-check-certificate -O - "${'$'}u/api/system/status" 2>/dev/null | grep -q '"Version"' && return 0
    done
  done
  return 1
}
state() { docker inspect -f "{{${'$'}2}}" "${'$'}1" 2>/dev/null; }
same() { docker start "${'$'}OLD" >/dev/null; docker rm -f "${'$'}NEW" >/dev/null; say "same:${'$'}1"; exit 0; }
sleep 3
used=${'$'}(du -sk /data | cut -f1)
free=${'$'}(df -Pk /data | awk 'NR==2 {print ${'$'}4}')
[ "${'$'}free" -gt "${'$'}((used + 20480))" ] || same "Not enough free space on the server to copy Portainer's data."
probe=no; answers "${'$'}OLD" && probe=yes
docker stop -t 30 "${'$'}OLD" >/dev/null || same "Portainer could not be stopped."
rm -rf /data/.stacks-copy-new
mkdir -m 700 /data/.stacks-copy-new || same "Portainer's data could not be copied."
for f in /data/* /data/.[!.]*; do
  [ -e "${'$'}f" ] || continue
  case "${'$'}f" in /data/.stacks-copy|/data/.stacks-copy-new) continue ;; esac
  cp -a "${'$'}f" /data/.stacks-copy-new/ || { rm -rf /data/.stacks-copy-new; same "Portainer's data could not be copied."; }
done
rm -rf /data/.stacks-copy
mv /data/.stacks-copy-new /data/.stacks-copy || same "Portainer's data could not be copied."
say copied
docker rename "${'$'}OLD" ${Updater.OLD} || same "The old container could not be renamed."
docker rename "${'$'}NEW" "${'$'}NAME" || { docker rename "${'$'}OLD" "${'$'}NAME"; same "The new container could not be renamed."; }
ok=no
if docker start "${'$'}NEW" >/dev/null; then
  i=0
  while [ ${'$'}i -lt 100 ]; do
    i=${'$'}((i + 1)); sleep 2
    if [ ${'$'}probe = yes ]; then answers "${'$'}NEW" && ok=yes && break
    elif [ ${'$'}i -ge 20 ] && [ "${'$'}(state "${'$'}NEW" .State.Status)" = running ] && [ "${'$'}(state "${'$'}NEW" .RestartCount)" = 0 ]; then ok=yes; break; fi
    [ "${'$'}(state "${'$'}NEW" .RestartCount)" -ge 4 ] && break
    [ "${'$'}(state "${'$'}NEW" .State.Status)" = exited ] && break
  done
fi
if [ ${'$'}ok = yes ]; then
  say done
  docker rm "${'$'}OLD" >/dev/null
  exit 0
fi
docker logs --tail 8 "${'$'}NEW" 2>&1 | sed 's/^/stacks:log:/'
docker rm -f "${'$'}NEW" >/dev/null
cp -af /data/.stacks-copy/. /data/ || say "log:The copied data could not be put back."
docker rename "${'$'}OLD" "${'$'}NAME"
docker start "${'$'}OLD" >/dev/null
say "back:The new version did not answer."
""".trim()
}
