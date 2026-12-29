package io.github.therepos.stacks

import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** The three lists behind the bottom bar: stacks, containers and what needs attention. */
class HomeScreen(act: MainActivity) : Screen(act) {
    private var tab = 0
    private var filter = 0
    private var query = ""
    private var failure: String? = null
    private var timer: Runnable? = null

    private lateinit var head: LinearLayout
    private lateinit var search: EditText
    private lateinit var searchBox: LinearLayout
    private lateinit var body: LinearLayout
    private lateinit var nav: LinearLayout

    override fun build(): View {
        head = ctx.row()
        search = EditText(ctx).apply {
            background = null
            setTextColor(Th.text)
            setHintTextColor(Th.sub)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isSingleLine = true
            setPadding(0, 0, 0, 0)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s.toString().trim()
                    fill()
                }
            })
        }
        searchBox = ctx.row(ctx.icon(R.drawable.ic_search, Th.sub, 18).lay(18, 18, r = 10), search.lay(0, 48, 1f)).apply {
            background = shape(Th.soft, ctx.dp(24).toFloat())
            pad(16, 0, 16, 0)
        }
        body = ctx.col()
        nav = ctx.row()
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(ctx.col(head.lay(MATCH, WRAP, t = 8, b = 14), searchBox.lay(MATCH, 48, b = 14), body).pad(16, 14, 16, 24), FrameLayout.LayoutParams(MATCH, WRAP))
        }
        return ctx.col(
            scroll.lay(MATCH, 0, 1f),
            View(ctx).apply { setBackgroundColor(Th.line) }.lay(MATCH, 1),
            nav.lay(MATCH, 64),
        )
    }

    fun showStacks() {
        tab = 0
        filter = 0
    }

    override fun shown() {
        fill()
        refresh()
    }

    override fun hidden() {
        Bg.cancel(timer)
        timer = null
    }

    private fun refresh() {
        Bg.cancel(timer)
        load({ App.load() }) { r ->
            failure = r.exceptionOrNull()?.plain()
            fill()
            timer = Bg.later(20_000) { refresh() }
        }
    }

    private fun matches(vararg words: String?) = query.isEmpty() || words.any { it != null && it.contains(query, ignoreCase = true) }

    private fun fill() {
        val snap = App.snap
        val problems = snap?.containers?.mapNotNull { Rules.problem(it) } ?: emptyList()

        head.removeAllViews()
        head.addView(ctx.title(listOf("Stacks", "Containers", "Attention")[tab]).lay(0, WRAP, 1f))
        val count = when {
            snap == null -> ""
            tab == 0 -> "${snap.stacks.size} stacks"
            tab == 1 -> "${snap.containers.count { it.state == "running" }} of ${snap.containers.size} running"
            problems.isEmpty() -> "All clear"
            else -> "${problems.size} to check"
        }
        head.addView(ctx.label(count, 14f, Th.sub).lay(r = 12))
        head.addView(ctx.label(App.vault.username.take(1).uppercase(), 14f, Th.text, bold = true).apply {
            gravity = Gravity.CENTER
            background = shape(Th.chip, ctx.dp(22).toFloat())
            contentDescription = "Settings"
            tap(22) { act.go(SettingsScreen(act)) }
        }.lay(44, 44))

        searchBox.visibility = if (tab == 2) View.GONE else View.VISIBLE
        search.hint = if (tab == 0) "Search stacks" else "Search containers"
        search.contentDescription = search.hint

        body.removeAllViews()
        when {
            snap == null && failure != null -> body.addView(offline(failure ?: ""))
            snap == null -> body.addView(ctx.label("Loading…", 15f, Th.sub).pad(6, 12, 6, 12))
            else -> {
                if (failure != null) body.addView(ctx.label("Not updating: $failure", 13f, Th.bad).pad(6, 0, 6, 12))
                when (tab) {
                    0 -> stacks(snap, problems)
                    1 -> containers(snap)
                    else -> attention(problems, snap)
                }
            }
        }
        bar(problems.size)
    }

    private fun offline(why: String): View = ctx.col(
        FrameLayout(ctx).apply {
            background = shape(Th.chip, ctx.dp(32).toFloat())
            addView(ctx.icon(R.drawable.ic_offline, Th.text, 28), FrameLayout.LayoutParams(ctx.dp(28), ctx.dp(28), Gravity.CENTER))
        }.lay(64, 64, t = 40).apply { (layoutParams as LinearLayout.LayoutParams).gravity = Gravity.CENTER_HORIZONTAL },
        ctx.title("Portainer is not answering", 22f).apply { gravity = Gravity.CENTER }.lay(MATCH, WRAP, t = 16),
        ctx.label(why, 15f, Th.sub).apply { gravity = Gravity.CENTER }.lay(MATCH, WRAP, t = 6, b = 20),
        ctx.button("Try again", R.drawable.ic_restart, primary = true) { refresh() }.lay(MATCH, 48),
    )

    private fun pills(vararg items: Pair<String, Int>): View = ctx.row().apply {
        items.forEachIndexed { i, (name, n) ->
            addView(ctx.pill("$name $n", filter == i) {
                filter = i
                fill()
            })
        }
    }.lay(MATCH, WRAP, b = 16)

    private fun stacks(snap: Snapshot, problems: List<Problem>) {
        if (problems.isNotEmpty()) {
            val banner = ctx.row(
                ctx.label("${problems.size}", 14f, Th.onAmber, bold = true).apply {
                    gravity = Gravity.CENTER
                    background = shape(Th.amber, ctx.dp(16).toFloat())
                }.lay(32, 32, r = 12),
                ctx.col(
                    ctx.label("Needs attention", 15f, Th.text, bold = true),
                    ctx.label(problems.take(2).joinToString(", ") { it.container.name } + if (problems.size > 2) " and more" else "", 13f, Th.sub).oneLine().lay(t = 2),
                ).lay(0, WRAP, 1f),
                ctx.label("View", 14f, Th.sub, bold = true),
                ctx.icon(R.drawable.ic_chevron, Th.sub, 14).lay(14, 14, l = 6),
            ).apply {
                background = shape(Th.card, ctx.dp(16).toFloat(), Th.line, ctx.dp(1))
                pad(14, 10, 14, 10)
                tap(16) {
                    tab = 2
                    fill()
                }
            }
            body.addView(banner.lay(MATCH, WRAP, b = 16))
        }
        val sums = snap.stacks.associateWith { Rules.summary(it, snap.of(it)) }
        val bad = snap.stacks.filter { sums[it]?.tone == Tone.BAD }
        val off = snap.stacks.filter { sums[it]?.tone == Tone.OFF }
        body.addView(pills("All" to snap.stacks.size, "Problems" to bad.size, "Stopped" to off.size))

        val shown = when (filter) { 1 -> bad; 2 -> off; else -> snap.stacks }.filter { s -> matches(s.name) || snap.of(s).any { matches(it.name) } }
        fun row(s: Stack): View {
            val sum = sums[s] ?: Summary("", Tone.OFF)
            return ctx.listRow(s.name, lead = ctx.tile(s.name), note = sum.text, noteColor = Th.tone(sum.tone), onLong = { quickActions(this, s) { refresh() } }) { open(s) }
        }
        val recent = if (filter == 0 && query.isEmpty()) App.vault.recent.mapNotNull { n -> snap.stacks.firstOrNull { it.name == n } } else emptyList()
        if (recent.isNotEmpty() && snap.stacks.size > 4) {
            body.addView(ctx.heading("Recent"))
            body.addView(ctx.card(*recent.map { row(it) }.toTypedArray()).lay(MATCH, WRAP, b = 16))
            body.addView(ctx.heading("All stacks"))
        }
        if (shown.isEmpty()) {
            body.addView(ctx.label(if (snap.stacks.isEmpty()) "No stacks on this Portainer yet. Deploy adds one." else "Nothing matches.", 15f, Th.sub).pad(6, 8, 6, 8))
        } else {
            body.addView(ctx.card(*shown.map { row(it) }.toTypedArray()))
        }
    }

    private fun open(s: Stack) {
        App.vault.recent = listOf(s.name) + App.vault.recent.filter { it != s.name }
        act.go(StackScreen(act, s.name))
    }

    private fun containerRow(c: Container, sub: String?): View {
        val w = Rules.stateWord(c)
        return ctx.listRow(c.name, sub, note = w.text, noteColor = Th.tone(w.tone)) { act.go(ContainerScreen(act, c.id)) }
    }

    private fun containers(snap: Snapshot) {
        val all = snap.containers
        val stopped = all.filter { it.state != "running" }
        body.addView(pills("All" to all.size, "No stack" to snap.loose.size, "Stopped" to stopped.size))
        val shown = when (filter) { 1 -> snap.loose; 2 -> stopped; else -> all }.filter { matches(it.name, it.project, it.image) }
        val loose = shown.filter { it.project == null }
        val inStack = shown.filter { it.project != null }
        if (shown.isEmpty()) body.addView(ctx.label("Nothing matches.", 15f, Th.sub).pad(6, 8, 6, 8))
        if (loose.isNotEmpty()) {
            body.addView(ctx.heading("Not in a stack"))
            body.addView(ctx.card(*loose.map { containerRow(it, it.status) }.toTypedArray()).lay(MATCH, WRAP, b = 16))
        }
        if (inStack.isNotEmpty()) {
            body.addView(ctx.heading("In a stack"))
            body.addView(ctx.card(*inStack.map { containerRow(it, it.project) }.toTypedArray()))
        }
    }

    private fun attention(problems: List<Problem>, snap: Snapshot) {
        if (problems.isEmpty()) {
            body.addView(ctx.label("Nothing needs attention. All ${snap.containers.size} containers are fine or stopped on purpose.", 15f, Th.sub).pad(6, 8, 6, 8))
            return
        }
        problems.forEach { p ->
            val c = p.container
            val card = ctx.col(
                ctx.row(
                    View(ctx).apply { background = shape(Th.amber, ctx.dp(4).toFloat()) }.lay(8, 8, r = 8),
                    ctx.label(c.name, 15.5f, Th.text, bold = true).oneLine().lay(0, WRAP, 1f),
                    c.project?.let { ctx.label(it, 13f, Th.sub) },
                ),
                ctx.label(p.title + ". " + p.text, 14f, Th.sub).lay(MATCH, WRAP, t = 4, b = 10),
                ctx.row(
                    ctx.gap().lay(0, 1, 1f),
                    ctx.label("Open", 14f, Th.text, bold = true).apply {
                        gravity = Gravity.CENTER
                        background = shape(Th.card, ctx.dp(22).toFloat(), Th.line, ctx.dp(1))
                        pad(18, 0, 18, 0)
                        contentDescription = "Open ${c.name}"
                        tap(22) { act.go(ContainerScreen(act, c.id)) }
                    }.lay(WRAP, 44, r = 8),
                    ctx.label("See logs", 14f, Th.text, bold = true).apply {
                        gravity = Gravity.CENTER
                        background = shape(Th.chip, ctx.dp(22).toFloat())
                        pad(18, 0, 18, 0)
                        contentDescription = "See logs of ${c.name}"
                        tap(22) { act.go(LogsScreen(act, c.id)) }
                    }.lay(WRAP, 44),
                ),
            ).apply {
                background = shape(Th.card, ctx.dp(16).toFloat(), Th.line, ctx.dp(1))
                pad(14, 14, 14, 14)
            }
            body.addView(card.lay(MATCH, WRAP, b = 10))
        }
        val fine = snap.containers.size - problems.size
        body.addView(ctx.label("The other $fine containers are fine or stopped on purpose.", 13f, Th.sub).apply { gravity = Gravity.CENTER }.lay(MATCH, WRAP, t = 8))
    }

    private fun bar(problemCount: Int) {
        nav.removeAllViews()
        val items = listOf(Triple("Stacks", R.drawable.ic_layers, 0), Triple("Containers", R.drawable.ic_box, 1), Triple("Attention", R.drawable.ic_bell, 2), Triple("Deploy", R.drawable.ic_up, 3))
        items.forEach { (name, iconRes, index) ->
            val on = tab == index
            val pillBox = FrameLayout(ctx).apply {
                if (on) background = shape(Th.chip, ctx.dp(16).toFloat())
                addView(ctx.icon(iconRes, if (on) Th.text else Th.sub, 20), FrameLayout.LayoutParams(ctx.dp(20), ctx.dp(20), Gravity.CENTER))
                if (index == 2 && problemCount > 0) {
                    addView(ctx.label("$problemCount", 11f, Th.onAmber, bold = true).apply {
                        gravity = Gravity.CENTER
                        background = shape(Th.amber, ctx.dp(9).toFloat())
                        minWidth = ctx.dp(18)
                        pad(4, 0, 4, 0)
                    }, FrameLayout.LayoutParams(WRAP, ctx.dp(18), Gravity.END or Gravity.TOP))
                }
            }
            nav.addView(ctx.col(pillBox.lay(56, 32), ctx.label(name, 12f, if (on) Th.text else Th.sub, bold = true).lay(t = 2)).apply {
                gravity = Gravity.CENTER
                contentDescription = if (index == 2 && problemCount > 0) "$name, $problemCount" else name
                isSelected = on
                tap(0) {
                    if (index == 3) act.go(NewScreen(act)) else if (tab != index) {
                        tab = index
                        filter = 0
                        query = ""
                        search.setText("")
                        fill()
                    }
                }
            }.lay(0, MATCH, 1f))
        }
    }
}
