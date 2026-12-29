package io.github.therepos.stacks

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

private fun Screen.copy(what: String, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(what, text))
    ctx.toast("$what copied")
}

/** A row in a sheet: round icon, title, one line of help. */
fun Screen.actionRow(iconRes: Int, title: String, help: String, onTap: () -> Unit): View = ctx.row(
    FrameLayout(ctx).apply {
        background = shape(Th.chip, ctx.dp(20).toFloat())
        addView(ctx.icon(iconRes, Th.text, 18), FrameLayout.LayoutParams(ctx.dp(18), ctx.dp(18), Gravity.CENTER))
    }.lay(40, 40, r = 14),
    ctx.col(ctx.label(title, 16f, Th.text, bold = true), ctx.label(help, 13f, Th.sub).lay(t = 2)).lay(0, WRAP, 1f),
).apply {
    minimumHeight = ctx.dp(60)
    contentDescription = title
    tap(12, onTap)
}

/** Asks before doing something, in a sheet with Cancel and one filled button. */
fun Screen.confirm(title: String, text: String, action: String, iconRes: Int, onYes: () -> Unit) {
    val sheet = Sheet(ctx, title)
    sheet.add(ctx.label(text, 15f, Th.sub).lay(MATCH, WRAP, b = 18))
    sheet.add(ctx.row(
        ctx.button("Cancel") { sheet.close() }.lay(0, 48, 1f, r = 10),
        ctx.button(action, iconRes, primary = true) {
            sheet.close()
            onYes()
        }.lay(0, 48, 1f),
    ))
    sheet.show()
}

/** Runs one action with a "working" sheet, then says how it went and calls `after`. */
private fun Screen.perform(working: String, done: String, work: () -> Unit, after: () -> Unit) {
    val sheet = Sheet(ctx, working)
    sheet.add(ctx.row(
        ProgressBar(ctx).lay(28, 28, r = 12),
        ctx.label("Takes a few seconds. Carries on if closed.", 14f, Th.sub).lay(0, WRAP, 1f),
    ))
    sheet.show()
    Bg.run(work) { r ->
        sheet.close()
        act.toast(r.exceptionOrNull()?.plain() ?: done)
        // Refresh the shared list even if this page has gone, then tell the page if it is still up.
        Bg.run({ App.load() }) { if (alive) after() }
    }
}

private fun restartAll(stack: Stack, containers: List<Container>) {
    val api = App.api ?: throw ApiError(401, "Not signed in.")
    containers.forEach { api.containerDo(stack.endpointId, it.id, "restart") }
}

fun Screen.askRestart(stack: Stack, after: () -> Unit) {
    val mine = App.snap?.of(stack) ?: emptyList()
    val n = mine.size
    confirm("Restart ${stack.name}?", "Its $n container${if (n == 1) "" else "s"} will be unavailable for a few seconds. Nothing is downloaded or changed.", "Restart", R.drawable.ic_restart) {
        perform("Restarting ${stack.name}", "${stack.name} restarted", { restartAll(stack, mine) }, after)
    }
}

fun Screen.askRedeploy(stack: Stack) {
    var pull = true
    var prune = false
    val sheet = Sheet(ctx, "Redeploy ${stack.name}")
    sheet.add(ctx.toggleRow("Pull newest images", "Downloads newer versions first", pull) { pull = it })
    sheet.add(ctx.toggleRow("Prune", "Removes containers no longer in the compose file. Volumes and folders stay.", prune) { prune = it })
    val source = if (stack.git != null) "Uses the latest ${stack.git.path} from ${Rules.repoName(stack.git.url)}." else "Uses the compose file saved in Portainer."
    sheet.add(ctx.listRow("View compose file", "The version Portainer holds now") {
        sheet.close()
        act.go(ComposeScreen(act, stack))
    })
    sheet.add(ctx.label("$source Variables stay unchanged.", 14f, Th.sub).lay(MATCH, WRAP, t = 10, b = 18))
    sheet.add(ctx.row(
        ctx.button("Cancel") { sheet.close() }.lay(0, 48, 1f, r = 10),
        ctx.button("Redeploy", R.drawable.ic_up, primary = true) {
            sheet.close()
            act.go(DeployScreen(act, redeployJob(stack, pull, prune)))
        }.lay(0, 48, 1f),
    ))
    sheet.show()
}

fun Screen.askStop(stack: Stack, after: () -> Unit) {
    confirm("Stop ${stack.name}?", "Its containers stay off until the stack is started again.", "Stop", R.drawable.ic_stop) {
        perform("Stopping ${stack.name}", "${stack.name} stopped", { App.api?.stackDo(stack, "stop") }, after)
    }
}

fun Screen.startStack(stack: Stack, after: () -> Unit) {
    perform("Starting ${stack.name}", "${stack.name} started", { App.api?.stackDo(stack, "start") }, after)
}

/** Three buttons share one row on the stack page, so each gives up some padding. */
private fun LinearLayout.compact() = apply {
    pad(8, 0, 8, 0)
    (getChildAt(childCount - 1) as? android.widget.TextView)?.apply { textSize = 14f; maxLines = 1 }
}

/** Press and hold a stack on the list. */
fun quickActions(screen: Screen, stack: Stack, after: () -> Unit) = with(screen) {
    val mine = App.snap?.of(stack) ?: emptyList()
    val running = mine.count { it.state == "running" }
    val sheet = Sheet(ctx, stack.name)
    sheet.add(ctx.label("${mine.size} container${if (mine.size == 1) "" else "s"}, $running running", 14f, Th.sub).lay(MATCH, WRAP, b = 6))
    sheet.add(actionRow(R.drawable.ic_restart, "Restart", "About 10 seconds") {
        sheet.close()
        askRestart(stack, after)
    })
    if (stack.managed) {
        sheet.add(actionRow(R.drawable.ic_up, "Redeploy", "Newest images and compose file") {
            sheet.close()
            askRedeploy(stack)
        })
        if (stack.active && running > 0) sheet.add(actionRow(R.drawable.ic_stop, "Stop", "Stays off until started") {
            sheet.close()
            askStop(stack, after)
        }) else sheet.add(actionRow(R.drawable.ic_play, "Start", "Brings its containers back up") {
            sheet.close()
            startStack(stack, after)
        })
    }
    sheet.show()
}

class StackScreen(act: MainActivity, private val name: String) : Screen(act) {
    private lateinit var box: LinearLayout

    override fun build(): View {
        box = ctx.col()
        return ctx.page(box)
    }

    override fun shown() {
        fill()
        load({ App.load() }) { fill() }
    }

    private fun fill() {
        box.removeAllViews()
        val snap = App.snap
        val stack = snap?.stacks?.firstOrNull { it.name == name }
        if (snap == null || stack == null) {
            box.addView(topBar())
            box.addView(ctx.title(name))
            box.addView(ctx.label("This stack is no longer on the server.", 15f, Th.sub).lay(t = 8))
            return
        }
        val mine = snap.of(stack)
        val sum = Rules.summary(stack, mine)
        val running = mine.count { it.state == "running" }
        val more = ctx.roundButton(R.drawable.ic_more, "More actions") { quickActions(this, stack) { fill() } }
        box.addView(topBar(null, null, more))
        box.addView(ctx.title(stack.name))
        val status = if (sum.tone == Tone.OFF) sum.text else "$running of ${mine.size} running"
        val deployed = Rules.day(stack.updated).let { if (it.isEmpty()) "" else " · last deployed $it" }
        box.addView(ctx.row(
            ctx.label(status, 14f, Th.tone(sum.tone), bold = true),
            ctx.label(deployed, 14f, Th.sub),
        ).lay(MATCH, WRAP, t = 4, b = 16))

        box.addView(ctx.row(
            if (stack.managed) ctx.button("Redeploy", R.drawable.ic_up, primary = true) { askRedeploy(stack) }.compact().lay(0, 48, 1f, r = 8) else null,
            ctx.button("Restart", R.drawable.ic_restart, primary = !stack.managed) { askRestart(stack) { fill() } }.also { if (stack.managed) it.compact() }.lay(0, 48, 1f),
            if (!stack.managed) null
            else if (stack.active && running > 0) ctx.button("Stop", R.drawable.ic_stop) { askStop(stack) { fill() } }.compact().lay(0, 48, 1f, l = 8)
            else ctx.button("Start", R.drawable.ic_play) { startStack(stack) { fill() } }.compact().lay(0, 48, 1f, l = 8),
        ).lay(MATCH, WRAP, b = 22))

        box.addView(ctx.heading("Containers"))
        if (mine.isEmpty()) {
            box.addView(ctx.label("None right now.", 15f, Th.sub).pad(6, 0, 6, 16))
        } else {
            box.addView(ctx.card(*mine.map { c ->
                val w = Rules.stateWord(c)
                ctx.listRow(c.name, c.status, note = w.text, noteColor = Th.tone(w.tone)) { act.go(ContainerScreen(act, c.id)) }
            }.toTypedArray()).lay(MATCH, WRAP, b = 20))
        }

        if (stack.managed) {
            box.addView(ctx.heading("Setup"))
            val file = if (stack.git != null) "${stack.git.path} in ${Rules.repoName(stack.git.url)}" else "Saved in Portainer"
            box.addView(ctx.card(
                ctx.listRow("Variables", if (stack.env.isEmpty()) "None" else "${stack.env.size} set") { act.go(VariablesScreen(act, stack)) },
                ctx.listRow("Compose file", file) { act.go(ComposeScreen(act, stack)) },
            ))
        } else {
            box.addView(ctx.label("This stack was not made in Portainer, so it can be restarted here but not redeployed.", 13f, Th.sub).pad(6, 0, 6, 0))
        }
    }
}

class ContainerScreen(act: MainActivity, private val id: String) : Screen(act) {
    private lateinit var box: LinearLayout
    private var details: org.json.JSONObject? = null
    private var stats: org.json.JSONObject? = null

    override fun build(): View {
        box = ctx.col()
        return ctx.page(box)
    }

    override fun shown() {
        fill()
        reload()
    }

    private fun reload() {
        val api = App.api ?: return
        val env = App.vault.envId
        load({ App.load() }) { fill() }
        load({ api.inspect(env, id) }) { r ->
            details = r.getOrNull()
            fill()
        }
        load({ api.stats(env, id) }) { r ->
            stats = r.getOrNull()
            fill()
        }
    }

    private fun doIt(c: Container, action: String, working: String, done: String) =
        perform(working, done, { App.api?.containerDo(App.vault.envId, c.id, action) }) {
            fill()
            reload()
        }

    private fun stat(name: String, value: String, note: String, share: Double): View = ctx.col(
        ctx.label(name.uppercase(), 11.5f, Th.sub, bold = true).apply { letterSpacing = 0.07f },
        ctx.label(value, 24f, Th.text, bold = true).lay(t = 4),
        ctx.label(note, 13f, Th.sub).lay(t = 2),
        FrameLayout(ctx).apply {
            background = shape(Th.line, ctx.dp(2).toFloat())
            addView(View(ctx).apply { background = shape(Th.amber, ctx.dp(2).toFloat()) },
                FrameLayout.LayoutParams((ctx.dp(120) * share.coerceIn(0.02, 1.0)).toInt(), MATCH))
        }.lay(120, 4, t = 10),
    ).apply {
        background = shape(Th.soft, ctx.dp(16).toFloat())
        pad(16, 13, 16, 13)
    }

    private fun fact(iconRes: Int, title: String, help: String): View = ctx.row(
        ctx.icon(iconRes, Th.sub, 18).lay(18, 18, r = 12),
        ctx.col(ctx.label(title, 15f), ctx.label(help, 14f, Th.sub).lay(t = 2)).lay(0, WRAP, 1f),
    ).apply { pad(0, 13, 0, 13) }

    private fun fill() {
        box.removeAllViews()
        val c = App.snap?.containers?.firstOrNull { it.id == id }
        if (c == null) {
            box.addView(topBar())
            box.addView(ctx.label("This container is no longer on the server.", 15f, Th.sub))
            return
        }
        val up = c.state == "running"
        val more = ctx.roundButton(R.drawable.ic_more, "More actions") {
            val sheet = Sheet(ctx, c.name)
            if (up) sheet.add(actionRow(R.drawable.ic_stop, "Stop", "Stays off until started") {
                sheet.close()
                confirm("Stop ${c.name}?", "Stays off until started again.", "Stop", R.drawable.ic_stop) { doIt(c, "stop", "Stopping ${c.name}", "${c.name} stopped") }
            }) else sheet.add(actionRow(R.drawable.ic_play, "Start", "Brings it back up") {
                sheet.close()
                doIt(c, "start", "Starting ${c.name}", "${c.name} started")
            })
            sheet.add(actionRow(R.drawable.ic_copy, "Copy name", c.name) {
                sheet.close()
                copy("Name", c.name)
            })
            sheet.show()
        }
        box.addView(topBar(null, null, more))
        c.project?.let { box.addView(ctx.label(it.uppercase(), 12f, Th.sub, bold = true).apply { letterSpacing = 0.08f }) }
        box.addView(ctx.title(c.name).lay(t = 2))
        val w = Rules.stateWord(c)
        box.addView(ctx.row(
            ctx.label(w.text, 14f, Th.tone(w.tone), bold = true),
            ctx.label(" · " + c.status, 14f, Th.sub).oneLine(),
        ).lay(MATCH, WRAP, t = 4, b = 16))
        Rules.problem(c)?.let { p ->
            box.addView(ctx.label(p.title + ". " + p.text, 14f, Th.bad).apply {
                background = shape(Th.badBg, ctx.dp(12).toFloat())
                pad(14, 10, 14, 10)
            }.lay(MATCH, WRAP, b = 16))
        }

        val s = stats
        if (up && s != null) {
            val cpu = Rules.cpuPercent(s)
            val mem = Rules.memory(s)
            val cores = s.optJSONObject("cpu_stats")?.optInt("online_cpus", 1) ?: 1
            box.addView(ctx.row(
                stat("Processor", if (cpu == null) "–" else String.format(java.util.Locale.US, "%.0f%%", cpu), "of $cores core${if (cores == 1) "" else "s"}", (cpu ?: 0.0) / (cores * 100.0)).lay(0, WRAP, 1f, r = 10),
                stat("Memory", if (mem == null) "–" else Rules.bytes(mem.first), if (mem == null || mem.second <= 0) "" else "of ${Rules.bytes(mem.second)}", if (mem == null || mem.second <= 0) 0.0 else mem.first.toDouble() / mem.second).lay(0, WRAP, 1f),
            ).lay(MATCH, WRAP, b = 16))
        }

        box.addView(ctx.row(
            (if (up) ctx.button("Restart", R.drawable.ic_restart, primary = true) {
                confirm("Restart ${c.name}?", "Unavailable for a few seconds. Data is kept.", "Restart", R.drawable.ic_restart) { doIt(c, "restart", "Restarting ${c.name}", "${c.name} restarted") }
            } else ctx.button("Start", R.drawable.ic_play, primary = true) { doIt(c, "start", "Starting ${c.name}", "${c.name} started") }).lay(0, 48, 1f, r = 10),
            ctx.button("Logs", R.drawable.ic_logs) { act.go(LogsScreen(act, c.id)) }.lay(0, 48, 1f),
        ).lay(MATCH, WRAP, b = 12))

        val facts = ArrayList<View>()
        val d = details
        if (d != null) {
            val policy = d.optJSONObject("HostConfig")?.optJSONObject("RestartPolicy")?.optString("Name") ?: ""
            val restarts = d.optInt("RestartCount")
            facts += fact(R.drawable.ic_restart, when (policy) {
                "always", "unless-stopped" -> "Restarts by itself if it fails"
                "on-failure" -> "Restarts by itself after an error"
                else -> "Does not restart by itself"
            }, if (restarts > 0) "Restarted $restarts time${if (restarts == 1) "" else "s"} so far" else "No restarts so far")
            val mounts = d.optJSONArray("Mounts")
            if (mounts != null && mounts.length() > 0) {
                val where = (0 until mounts.length()).map { mounts.getJSONObject(it).optString("Destination") }
                facts += fact(R.drawable.ic_disk, "${where.size} folder${if (where.size == 1) "" else "s"}", where.joinToString(", "))
            }
        }
        if (c.ports.isNotEmpty()) facts += fact(R.drawable.ic_globe, (if (c.ports.size == 1) "Port " else "Ports ") + c.ports.joinToString(", "), "Open on the server")
        facts += fact(R.drawable.ic_box, c.image, "Image")
        box.addView(ctx.card(*facts.toTypedArray()).apply { pad(14, 0, 14, 0) })
    }
}

class LogsScreen(act: MainActivity, private val id: String) : Screen(act) {
    private var lines: List<LogLine> = emptyList()
    private var onlyErrors = false
    private var failure: String? = null
    private var timer: Runnable? = null
    private lateinit var text: TextView
    private lateinit var seg: LinearLayout
    private lateinit var scroll: ScrollView

    private val container get() = App.snap?.containers?.firstOrNull { it.id == id }

    override fun build(): View {
        text = ctx.label("Loading…", 12.5f, Th.text, mono = true).apply {
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.35f)
        }
        seg = ctx.row().apply { background = shape(Th.soft, ctx.dp(24).toFloat()); pad(4, 4, 4, 4) }
        scroll = ScrollView(ctx).apply {
            background = shape(Th.card, ctx.dp(16).toFloat(), Th.line, ctx.dp(1))
            addView(text.pad(12, 10, 12, 10), FrameLayout.LayoutParams(MATCH, WRAP))
        }
        val copyAll = ctx.roundButton(R.drawable.ic_copy, "Copy logs") {
            copy("Logs", lines.joinToString("\n") { (if (it.time.isEmpty()) "" else it.time + " ") + it.text })
        }
        return ctx.col(
            topBar("Logs", container?.name, copyAll),
            seg.lay(MATCH, WRAP, b = 12),
            scroll.lay(MATCH, 0, 1f),
        ).pad(16, 14, 16, 16)
    }

    override fun shown() {
        paint()
        refresh(true)
    }

    override fun hidden() {
        Bg.cancel(timer)
        timer = null
    }

    private fun refresh(first: Boolean = false) {
        val api = App.api ?: return
        Bg.cancel(timer)
        load({ Rules.logLines(api.logs(App.vault.envId, id)) }) { r ->
            val atEnd = first || !scroll.canScrollVertically(1)
            failure = r.exceptionOrNull()?.plain()
            r.getOrNull()?.let { lines = it }
            paint()
            if (atEnd) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
            timer = Bg.later(4_000) { refresh() }
        }
    }

    private fun paint() {
        val errors = lines.count { it.error }
        seg.removeAllViews()
        listOf("Everything" to false, "Errors · $errors" to true).forEach { (name, value) ->
            val on = onlyErrors == value
            seg.addView(ctx.label(name, 14f, if (on) Th.text else Th.sub, bold = true).apply {
                gravity = Gravity.CENTER
                if (on) background = shape(Th.card, ctx.dp(20).toFloat(), Th.line, ctx.dp(1))
                isSelected = on
                tap(20) {
                    onlyErrors = value
                    paint()
                }
            }.lay(0, 40, 1f))
        }
        val shown = if (onlyErrors) lines.filter { it.error } else lines
        val out = SpannableStringBuilder()
        failure?.let { out.append("Not updating: $it\n", ForegroundColorSpan(Th.bad), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        if (shown.isEmpty() && failure == null) out.append(if (lines.isEmpty()) "No log lines yet." else "No lines that look like errors.")
        shown.forEach { l ->
            val start = out.length
            if (l.time.isNotEmpty()) out.append(l.time + "  ", ForegroundColorSpan(if (l.error) Th.bad else Th.sub), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.append(l.text)
            out.append("\n")
            if (l.error) {
                out.setSpan(ForegroundColorSpan(Th.bad), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                out.setSpan(BackgroundColorSpan(Th.badBg), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        text.text = out
    }
}

/** A stack's variables, to read. Names that look secret stay hidden until tapped. */
class VariablesScreen(act: MainActivity, private val stack: Stack) : Screen(act) {
    private val revealed = HashSet<String>()
    private lateinit var box: LinearLayout

    override fun build(): View {
        box = ctx.col()
        fill()
        return ctx.page(box)
    }

    private fun fill() {
        box.removeAllViews()
        box.addView(topBar("Variables", "${stack.name} · ${stack.env.size} set"))
        if (stack.env.isEmpty()) {
            box.addView(ctx.label("This stack has no variables.", 15f, Th.sub).pad(6, 0, 6, 0))
            return
        }
        box.addView(ctx.card(*stack.env.map { v ->
            val hide = Rules.secret(v.name) && v.name !in revealed
            ctx.listRow(v.name, if (hide) "••••••••••  tap to show" else v.value.ifEmpty { "Empty" }, mono = true, chevron = false) {
                if (Rules.secret(v.name)) {
                    if (!revealed.add(v.name)) revealed.remove(v.name)
                    fill()
                }
            }
        }.toTypedArray()))
        box.addView(ctx.label("Read-only for now. Editing comes in the next version.", 13f, Th.sub).pad(6, 12, 6, 0))
    }
}

class ComposeScreen(act: MainActivity, private val stack: Stack) : Screen(act) {
    private lateinit var text: TextView

    override fun build(): View {
        text = ctx.label("Loading…", 12.5f, Th.text, mono = true).apply {
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.4f)
            typeface = Typeface.MONOSPACE
        }
        val source = if (stack.git != null) "${Rules.repoName(stack.git.url)} · ${stack.git.ref.substringAfterLast('/')}" else "Saved in Portainer"
        val file = stack.git?.path ?: stack.name
        val frame = HorizontalScrollView(ctx).apply {
            background = shape(Th.card, ctx.dp(16).toFloat(), Th.line, ctx.dp(1))
            isHorizontalScrollBarEnabled = false
            addView(text.pad(14, 12, 14, 12))
        }
        return ctx.page(ctx.col(
            topBar("Compose file", file, ctx.roundButton(R.drawable.ic_copy, "Copy file") { copy("Compose file", text.text.toString()) }),
            ctx.label(source, 13f, Th.sub).apply { background = shape(Th.chip, ctx.dp(14).toFloat()); pad(12, 5, 12, 5) }.lay(WRAP, WRAP, b = 12),
            frame.lay(MATCH, WRAP),
            ctx.label("This is the version that is deployed. It is read-only here.", 13f, Th.sub).pad(6, 12, 6, 0),
        ))
    }

    override fun shown() {
        val api = App.api ?: return
        load({ api.stackFile(stack.id) }) { r -> text.text = r.getOrNull() ?: r.exceptionOrNull()?.plain() }
    }
}

/** One deploy to run and watch: a new stack, or an existing one again. */
class DeployJob(val name: String, val isNew: Boolean, val sent: String, val run: (Api) -> Unit)

fun redeployJob(stack: Stack, pull: Boolean, prune: Boolean): DeployJob {
    val sent = listOfNotNull(if (pull) "newest images" else null, if (stack.git != null) "latest compose file" else "saved compose file", if (prune) "prune" else null).joinToString(", ")
    return DeployJob(stack.name, false, sent.replaceFirstChar { it.uppercase() }) { it.redeploy(stack, pull, prune) }
}

/** Deploys and reports only what the app can really see: sent, Portainer done, still up. */
class DeployScreen(act: MainActivity, private val job: DeployJob) : Screen(act) {
    private var step = 1          // 1 Portainer working, 2 watching, 3 finished
    private var error: String? = null
    private var verdict: Summary? = null
    private var started = false
    private lateinit var box: LinearLayout

    override fun build(): View {
        box = ctx.col()
        return ctx.page(box)
    }

    override fun shown() {
        fill()
        if (!started) deploy()
    }

    // The variables page behind a new deploy has done its work, unless the deploy failed.
    override fun onBack(): Boolean {
        if (!job.isNew || error != null) return false
        act.home()
        return true
    }

    private fun deploy() {
        started = true
        step = 1
        error = null
        verdict = null
        fill()
        val api = App.api ?: return
        // Not tied to this page: the deploy and the check carry on if the person leaves.
        Bg.run({ job.run(api) }) { r ->
            error = r.exceptionOrNull()?.plain()
            if (error != null) {
                Bg.run({ App.load() }) { if (alive) fill() }
                if (alive) fill()
                return@run
            }
            step = 2
            if (alive) fill()
            watch(0)
        }
    }

    /** Looks at the containers every 5 seconds for 20 seconds. */
    private fun watch(round: Int) {
        Bg.run({ App.load() }) { r ->
            val snap = r.getOrNull()
            val fresh = snap?.stacks?.firstOrNull { it.name.equals(job.name, true) }
            val sum = if (snap != null && fresh != null) Rules.summary(fresh, snap.of(fresh)) else null
            if (round >= 4) {
                verdict = sum ?: Summary("Could not check", Tone.OFF)
                step = 3
                if (alive) fill()
            } else {
                Bg.later(5_000) { watch(round + 1) }
            }
        }
    }

    private fun stepRow(state: Int, title: String, help: String): View {
        val mark: View = when (state) {
            0 -> FrameLayout(ctx).apply {
                background = shape(Th.okBg, ctx.dp(16).toFloat())
                addView(ctx.icon(R.drawable.ic_check, Th.ok, 18), FrameLayout.LayoutParams(ctx.dp(18), ctx.dp(18), Gravity.CENTER))
            }
            1 -> ProgressBar(ctx)
            3 -> FrameLayout(ctx).apply {
                background = shape(Th.badBg, ctx.dp(16).toFloat())
                addView(ctx.icon(R.drawable.ic_close, Th.bad, 18), FrameLayout.LayoutParams(ctx.dp(18), ctx.dp(18), Gravity.CENTER))
            }
            else -> View(ctx).apply { background = shape(0, ctx.dp(16).toFloat(), Th.line, ctx.dp(2)) }
        }
        return ctx.row(
            mark.lay(32, 32, r = 14),
            ctx.col(
                ctx.label(title, 16f, if (state == 2) Th.sub else Th.text, bold = true),
                if (help.isEmpty()) null else ctx.label(help, 14f, Th.sub).lay(t = 2),
            ).lay(0, WRAP, 1f),
        ).apply { pad(0, 14, 0, 14) }
    }

    private fun fill() {
        box.removeAllViews()
        box.addView(topBar())
        val failed = error != null
        val snap = App.snap
        val now = snap?.stacks?.firstOrNull { it.name.equals(job.name, true) }?.let { Rules.summary(it, snap.of(it)) }
        box.addView(ctx.title(when {
            failed -> if (job.isNew) "Deploy did not finish" else "Redeploy did not finish"
            step == 3 -> if (job.isNew) "Deployed" else "Redeployed"
            else -> if (job.isNew) "Deploying ${job.name}" else "Redeploying ${job.name}"
        }))
        box.addView(ctx.label(when {
            failed && job.isNew && now == null -> "${job.name} was not added to Portainer."
            failed -> "Right now ${job.name} shows: ${now?.text ?: "unknown"}."
            step == 3 -> "Checked for 20 seconds after Portainer finished."
            else -> "Safe to leave this screen. It carries on by itself."
        }, 14f, Th.sub).lay(MATCH, WRAP, t = 4, b = 10))

        box.addView(ctx.card(
            stepRow(0, "Sent to Portainer", job.sent),
            stepRow(if (failed) 3 else if (step == 1) 1 else 0, when { failed -> "Portainer stopped with an error"; step == 1 -> "Portainer is working on it"; else -> "Portainer finished" }, when { failed -> ""; step == 1 -> "Downloading images and recreating containers. Often under a minute."; else -> "It reported no errors." }),
            if (failed) null else stepRow(when (step) { 1 -> 2; 2 -> 1; else -> if (verdict?.tone == Tone.OK) 0 else 3 }, "Check that it stays up", verdict?.text ?: "Watches the containers for 20 seconds"),
        ).apply { pad(14, 0, 14, 0) })

        if (failed) {
            val said = error ?: ""
            box.addView(ctx.col(
                ctx.label("WHAT PORTAINER SAID", 11.5f, Th.sub, bold = true).apply { letterSpacing = 0.07f },
                ctx.label(said, 13f, Th.bad, mono = true).apply { setTextIsSelectable(true) }.lay(MATCH, WRAP, t = 6),
            ).apply {
                background = shape(Th.card, ctx.dp(16).toFloat(), Th.line, ctx.dp(1))
                pad(14, 12, 14, 12)
            }.lay(MATCH, WRAP, t = 14, b = 16))
            box.addView(ctx.row(
                ctx.button("Try again", R.drawable.ic_restart, primary = true) { deploy() }.lay(0, 48, 1f, r = 10),
                ctx.button("Copy error", R.drawable.ic_copy) { copy("Error", said) }.lay(0, 48, 1f),
            ))
        } else {
            box.addView(ctx.button(if (job.isNew) "Back to stacks" else "Back to the stack", R.drawable.ic_layers) { act.back() }.lay(MATCH, 48, t = 18))
        }
    }
}
