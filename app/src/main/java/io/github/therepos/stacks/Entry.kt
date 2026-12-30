package io.github.therepos.stacks

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

private fun Screen.centered(vararg views: View?): View {
    val c = ctx.col(*views).apply { gravity = Gravity.CENTER_VERTICAL }
    c.pad(8, 24, 8, 24)
    return ctx.page(c)
}

fun Screen.errorLabel(): TextView = ctx.label("", 14f, Th.bad).apply { visibility = View.GONE }

fun TextView.say(s: String?) {
    text = s ?: ""
    visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
}

private fun host(base: String?) = (base ?: "").substringAfter("://")

/** First run: where is your Portainer? */
class ConnectScreen(act: MainActivity) : Screen(act) {
    override fun build(): View {
        val mark = ctx.row(
            FrameLayout(ctx).apply {
                background = shape(Th.amber, ctx.dp(12).toFloat())
                addView(ctx.icon(R.drawable.ic_layers, Th.onAmber, 26), FrameLayout.LayoutParams(ctx.dp(26), ctx.dp(26), Gravity.CENTER))
            }.lay(44, 44, r = 10),
            ctx.title("Stacks", 36f),
        )
        val field = Field(ctx, "Portainer address", "https://portainer.example.com", url = true, help = "The address used to open Portainer in a browser.")
        App.vault.base?.let { field.input.setText(it) }
        val warn = ctx.label("This address is not encrypted. Use it only on a home network.", 13f, Th.sub).apply { visibility = View.GONE }
        val error = errorLabel()
        lateinit var go: LinearLayout
        go = ctx.button("Continue", R.drawable.ic_chevron, primary = true) {
            val address = Rules.address(field.value)
            if (address == null) {
                error.say("Enter the Portainer address.")
                return@button
            }
            error.say(null)
            warn.visibility = if (address.startsWith("http://")) View.VISIBLE else View.GONE
            go.alpha = 0.5f
            go.isEnabled = false
            load({ Api(address).version() }) { r ->
                go.alpha = 1f
                go.isEnabled = true
                r.onSuccess {
                    App.vault.base = address
                    App.vault.version = it
                    act.go(SignInScreen(act))
                }.onFailure { error.say(it.plain()) }
            }
        }
        return centered(
            mark,
            ctx.label("Portainer, made for the phone.", 15f, Th.sub).lay(t = 8, b = 22),
            field.view,
            warn.lay(t = 8),
            error.lay(t = 10),
            go.lay(MATCH, 48, t = 18),
        )
    }
}

/** Sign in with the person's own Portainer login, or with an access token they made. */
class SignInScreen(act: MainActivity, private val tokenMode: Boolean = false, private val notice: String? = null) : Screen(act) {
    private class Done(val key: String, val keyId: Int, val userId: Int, val username: String, val env: Environment)

    override fun build(): View {
        val base = App.vault.base ?: ""
        val server = ctx.row(
            ctx.icon(R.drawable.ic_globe, Th.sub, 18).lay(18, 18, r = 10),
            ctx.label(host(base), 14f).oneLine().lay(0, WRAP, 1f),
            ctx.label("Change", 14f, Th.text, bold = true).apply {
                paint.isUnderlineText = true
                minimumHeight = ctx.dp(44)
                gravity = Gravity.CENTER
                pad(10, 0, 8, 0)
                tap(12) { act.reset(ConnectScreen(act)) }
            },
        ).apply { background = shape(Th.soft, ctx.dp(16).toFloat()); pad(16, 4, 6, 4) }

        val user = Field(ctx, "Username")
        if (App.vault.username != "Access token") user.input.setText(App.vault.username)
        val pass = Field(ctx, "Password", password = true, help = "Not kept on this phone. Portainer gives this app its own key, which sign out removes.")
        val token = Field(ctx, "Access token", password = true, help = "Made in Portainer under My account, Access tokens.")
        val error = errorLabel()
        error.say(notice)

        lateinit var go: LinearLayout
        go = ctx.button("Sign in", R.drawable.ic_chevron, primary = true) {
            val u = user.value.trim()
            val p = pass.value
            val t = token.value.trim()
            if (if (tokenMode) t.isEmpty() else (u.isEmpty() || p.isEmpty())) {
                error.say(if (tokenMode) "Paste the access token." else "Enter the username and password.")
                return@button
            }
            error.say(null)
            go.alpha = 0.5f
            go.isEnabled = false
            load({ signIn(base, u, p, t) }) { r ->
                go.alpha = 1f
                go.isEnabled = true
                r.onSuccess { d ->
                    val v = App.vault
                    v.apiKey = d.key
                    v.keyId = d.keyId
                    v.userId = d.userId
                    v.username = d.username
                    v.envId = d.env.id
                    v.envName = d.env.name
                    act.unlock()
                }.onFailure { error.say(it.plain()) }
            }
        }
        val other = ctx.label(if (tokenMode) "Use username and password instead" else "Use an access token instead", 14f, Th.text, bold = true).apply {
            paint.isUnderlineText = true
            gravity = Gravity.CENTER
            minimumHeight = ctx.dp(44)
            tap(12) { act.reset(SignInScreen(act, !tokenMode)) }
        }
        return centered(
            ctx.title("Sign in"),
            ctx.label(if (tokenMode) "Use an access token from Portainer." else "Use the Portainer username and password.", 15f, Th.sub).lay(t = 6, b = 16),
            server.lay(MATCH, WRAP, b = 16),
            if (tokenMode) token.view else user.view,
            if (tokenMode) null else pass.view.lay(MATCH, WRAP, t = 14),
            error.lay(t = 12),
            go.lay(MATCH, 48, t = 18),
            other.lay(MATCH, 44, t = 6),
        )
    }

    private fun signIn(base: String, username: String, password: String, token: String): Done {
        val api = Api(base)
        var keyId = 0
        var userId: Int
        var name = username
        if (tokenMode) {
            api.apiKey = token
        } else {
            try {
                api.login(username, password)
            } catch (e: ApiError) {
                throw if (e.code == 401 || e.code == 422) ApiError(e.code, "Wrong username or password.") else e
            }
        }
        val envs = try {
            api.environments()
        } catch (e: ApiError) {
            throw if (tokenMode && (e.code == 401 || e.code == 403)) ApiError(e.code, "Portainer did not accept that access token.") else e
        }
        val me = api.me()
        if (tokenMode) {
            userId = me?.second ?: 0
            name = me?.first?.ifEmpty { null } ?: "Access token"
        } else {
            userId = Parse.jwtUserId(api.jwt ?: "") ?: me?.second
                ?: throw ApiError(0, "Signed in, but Portainer did not return the account. Use an access token instead.")
            val made = try {
                api.createKey(userId, password, "Stacks on ${Build.MODEL}")
            } catch (e: ApiError) {
                throw ApiError(e.code, "Signed in, but Portainer would not give this app its own key (${e.message}). Use an access token instead.")
            }
            keyId = made.second
            api.apiKey = made.first
        }
        val env = envs.firstOrNull { it.type in listOf(1, 2, 4) }
            ?: throw ApiError(0, "This Portainer has no Docker environment for Stacks to show.")
        return Done(api.apiKey ?: "", keyId, userId, name, env)
    }
}

/** Shown when the app opens with a saved sign-in and the phone has a screen lock. */
class UnlockScreen(act: MainActivity) : Screen(act) {
    private var asked = false

    override fun build(): View = centered(
        FrameLayout(ctx).apply {
            background = shape(Th.chip, ctx.dp(44).toFloat())
            addView(ctx.icon(R.drawable.ic_finger, Th.text, 42), FrameLayout.LayoutParams(ctx.dp(42), ctx.dp(42), Gravity.CENTER))
        }.lay(88, 88).apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL },
        ctx.title("Welcome back, ${App.vault.username}", 24f).apply { gravity = Gravity.CENTER }.lay(MATCH, WRAP, t = 18),
        ctx.label(host(App.vault.base), 15f, Th.sub).apply { gravity = Gravity.CENTER }.lay(MATCH, WRAP, t = 6, b = 22),
        ctx.button("Unlock", R.drawable.ic_finger, primary = true) { ask() }.lay(MATCH, 48),
        ctx.label("Sign out", 14f, Th.text, bold = true).apply {
            paint.isUnderlineText = true
            gravity = Gravity.CENTER
            minimumHeight = ctx.dp(44)
            tap(12) { signOut(act) }
        }.lay(MATCH, 44, t = 6),
    )

    override fun shown() {
        if (!asked) ask()
    }

    private fun ask() {
        asked = true
        val prompt = BiometricPrompt.Builder(act)
            .setTitle("Unlock Stacks")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
            .build()
        prompt.authenticate(CancellationSignal(), act.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                if (alive) act.unlock()
            }
        })
    }
}

/** Removes this phone's key from Portainer (when the app made it) and forgets the sign-in and the compose repos. */
fun signOut(act: MainActivity) {
    val v = App.vault
    v.repos = emptyList()
    GitHub.forget()
    Updates.forget()
    val api = App.api ?: Api(v.base ?: "", v.apiKey)
    val userId = v.userId
    val keyId = v.keyId
    v.signOut()
    App.api = null
    App.snap = null
    if (keyId > 0 && userId > 0) Bg.run({ api.deleteKey(userId, keyId) }) { }
    act.reset(SignInScreen(act))
}

class SettingsScreen(act: MainActivity) : Screen(act) {
    // Built again on return, so a repo that was just added or removed shows.
    override fun hidden() {
        view = null
        Updates.watcher = null
    }

    override fun shown() {
        Updates.watcher = { if (alive) showUpdate() }
        showUpdate()
        if (Updates.running || (Updates.check != null && !Updates.stale)) return
        val api = App.api ?: return
        val env = App.vault.envId
        load({ Updater(api, env).check() }) { r ->
            Updates.found(r.getOrNull() ?: UpdateCheck(UpdateCheck.Kind.NO, "", "", "Could not check for a newer version: ${r.exceptionOrNull()?.plain()}"))
            showUpdate()
        }
    }

    private lateinit var updates: FrameLayout

    private fun showUpdate() {
        updates.removeAllViews()
        updates.addView(updateRow())
    }

    override fun build(): View {
        updates = FrameLayout(ctx)
        val v = App.vault
        val account = ctx.row(
            ctx.label(v.username.take(1).uppercase(), 17f, Th.text, bold = true).apply {
                gravity = Gravity.CENTER
                background = shape(Th.chip, ctx.dp(22).toFloat())
            }.lay(44, 44, r = 12),
            ctx.col(
                ctx.label(v.username, 16f, Th.text, bold = true).oneLine(),
                ctx.label("Portainer account", 13f, Th.sub).lay(t = 2),
            ).lay(0, WRAP, 1f),
            ctx.label("Sign out", 14f, Th.text, bold = true).apply {
                gravity = Gravity.CENTER
                background = shape(Th.card, ctx.dp(22).toFloat(), Th.line, ctx.dp(1))
                pad(16, 0, 16, 0)
                tap(22) { signOut(act) }
            }.lay(WRAP, 44),
        ).pad(14, 12, 14, 12)

        val lock = ctx.toggleRow("Fingerprint unlock", if (act.secure()) "Asks when Stacks opens" else "Set a screen lock on this phone first", v.lock) { v.lock = it }.pad(14, 4, 8, 4)

        val themes = listOf("device" to "Device", "light" to "Light", "dark" to "Dark")
        val seg = ctx.row().apply { background = shape(Th.soft, ctx.dp(24).toFloat()); pad(4, 4, 4, 4) }
        themes.forEach { (key, name) ->
            val on = v.theme == key
            seg.addView(ctx.label(name, 14f, if (on) Th.text else Th.sub, bold = true).apply {
                gravity = Gravity.CENTER
                if (on) background = shape(Th.card, ctx.dp(20).toFloat(), Th.line, ctx.dp(1))
                isSelected = on
                tap(20) {
                    v.theme = key
                    act.repaint()
                }
            }.lay(0, 40, 1f))
        }

        val content = ctx.col(
            topBar("Settings"),
            ctx.heading("Account"),
            ctx.card(account, lock).lay(MATCH, WRAP, b = 20),
            ctx.heading("Portainer"),
            ctx.card(ctx.listRow(v.envName.ifEmpty { "Environment" }, host(v.base), note = if (v.version.isEmpty()) null else "Version ${v.version}", chevron = false), updates).lay(MATCH, WRAP, b = 20),
            ctx.heading("Compose repos"),
            ctx.card(
                *v.repos.map { r -> ctx.listRow(r.slug, if (r.token.isEmpty()) "Public · ${r.branch}" else "Token saved · ${r.branch}") { act.go(RepoScreen(act, r)) } }.toTypedArray(),
                ctx.listRow("Add a repo") { act.go(RepoScreen(act)) },
            ).lay(MATCH, WRAP, b = 20),
            ctx.heading("Appearance"),
            seg.lay(MATCH, WRAP, b = 20),
            ctx.label("Stacks ${BuildConfig.VERSION_NAME}. Not made by or connected with Portainer.", 13f, Th.sub).apply { gravity = Gravity.CENTER }.lay(MATCH, WRAP, t = 4),
        )
        return ctx.page(content)
    }
}

/** Back button, an optional title with a second line, and optional buttons on the right. */
fun Screen.topBar(title: String? = null, sub: String? = null, vararg right: View): LinearLayout = ctx.row(
    ctx.roundButton(R.drawable.ic_back, "Back") { act.back() },
    if (title == null) ctx.gap().lay(0, 1, 1f) else ctx.col(
        ctx.title(title, 22f).oneLine(),
        sub?.let { ctx.label(it, 13f, Th.sub).oneLine().lay(t = 2) },
    ).lay(0, WRAP, 1f, l = 12, r = 12),
    *right,
).lay(MATCH, WRAP, b = 14)
