package io.github.therepos.stacks

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.window.OnBackInvokedDispatcher

/** What the whole app shares: the saved sign-in, the connection and the last list it loaded. */
object App {
    lateinit var vault: Vault
    var api: Api? = null
    var snap: Snapshot? = null

    fun connect() {
        api = Api(vault.base ?: "", vault.apiKey)
    }

    /** Fetches stacks and containers together. Blocks: call from Bg. */
    fun load(): Snapshot {
        val a = api ?: throw ApiError(401, "Not signed in.")
        val containers = a.containers(vault.envId)
        val s = Snapshot(Rules.withUnmanaged(a.stacks(), containers, vault.envId), containers)
        snap = s
        return s
    }
}

/** One full-screen page. The activity keeps a pile of these; Back takes the top one off. */
abstract class Screen(val act: MainActivity) {
    val ctx: Context get() = act
    var alive = false
    var view: View? = null
    abstract fun build(): View
    open fun shown() {}
    open fun hidden() {}
    /** True when the page dealt with Back itself. */
    open fun onBack(): Boolean = false

    /** Runs work in the background and hands the result back only if this page is still up. */
    fun <T> load(work: () -> T, done: (Result<T>) -> Unit) = Bg.run(work) { r ->
        if (!alive) return@run
        val e = r.exceptionOrNull()
        if (e is ApiError && e.code == 401) act.expired() else done(r)
    }
}

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private val pile = ArrayList<Screen>()
    private var stoppedAt = 0L
    private var unlocked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.vault = Vault(applicationContext)
        root = FrameLayout(this)
        setContentView(root)
        root.setOnApplyWindowInsetsListener { v, insets ->
            val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(i.left, i.top, i.right, i.bottom)
            WindowInsets.CONSUMED
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        }
        start()
    }

    /** Picks the first page from what is saved: address, sign-in, unlock or the lists. */
    fun start() {
        paint()
        val v = App.vault
        reset(
            when {
                v.base == null -> ConnectScreen(this)
                !v.signedIn || v.apiKey == null -> SignInScreen(this)
                v.lock && !unlocked && secure() -> UnlockScreen(this)
                else -> {
                    App.connect()
                    HomeScreen(this)
                }
            }
        )
    }

    fun secure(): Boolean = getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    fun unlock() {
        unlocked = true
        start()
    }

    /** Portainer no longer accepts the saved key: back to sign-in, with the reason. */
    fun expired() {
        App.vault.signOut()
        App.api = null
        App.snap = null
        reset(SignInScreen(this, notice = "Portainer no longer accepts this phone's key. Sign in again."))
    }

    private fun paint() {
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        Th.dark = when (App.vault.theme) { "dark" -> true; "light" -> false; else -> night }
        window.decorView.setBackgroundColor(Th.bg)
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (Th.dark) 0 else light, light)
    }

    /** Redraws everything after the light or dark choice changes. */
    fun repaint() {
        paint()
        val top = pile.lastOrNull() ?: return
        pile.forEach { it.view = null }
        show(top)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val was = Th.dark
        paint()
        if (was != Th.dark) repaint()
    }

    private fun show(s: Screen) {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(root.windowToken, 0)
        root.removeAllViews()
        val v = s.view ?: s.build().also { s.view = it }
        root.addView(v, FrameLayout.LayoutParams(MATCH, MATCH))
        s.alive = true
        s.shown()
    }

    fun go(s: Screen) {
        pile.lastOrNull()?.let { it.alive = false; it.hidden() }
        pile.add(s)
        show(s)
    }

    fun reset(s: Screen) {
        pile.forEach { it.alive = false; it.hidden() }
        pile.clear()
        pile.add(s)
        show(s)
    }

    /** Back to the lists, with the Stacks list on top. */
    fun home() {
        val first = pile.first()
        pile.forEach { it.alive = false; it.hidden() }
        pile.clear()
        pile.add(first)
        (first as? HomeScreen)?.showStacks()
        show(first)
    }

    private var picked: ((String?) -> Unit)? = null

    /** Lets the person pick a text file; hands back what is in it, or null when it cannot be read. */
    fun pickText(done: (String?) -> Unit) {
        picked = done
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK)
        } catch (e: android.content.ActivityNotFoundException) {
            picked = null
            toast("This phone has no file picker. Use the clipboard instead.")
        }
    }

    @Deprecated("The replacement needs a library this app does not use")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val done = picked
        picked = null
        val uri = data?.data
        if (requestCode != PICK || resultCode != RESULT_OK || uri == null || done == null) return
        Bg.run({
            contentResolver.openInputStream(uri)?.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val part = ByteArray(8192)
                while (out.size() <= MAX_PICK) {
                    val n = s.read(part)
                    if (n < 0) break
                    out.write(part, 0, n)
                }
                if (out.size() > MAX_PICK) null else String(out.toByteArray(), Charsets.UTF_8)
            }
        }) { done(it.getOrNull()) }
    }

    fun back() {
        if (pile.lastOrNull()?.onBack() == true) return
        if (pile.size <= 1) {
            finish()
            return
        }
        val top = pile.removeAt(pile.size - 1)
        top.alive = false
        top.hidden()
        show(pile.last())
    }

    @Deprecated("Android 12 only; later versions use the back callback registered in onCreate")
    @android.annotation.SuppressLint("GestureBackNavigation")
    override fun onBackPressed() = back()

    override fun onStop() {
        super.onStop()
        stoppedAt = System.currentTimeMillis()
        pile.lastOrNull()?.hidden()
    }

    override fun onStart() {
        super.onStart()
        if (stoppedAt == 0L) return // first start: onCreate has already shown the page
        val away = System.currentTimeMillis() - stoppedAt > (if (picked != null) 300_000 else 60_000)
        stoppedAt = 0
        // Away for over a minute (five while picking a file): ask for the fingerprint again.
        if (away && App.vault.signedIn && App.vault.lock && secure()) {
            unlocked = false
            start()
        } else if (pile.isNotEmpty() && pile.last().alive) {
            pile.last().shown()
        }
    }

    private companion object {
        const val PICK = 1
        const val MAX_PICK = 512 * 1024
    }
}
