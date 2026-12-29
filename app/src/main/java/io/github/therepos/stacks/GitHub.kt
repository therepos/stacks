package io.github.therepos.stacks

import java.net.HttpURLConnection
import java.net.URL

/** Reads a repo's compose files from GitHub in one download. Blocking: run it through Bg. */
object GitHub {
    /** The last answer for each repo, so going back and forth does not download again. */
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<ComposeFile>>>()

    fun recent(repo: Repo): List<ComposeFile>? = seen[repo.key]?.second
    fun fresh(repo: Repo): Boolean = System.currentTimeMillis() - (seen[repo.key]?.first ?: 0) < 60_000
    fun forget() = seen.clear()

    fun files(repo: Repo): List<ComposeFile> {
        // Without a token the plain download address is used: it has no hourly limit.
        val address = if (repo.token.isEmpty()) "https://codeload.github.com/${repo.slug}/zip/refs/heads/${repo.branch}"
        else "https://api.github.com/repos/${repo.slug}/zipball/refs/heads/${repo.branch}"
        // Errors carry code 0, never GitHub's own: a 401 here must not look like Portainer's sign-in expiring.
        try {
            val c = URL(address).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "Stacks")
                if (repo.token.isNotEmpty()) c.setRequestProperty("Authorization", "Bearer ${repo.token}")
                val code = c.responseCode
                if (code != 200) throw ApiError(0, why(code, repo))
                return Compose.fromZip(c.inputStream).also { seen[repo.key] = System.currentTimeMillis() to it }
            } finally {
                c.disconnect()
            }
        } catch (e: java.net.SocketTimeoutException) {
            throw ApiError(0, "GitHub took too long to answer. Try again.")
        } catch (e: java.io.IOException) {
            throw ApiError(0, "GitHub is not answering. Check the internet connection.")
        }
    }

    private fun why(code: Int, repo: Repo) = when {
        code == 401 -> "GitHub did not accept the access token. Make a new one and enter it again."
        code == 404 && repo.token.isEmpty() -> "No public repo at this address with a branch named ${repo.branch}. A private repo needs an access token."
        code == 404 -> "The access token cannot see this repo, or it has no branch named ${repo.branch}."
        code == 403 || code == 429 -> "GitHub refused for now. Check that the access token can read this repo, or try again later."
        else -> "GitHub answered with error $code."
    }
}
