package io.github.therepos.stacks

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A reply from Portainer that was not a success. `code` 0 means it never answered. */
class ApiError(val code: Int, message: String) : Exception(message)

/** Talks to one Portainer. Every call blocks: run it off the main thread (see Bg). */
class Api(val base: String, var apiKey: String? = null, var jwt: String? = null) {

    private fun call(method: String, path: String, body: String? = null, readMs: Int = 30_000): ByteArray {
        val c = try {
            URL(base + path).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            throw ApiError(0, "That address does not look right.")
        }
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = readMs
            c.setRequestProperty("Accept", "application/json")
            apiKey?.let { c.setRequestProperty("X-API-Key", it) }
            if (apiKey == null) jwt?.let { c.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            if (code in 200..299) return c.inputStream.use { it.readBytes() }
            val text = c.errorStream?.use { String(it.readBytes()) } ?: ""
            throw ApiError(code, Parse.errorText(text) ?: when (code) {
                401 -> "Portainer did not accept the sign-in."
                403 -> "This Portainer account is not allowed to do this."
                404 -> "Portainer does not have that any more."
                else -> "Portainer answered with error $code."
            })
        } catch (e: ApiError) {
            throw e
        } catch (e: java.net.UnknownHostException) {
            throw ApiError(0, "Can't find that address. Check the spelling and the connection.")
        } catch (e: javax.net.ssl.SSLException) {
            throw ApiError(0, "The secure connection failed. Android does not trust a self-signed certificate: use an address with a trusted certificate, or http on a home network.")
        } catch (e: java.net.SocketTimeoutException) {
            throw ApiError(0, "Portainer took too long to answer.")
        } catch (e: java.io.IOException) {
            throw ApiError(0, "Portainer is not answering at this address.")
        } finally {
            c.disconnect()
        }
    }

    private fun text(method: String, path: String, body: String? = null, readMs: Int = 30_000) =
        String(call(method, path, body, readMs), Charsets.UTF_8)

    /** Portainer's version, to confirm the address really is a Portainer. */
    fun version(): String {
        val reply = try {
            text("GET", "/api/system/status")
        } catch (e: ApiError) {
            if (e.code == 0) throw e
            text("GET", "/api/status")
        }
        return try {
            JSONObject(reply).optString("Version").ifEmpty { throw ApiError(0, "") }
        } catch (e: Exception) {
            throw ApiError(0, "Something answered at this address, but it is not Portainer.")
        }
    }

    /** Signs in with the Portainer username and password; keeps the short-lived token. */
    fun login(username: String, password: String) {
        val reply = text("POST", "/api/auth", JSONObject().put("Username", username).put("Password", password).toString())
        jwt = JSONObject(reply).getString("jwt")
    }

    /** Asks Portainer for a long-lived key for this phone. Returns the key and its number. */
    fun createKey(userId: Int, password: String, description: String): Pair<String, Int> {
        val reply = JSONObject(text("POST", "/api/users/$userId/tokens", JSONObject().put("password", password).put("description", description).toString()))
        return reply.getString("rawAPIKey") to (reply.optJSONObject("apiKey")?.optInt("id") ?: 0)
    }

    fun deleteKey(userId: Int, keyId: Int) {
        call("DELETE", "/api/users/$userId/tokens/$keyId")
    }

    /** The signed-in user's name and number, where Portainer offers it. */
    fun me(): Pair<String, Int>? = try {
        val o = JSONObject(text("GET", "/api/users/me"))
        o.optString("Username") to o.optInt("Id")
    } catch (e: Exception) {
        null
    }

    fun environments(): List<Environment> = Parse.environments(text("GET", "/api/endpoints"))

    fun stacks(): List<Stack> = Parse.stacks(text("GET", "/api/stacks"))

    fun containers(env: Int): List<Container> = Parse.containers(text("GET", "/api/endpoints/$env/docker/containers/json?all=true"))

    /** action: start, stop or restart. */
    fun containerDo(env: Int, id: String, action: String) {
        try {
            call("POST", "/api/endpoints/$env/docker/containers/$id/$action", readMs = 120_000)
        } catch (e: ApiError) {
            if (e.code != 304) throw e // 304: already in that state
        }
    }

    /** Any call to Docker itself, passed on by Portainer. */
    fun docker(env: Int, method: String, path: String, body: JSONObject? = null, readMs: Int = 60_000): String =
        text(method, "/api/endpoints/$env/docker$path", body?.toString(), readMs)

    fun dockerBytes(env: Int, path: String): ByteArray = call("GET", "/api/endpoints/$env/docker$path")

    /** Portainer's version, and the newest one it knows of ("" when it does not say). */
    fun versions(): Pair<String, String> = try {
        val o = JSONObject(text("GET", "/api/system/version"))
        o.getString("ServerVersion") to o.optString("LatestVersion")
    } catch (e: org.json.JSONException) {
        version() to ""
    } catch (e: ApiError) {
        if (e.code != 404 && e.code != 403) throw e
        version() to ""
    }

    fun inspect(env: Int, id: String): JSONObject = JSONObject(text("GET", "/api/endpoints/$env/docker/containers/$id/json"))

    fun stats(env: Int, id: String): JSONObject = JSONObject(text("GET", "/api/endpoints/$env/docker/containers/$id/stats?stream=false"))

    fun logs(env: Int, id: String, tail: Int = 300): String =
        Rules.demux(call("GET", "/api/endpoints/$env/docker/containers/$id/logs?stdout=true&stderr=true&timestamps=true&tail=$tail"))

    fun stackFile(id: Int): String = JSONObject(text("GET", "/api/stacks/$id/file")).optString("StackFileContent")

    /** action: start or stop. */
    fun stackDo(stack: Stack, action: String) {
        call("POST", "/api/stacks/${stack.id}/$action?endpointId=${stack.endpointId}", readMs = 300_000)
    }

    private fun json(env: List<EnvVar>) = JSONArray().also { a ->
        env.forEach { a.put(JSONObject().put("name", it.name).put("value", it.value)) }
    }

    /** Makes a new stack that Portainer fetches from the repo, so Redeploy later gets the newest file. */
    fun deployFromRepo(env: Int, name: String, repo: Repo, path: String, vars: List<EnvVar>) {
        val body = JSONObject().put("name", name).put("env", json(vars))
            .put("repositoryURL", repo.url)
            .put("repositoryReferenceName", "refs/heads/${repo.branch}")
            .put("composeFile", path)
            .put("repositoryAuthentication", repo.token.isNotEmpty())
        if (repo.token.isNotEmpty()) body.put("repositoryUsername", repo.slug.substringBefore('/')).put("repositoryPassword", repo.token)
        call("POST", "/api/stacks/create/standalone/repository?endpointId=$env", body.toString(), readMs = 900_000)
    }

    /** Makes a new stack from pasted text, which Portainer keeps. */
    fun deployText(env: Int, name: String, text: String, vars: List<EnvVar>) {
        val body = JSONObject().put("name", name).put("env", json(vars)).put("stackFileContent", text)
        call("POST", "/api/stacks/create/standalone/string?endpointId=$env", body.toString(), readMs = 900_000)
    }

    /**
     * Deploys the stack again. A stack made from a Git repository pulls its latest compose file;
     * any other stack reuses the file Portainer holds. Variables are sent back unchanged.
     */
    fun redeploy(stack: Stack, pullImages: Boolean, prune: Boolean) {
        val body = JSONObject().put("env", json(stack.env)).put("prune", prune).put("pullImage", pullImages)
        if (stack.git != null) {
            body.put("repositoryReferenceName", stack.git.ref)
            body.put("repositoryAuthentication", stack.git.auth)
            // An empty password tells Portainer to keep using the one it has saved.
            if (stack.git.auth) body.put("repositoryUsername", stack.git.username).put("repositoryPassword", "")
            call("PUT", "/api/stacks/${stack.id}/git/redeploy?endpointId=${stack.endpointId}", body.toString(), readMs = 900_000)
        } else {
            body.put("stackFileContent", stackFile(stack.id))
            call("PUT", "/api/stacks/${stack.id}?endpointId=${stack.endpointId}", body.toString(), readMs = 900_000)
        }
    }
}
