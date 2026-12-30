package io.github.therepos.stacks

import android.view.View
import android.widget.LinearLayout

/** The update in progress, shared so it can be left and opened again. Touched on the main thread only. */
object Updates {
    /** The last answer to "is there a newer Portainer", and when it came. */
    var check: UpdateCheck? = null
    private var checkedAt = 0L
    var state: UpdateState? = null
        private set
    /** The page that is showing, to redraw. */
    var watcher: (() -> Unit)? = null

    val stale get() = System.currentTimeMillis() - checkedAt > 10 * 60_000
    val running get() = state?.over == false

    fun found(c: UpdateCheck) {
        check = c
        checkedAt = System.currentTimeMillis()
    }

    fun forget() {
        check = null
        if (!running) state = null
    }

    fun start(resume: Boolean) {
        val api = App.api ?: return
        if (running) return
        val env = App.vault.envId
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        fun show(s: UpdateState) {
            state = s
            watcher?.invoke()
        }
        show(UpdateState(if (resume) UpdateState.Phase.AWAY else UpdateState.Phase.DOWNLOADING))
        Bg.run({ Updater(api, env).run(resume) { s -> main.post { if (running) show(s) } } }) { r ->
            val end = r.getOrNull() ?: UpdateState(UpdateState.Phase.UNCHANGED, why = r.exceptionOrNull()?.plain() ?: "")
            check = null
            if (end.version.isNotEmpty()) App.vault.version = end.version
            // Count the stacks again, to show that Portainer came back with everything.
            Bg.run({ App.load() }) { show(end) }
        }
    }
}

/** The row in Settings that says whether there is a newer Portainer. */
fun Screen.updateRow(): View {
    if (Updates.running) return ctx.listRow("Updating Portainer", "In progress") { act.go(UpdateScreen(act)) }
    val c = Updates.check ?: return ctx.listRow("Updates", "Checking…", chevron = false)
    val now = if (c.current.isEmpty()) "" else "${c.current} now"
    return when (c.kind) {
        UpdateCheck.Kind.AVAILABLE -> ctx.listRow("Update available", if (c.latest.isEmpty()) "$now · a newer one is out" else "$now · ${c.latest} is out", note = "●", noteColor = Th.amber) { askUpdate(c) }
        UpdateCheck.Kind.RUNNING -> ctx.listRow("Updating Portainer", "In progress") {
            Updates.start(resume = true)
            act.go(UpdateScreen(act))
        }
        UpdateCheck.Kind.CURRENT -> ctx.listRow("Up to date", "Portainer ${c.current}", chevron = false)
        UpdateCheck.Kind.NO -> ctx.listRow("Updates", null, chevron = false).apply {
            // The reason can be long: let it wrap.
            val words = getChildAt(0) as LinearLayout
            words.addView(ctx.label(c.why, 13f, Th.sub).lay(t = 2))
            contentDescription = "Updates, ${c.why}"
        }
    }
}

private fun Screen.askUpdate(c: UpdateCheck) {
    val sheet = Sheet(ctx, "Update Portainer?")
    val what = if (c.latest.isEmpty()) "the newest version" else c.latest
    sheet.add(ctx.label("Downloads $what and starts Portainer again with the same settings. It does not answer for about a minute. Stacks keep running.", 15f, Th.sub).lay(MATCH, WRAP, b = 14))
    sheet.add(ctx.note("Copy made first", "Portainer's data is copied before the update. If the new version does not start, the old one comes back by itself.").lay(MATCH, WRAP, b = 18))
    sheet.add(ctx.row(
        ctx.button("Cancel") { sheet.close() }.lay(0, 48, 1f, r = 10),
        ctx.button("Update", R.drawable.ic_download, primary = true) {
            sheet.close()
            Updates.start(resume = false)
            act.go(UpdateScreen(act))
        }.lay(0, 48, 1f),
    ))
    sheet.show()
}

/** Shows an update step by step: only what the app or the helper on the server has really seen. */
class UpdateScreen(act: MainActivity) : Screen(act) {
    private lateinit var box: LinearLayout

    override fun build(): View {
        box = ctx.col()
        return ctx.page(box)
    }

    override fun shown() {
        Updates.watcher = { if (alive) fill() }
        fill()
    }

    override fun hidden() {
        Updates.watcher = null
    }

    private fun fill() {
        val s = Updates.state ?: return
        box.removeAllViews()
        box.addView(topBar())
        val (title, sub) = when (s.phase) {
            UpdateState.Phase.DOWNLOADING -> "Updating Portainer" to "Keep the app open until the download is done."
            UpdateState.Phase.AWAY -> "Updating Portainer" to "Safe to leave this screen. It carries on by itself."
            UpdateState.Phase.DONE -> "Updated" to "Portainer ${s.version} is running."
            UpdateState.Phase.BACK -> "Update did not finish" to "Portainer is back on ${s.version}. Stacks kept running."
            UpdateState.Phase.UNCHANGED -> "Update did not finish" to "Portainer was not changed."
            UpdateState.Phase.LOST -> "Portainer is not answering" to "Stacks keep running without it."
        }
        box.addView(ctx.title(title))
        box.addView(ctx.label(sub, 14f, Th.sub).lay(MATCH, WRAP, t = 4, b = 10))

        val downloaded = stepRow(0, "Downloaded", "The newest Portainer")
        val copied = stepRow(0, "Data copied", "Kept until the next update")
        val rows = when (s.phase) {
            UpdateState.Phase.DOWNLOADING -> listOf(
                stepRow(1, "Downloading", "Nothing changes until this is done."),
                stepRow(2, "Start the new version", "After a copy of Portainer's data"),
                stepRow(2, "Check that it answers", "Same address, same sign-in"),
            )
            UpdateState.Phase.AWAY -> listOf(
                downloaded,
                stepRow(1, "Portainer is starting again", "Its data is copied, then the new version starts. Not answering for about a minute."),
                stepRow(2, "Check that it answers", "Same address, same sign-in"),
            )
            UpdateState.Phase.DONE -> listOf(
                downloaded, copied,
                stepRow(0, "Portainer started again", if (s.away > 0) "Away for ${s.away} seconds" else "With the same settings"),
                stepRow(0, "Check that it answers", "Still signed in · ${App.snap?.stacks?.size ?: 0} stacks"),
            )
            UpdateState.Phase.BACK -> listOf(
                downloaded, copied,
                stepRow(3, "The new version did not start", "It did not answer."),
                stepRow(0, "Old version is back", "With the data from before the update"),
            )
            UpdateState.Phase.UNCHANGED -> listOf(stepRow(3, "Stopped before the change", s.why))
            UpdateState.Phase.LOST -> listOf(
                downloaded,
                stepRow(3, "No answer for 12 minutes", "On the server, look at the containers portainer and ${Updater.OLD}. The copied data is in Portainer's data folder, in .stacks-copy."),
            )
        }
        box.addView(ctx.card(*rows.toTypedArray()).apply { pad(14, 0, 14, 0) })

        if (s.log.isNotEmpty()) {
            box.addView(ctx.col(
                ctx.label("WHAT PORTAINER SAID", 11.5f, Th.sub, bold = true).apply { letterSpacing = 0.07f },
                ctx.label(s.log, 13f, Th.bad, mono = true).apply { setTextIsSelectable(true) }.lay(MATCH, WRAP, t = 6),
            ).apply {
                background = shape(Th.card, ctx.dp(16).toFloat(), Th.line, ctx.dp(1))
                pad(14, 12, 14, 12)
            }.lay(MATCH, WRAP, t = 14))
        }
        if (s.phase == UpdateState.Phase.BACK) box.addView(ctx.label("Nothing was lost. Try again later, or when a newer version is out.", 14f, Th.sub).pad(2, 14, 2, 0))
        val failed = s.phase == UpdateState.Phase.BACK || s.phase == UpdateState.Phase.UNCHANGED
        if (failed) box.addView(ctx.row(
            ctx.button("Try again", R.drawable.ic_restart, primary = true) { Updates.start(resume = false) }.lay(0, 48, 1f, r = 10),
            ctx.button("Copy error", R.drawable.ic_copy) { copy("Error", listOf(s.why, s.log).filter { it.isNotEmpty() }.joinToString("\n")) }.lay(0, 48, 1f),
        ).lay(MATCH, WRAP, t = 18))
        else box.addView(ctx.button("Back to settings", R.drawable.ic_box) { act.back() }.lay(MATCH, 48, t = 18))
    }
}
