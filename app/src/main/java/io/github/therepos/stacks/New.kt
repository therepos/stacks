package io.github.therepos.stacks

import android.content.ClipboardManager
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

private fun EditText.changed(f: (String) -> Unit) = addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable?) = f(s.toString())
})

private fun Context.clipboard(): String =
    (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString() ?: ""

/** A round grey icon at the start of a row. */
private fun Context.bullet(iconRes: Int): View = FrameLayout(this).apply {
    background = shape(Th.chip, dp(18).toFloat())
    addView(icon(iconRes, Th.text, 18), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
}.lay(36, 36, r = 12)

private fun Context.note(title: String, text: String): View = col(
    label(title, 14f, Th.text, bold = true),
    label(text, 14f, Th.sub).lay(t = 4),
).apply { background = shape(Th.soft, dp(16).toFloat()); pad(16, 14, 16, 14) }

/** A page with one button that stays at the bottom while the rest scrolls. */
private fun Context.pageWithButton(content: LinearLayout, foot: LinearLayout): View = col(
    page(content).lay(MATCH, 0, 1f),
    View(this).apply { setBackgroundColor(Th.line) }.lay(MATCH, 1),
    foot.pad(16, 12, 16, 12).lay(MATCH, WRAP),
)

/** Step 1 of a new deploy: choose a compose file from a repo, or paste one. */
class NewScreen(act: MainActivity) : Screen(act) {
    private var query = ""
    private val failed = HashMap<String, String>()
    private val loading = HashSet<String>()
    private lateinit var searchBox: View
    private lateinit var body: LinearLayout

    override fun build(): View {
        body = ctx.col()
        val search = EditText(ctx).apply {
            background = null
            setTextColor(Th.text)
            setHintTextColor(Th.sub)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isSingleLine = true
            setPadding(0, 0, 0, 0)
            hint = "Search compose files"
            contentDescription = hint
            setText(query)
            changed {
                query = it.trim()
                fill()
            }
        }
        searchBox = ctx.row(ctx.icon(R.drawable.ic_search, Th.sub, 18).lay(18, 18, r = 10), search.lay(0, 48, 1f)).apply {
            background = shape(Th.soft, ctx.dp(24).toFloat())
            pad(16, 0, 16, 0)
        }
        return ctx.page(ctx.col(topBar("Deploy", "Step 1 of 2 · choose a compose file"), searchBox.lay(MATCH, 48, b = 18), body))
    }

    override fun shown() {
        App.vault.repos.forEach { if (!GitHub.fresh(it)) fetch(it) }
        fill()
    }

    private fun fetch(repo: Repo) {
        if (!loading.add(repo.key)) return
        // Not through Screen.load: the answer is remembered even if this page has gone.
        Bg.run({ GitHub.files(repo) }) { r ->
            loading.remove(repo.key)
            val why = r.exceptionOrNull()?.plain()
            if (why == null) failed.remove(repo.key) else failed[repo.key] = why
            if (alive) fill()
        }
    }

    private fun fill() {
        val repos = App.vault.repos
        searchBox.visibility = if (repos.isEmpty()) View.GONE else View.VISIBLE
        body.removeAllViews()
        val existing = App.snap?.stacks?.associateBy { it.name.lowercase() } ?: emptyMap()
        repos.forEach { repo ->
            body.addView(ctx.heading(repo.slug))
            val why = failed[repo.key]
            val files = GitHub.recent(repo)
            if (why != null) body.addView(ctx.card(ctx.col(
                ctx.label(why, 14f, Th.bad),
                ctx.row(
                    ctx.button("Try again", R.drawable.ic_restart) { fetch(repo); failed.remove(repo.key); fill() }.lay(0, 48, 1f, r = 10),
                    ctx.button("Repo settings") { act.go(RepoScreen(act, repo)) }.lay(0, 48, 1f),
                ).lay(MATCH, WRAP, t = 12),
            ).pad(14, 14, 14, 14)).lay(MATCH, WRAP, b = 18))
            else if (files == null) body.addView(ctx.label("Loading…", 15f, Th.sub).pad(6, 4, 6, 18))
            else if (files.isEmpty()) body.addView(ctx.label("No compose files here. Name them app-compose.yml.", 15f, Th.sub).pad(6, 4, 6, 18))
            else {
                // What is not deployed yet comes first: that is what this page is for.
                val shown = files.filter { it.app.contains(query, true) }.sortedBy { Compose.stackName(it.app) in existing }
                if (shown.isEmpty()) body.addView(ctx.label("Nothing matches.", 15f, Th.sub).pad(6, 4, 6, 18))
                else body.addView(ctx.card(*shown.map { f ->
                    val stack = existing[Compose.stackName(f.app)]
                    if (stack != null) ctx.listRow(f.app, "Already deployed", ctx.bullet(R.drawable.ic_check)) { act.go(StackScreen(act, stack.name)) }
                    else ctx.listRow(f.app, Compose.about(f), ctx.bullet(R.drawable.ic_logs)) { act.go(FillScreen(act, f, repo)) }
                }.toTypedArray()).lay(MATCH, WRAP, b = 18))
            }
        }
        if (repos.isNotEmpty()) body.addView(ctx.heading("From somewhere else"))
        body.addView(ctx.card(
            ctx.listRow("Paste a compose file", "From the clipboard", ctx.bullet(R.drawable.ic_paste)) { act.go(PasteScreen(act)) },
            ctx.listRow("Add a repo", "From GitHub", ctx.bullet(R.drawable.ic_plus)) { act.go(RepoScreen(act)) },
        ))
        if (repos.isEmpty()) body.addView(ctx.label("With a repo, compose files are listed here and variables are prefilled.", 14f, Th.sub).pad(6, 12, 6, 0))
    }
}

/** Adds a compose repo, or changes the token of one that is there. */
class RepoScreen(act: MainActivity, private val old: Repo? = null) : Screen(act) {
    override fun build(): View {
        val address = Field(ctx, "Repo address", "https://github.com/owner/repo", url = true)
        val branch = Field(ctx, "Branch")
        val token = Field(ctx, "Access token", password = true,
            help = if (old?.token.isNullOrEmpty()) "Only for private repos. Read-only is enough." else "Saved. Leave empty to keep it.")
        token.input.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        address.input.setText(old?.url ?: "")
        branch.input.setText(old?.branch ?: "main")
        val error = errorLabel()
        lateinit var go: LinearLayout
        go = ctx.button(if (old == null) "Connect" else "Save", R.drawable.ic_chevron, primary = true) {
            val slug = Compose.repoSlug(address.value)
            if (slug.isNullOrEmpty()) {
                error.say(if (slug == null) "Enter the repo address, such as https://github.com/owner/repo." else "Only repos on github.com work for now.")
                return@button
            }
            val repo = Repo(slug, branch.value.trim().ifEmpty { "main" }, token.value.trim().ifEmpty { old?.token ?: "" })
            error.say(null)
            go.alpha = 0.5f
            go.isEnabled = false
            load({ GitHub.files(repo) }) { r ->
                go.alpha = 1f
                go.isEnabled = true
                r.onSuccess {
                    App.vault.repos = App.vault.repos.filter { it.key != repo.key && it.key != old?.key } + repo
                    act.back()
                }.onFailure { error.say(it.plain()) }
            }
        }
        // The button and the reason stay above the keyboard, which covers the lower half while typing.
        return ctx.pageWithButton(ctx.col(
            topBar(if (old == null) "Add a repo" else "Compose repo"),
            address.view,
            branch.view.lay(MATCH, WRAP, t = 14),
            token.view.lay(MATCH, WRAP, t = 14),
            ctx.note("One token, entered once", "Lists the compose files, and is passed to Portainer on each deploy so it can fetch them. Nothing to set up in Portainer.").lay(MATCH, WRAP, t = 14),
            ctx.note("Prefilled variables", "Keep app.env next to app-compose.yml and its values are prefilled.").lay(MATCH, WRAP, t = 14),
            if (old == null) null else ctx.button("Remove", R.drawable.ic_close) {
                confirm("Remove ${old.slug}?", "Its compose files are no longer listed and the saved token is deleted from this phone. Stacks already deployed stay as they are.", "Remove", R.drawable.ic_close) {
                    App.vault.repos = App.vault.repos.filter { it.key != old.key }
                    act.back()
                }
            }.lay(MATCH, 48, t = 14),
        ), ctx.col(error.lay(MATCH, WRAP, b = 10), go.lay(MATCH, 48)))
    }
}

/** Step 1 without a repo: a name and the text of a compose file. */
class PasteScreen(act: MainActivity) : Screen(act) {
    override fun build(): View {
        val name = Field(ctx, "Stack name", "app")
        val text = EditText(ctx).apply {
            setTextColor(Th.text)
            setHintTextColor(Th.sub)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = android.graphics.Typeface.MONOSPACE
            background = shape(Th.card, ctx.dp(12).toFloat(), Th.line, ctx.dp(1))
            pad(14, 12, 14, 12)
            gravity = Gravity.TOP
            minLines = 10
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            contentDescription = "Compose text"
            ctx.clipboard().takeIf { it.contains("services:") }?.let { setText(it) }
        }
        val error = errorLabel()
        return ctx.pageWithButton(
            ctx.col(
                topBar("Paste a compose file", "Step 1 of 2"),
                name.view,
                ctx.label("Compose file", 13f, Th.sub, bold = true).lay(t = 14, b = 6),
                text.lay(MATCH, WRAP),
                ctx.button("Paste from clipboard", R.drawable.ic_paste) {
                    val s = ctx.clipboard()
                    if (s.isBlank()) ctx.toast("The clipboard is empty.") else text.setText(s)
                }.lay(MATCH, 48, t = 10),
            ),
            ctx.col(error.lay(MATCH, WRAP, b = 10), ctx.button("Continue", R.drawable.ic_chevron, primary = true) {
                val app = Compose.stackName(name.value)
                val body = text.text.toString()
                val taken = App.snap?.stacks?.any { it.name.equals(app, true) } == true
                val why = when {
                    app.isEmpty() -> "Enter a stack name: letters, digits and dashes."
                    taken -> "A stack named $app already exists. Choose another name."
                    !body.contains("services") -> "Paste a compose file. It has a line that says services:"
                    else -> null
                }
                error.say(why)
                if (why == null) act.go(FillScreen(act, ComposeFile(app, "", body, null), null))
            }.lay(MATCH, 48)),
        )
    }
}

/** Step 2: the variables, prefilled from the .env file that sits next to the compose file. */
class FillScreen(act: MainActivity, private val file: ComposeFile, private val repo: Repo?) : Screen(act) {
    private val name = Compose.stackName(file.app)
    private var vars = file.vars
    private var allShown = false
    private lateinit var body: LinearLayout

    private val missing get() = vars.filter { it.needed && it.value.isEmpty() }

    override fun build(): View {
        body = ctx.col()
        fill()
        return ctx.pageWithButton(
            ctx.col(topBar(file.app, "Step 2 of 2 · variables"), body),
            ctx.row(ctx.button("Deploy ${file.app}", R.drawable.ic_up, primary = true) { ask() }.lay(0, 48, 1f)),
        )
    }

    private fun fill() {
        body.removeAllViews()
        val set = vars.filter { it.value.isNotEmpty() }
        val left = missing
        val optional = vars.filter { !it.needed && it.value.isEmpty() }
        val fromFile = file.vars.count { it.fromFile }

        val state = listOfNotNull(
            if (left.isEmpty()) "Nothing more is needed." else "${left.size} still needed.",
            if (optional.isEmpty()) null else "${optional.size} optional.",
        ).joinToString(" ")
        val title = when {
            vars.isEmpty() -> "No variables needed"
            file.env != null && fromFile == 0 -> "No values in ${file.envName}"
            file.env != null -> "Filled $fromFile from ${file.envName}"
            repo != null -> "No ${file.envName} in the repo"
            else -> "${vars.size} variable${if (vars.size == 1) "" else "s"}"
        }
        val help = when {
            vars.isEmpty() && file.env != null -> "The compose file does not use ${file.envName}."
            vars.isEmpty() -> "Ready to deploy."
            else -> state
        }
        val good = left.isEmpty() || fromFile > 0
        body.addView(ctx.row(
            ctx.icon(if (good) R.drawable.ic_check else R.drawable.ic_logs, if (good) Th.ok else Th.sub, 20).lay(20, 20, r = 12),
            ctx.col(ctx.label(title, 15f, Th.text, bold = true), ctx.label(help, 13f, Th.sub).lay(t = 2)).lay(0, WRAP, 1f),
        ).apply {
            background = shape(if (good) Th.okBg else Th.soft, ctx.dp(16).toFloat())
            pad(14, 12, 14, 12)
        }.lay(MATCH, WRAP, b = 10))
        if (vars.isEmpty()) return

        body.addView(ctx.button("Import .env", R.drawable.ic_download) { askImport() }.lay(MATCH, 48, b = 16))
        if (left.isNotEmpty()) {
            body.addView(ctx.heading("Needed"))
            body.addView(ctx.card(*left.map { row(it) }.toTypedArray()).apply {
                background = shape(Th.card, ctx.dp(16).toFloat(), Th.amber, ctx.dp(2))
            }.lay(MATCH, WRAP, b = 16))
        }
        if (set.isNotEmpty()) {
            body.addView(ctx.heading(if (set.all { it.fromFile }) "Prefilled" else "Filled"))
            body.addView(ctx.card(*set.map { row(it) }.toTypedArray()).lay(MATCH, WRAP, b = 12))
        }
        if (optional.isNotEmpty() && !allShown) {
            body.addView(ctx.label("Show ${optional.size} optional, not set", 14f, Th.sub, bold = true).apply {
                gravity = Gravity.CENTER
                background = shape(0, ctx.dp(16).toFloat()).apply { setStroke(ctx.dp(1), Th.sub, ctx.dp(4).toFloat(), ctx.dp(3).toFloat()) }
                tap(16) {
                    allShown = true
                    fill()
                }
            }.lay(MATCH, 48))
        } else if (optional.isNotEmpty()) {
            body.addView(ctx.heading("Optional"))
            body.addView(ctx.card(*optional.map { row(it) }.toTypedArray()))
        }
    }

    private fun row(v: Var): View {
        val short = v.hint.substringBefore(". ").trimEnd('.')
        val sub = when {
            v.value.isNotEmpty() -> if (Rules.secret(v.name)) "••••••••••" else v.value
            v.default.isNotEmpty() -> "Not set. Uses " + if (Rules.secret(v.name)) "the one in the compose file" else v.default
            short.isNotEmpty() -> "Not set. $short"
            v.random -> "Not set. Any random value"
            else -> "Not set"
        }
        return ctx.listRow(v.name, sub, mono = true) { edit(v) }
    }

    private fun set(name: String, value: String) {
        vars = vars.map { if (it.name == name) it.copy(value = value, fromFile = it.fromFile && it.value == value) else it }
        fill()
    }

    private fun edit(v: Var) {
        val sheet = Sheet(ctx, v.name)
        val secret = Rules.secret(v.name)
        val source = if (file.env != null) "From ${file.envName}: " else ""
        val hint = v.hint.ifEmpty { if (v.random) "Any random value works." else "" }
        if (hint.isNotEmpty()) sheet.add(ctx.label(if (v.hint.isEmpty()) hint else source + hint, 14f, Th.sub).apply { maxLines = 5 }.lay(MATCH, WRAP, b = 14))

        val input = Field(ctx, "Value", if (secret) "" else v.default, password = secret).input
        input.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        (input.parent as LinearLayout).removeView(input)
        input.setText(v.value)
        val next = missing.firstOrNull { it.name != v.name }
        input.imeOptions = if (next != null) EditorInfo.IME_ACTION_NEXT else EditorInfo.IME_ACTION_DONE
        fun save(then: Var?) {
            set(v.name, input.text.toString().trim())
            sheet.close()
            if (then != null) edit(then)
        }
        input.setOnEditorActionListener { _, _, _ -> save(next); true }
        var open = false
        fun show() {
            open = true
            input.transformationMethod = null
            input.setSelection(input.text.length)
        }
        sheet.add(ctx.row(
            input.lay(0, 50, 1f),
            if (!secret) null else ctx.roundButton(R.drawable.ic_eye, "Show or hide") {
                if (open) {
                    open = false
                    input.transformationMethod = android.text.method.PasswordTransformationMethod.getInstance()
                    input.setSelection(input.text.length)
                } else show()
            }.lay(44, 44, l = 8),
        ).lay(MATCH, WRAP, b = 10))
        sheet.add(ctx.button("Paste from clipboard", R.drawable.ic_paste) {
            val s = ctx.clipboard().trim()
            if (s.isEmpty()) ctx.toast("The clipboard is empty.") else input.setText(s)
        }.lay(MATCH, 48, b = 10))
        if (v.random) sheet.add(ctx.button("Generate", R.drawable.ic_restart) {
            input.setText(Compose.generate())
            show()
        }.lay(MATCH, 48, b = 10))
        // The same variable in another stack usually has the same value, such as a mail password.
        val other = App.snap?.stacks?.firstOrNull { s -> s.env.any { it.name == v.name && it.value.isNotEmpty() } }
        if (other != null) sheet.add(actionRow(R.drawable.ic_copy, "Use the one from ${other.name}", "Same variable name, already set there") {
            input.setText(other.env.first { it.name == v.name }.value)
        }.lay(MATCH, WRAP, b = 10))
        sheet.add(ctx.row(
            ctx.button("Save", R.drawable.ic_check, primary = next == null) { save(null) }.lay(0, 48, 1f, r = if (next == null) 0 else 10),
            if (next == null) null else ctx.button("Save, next", R.drawable.ic_chevron, primary = true) { save(next) }.lay(0, 48, 1f),
        ))
        sheet.show()
        input.requestFocus()
    }

    private fun take(values: List<EnvVar>) {
        val (filled, n) = Compose.fill(vars, values)
        vars = filled.mapIndexed { i, v -> v.copy(fromFile = v.fromFile && v.value == vars[i].value) }
        fill()
        ctx.toast(if (n == 0) "No matching names there." else "Filled $n")
    }

    private fun askImport() {
        val sheet = Sheet(ctx, "Import .env")
        sheet.add(ctx.label("Fills variables with matching names.", 14f, Th.sub).lay(MATCH, WRAP, b = 8))
        fun parsed(s: String) = Compose.env(s).map { EnvVar(it.name, it.value) }
        sheet.add(actionRow(R.drawable.ic_logs, "Device", "Pick a .env file") {
            sheet.close()
            act.pickText { s -> if (s == null) ctx.toast("That file could not be read.") else take(parsed(s)) }
        })
        sheet.add(actionRow(R.drawable.ic_paste, "Clipboard", "Copied KEY=value lines") {
            sheet.close()
            take(parsed(ctx.clipboard()))
        })
        val names = vars.map { it.name }.toSet()
        val others = App.snap?.stacks?.filter { s -> s.env.any { it.name in names && it.value.isNotEmpty() } } ?: emptyList()
        if (others.isNotEmpty()) sheet.add(actionRow(R.drawable.ic_layers, "Another stack", "Values it already uses") {
            sheet.close()
            val pick = Sheet(ctx, "Another stack")
            val list = ctx.card(*others.map { s ->
                val n = s.env.count { it.name in names && it.value.isNotEmpty() }
                ctx.listRow(s.name, "$n matching") {
                    pick.close()
                    take(s.env)
                }
            }.toTypedArray())
            pick.add(ScrollView(ctx).apply { addView(list) }.lay(MATCH, if (others.size > 5) 330 else WRAP))
            pick.show()
        })
        sheet.show()
    }

    private fun ask() {
        val left = missing
        val text = when {
            left.isEmpty() -> "Portainer downloads the images and starts it."
            else -> "Not set: ${left.joinToString(", ") { it.name }}. ${file.app} may not work without ${if (left.size == 1) "it" else "them"}."
        }
        if (left.isEmpty() && vars.isNotEmpty()) deploy()
        else confirm("Deploy ${file.app}?", text, "Deploy", R.drawable.ic_up) { deploy() }
    }

    private fun deploy() {
        val send = Compose.toSend(vars)
        val env = App.vault.envId
        val with = if (send.isEmpty()) "" else " with ${send.size} variable${if (send.size == 1) "" else "s"}"
        val what = if (repo == null) "Pasted compose file" else file.path.substringAfterLast('/')
        act.go(DeployScreen(act, DeployJob(name, true, what + with) { api ->
            if (repo == null) api.deployText(env, name, file.text, send) else api.deployFromRepo(env, name, repo, file.path, send)
        }))
    }
}
