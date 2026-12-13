package com.ravi.planner.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.widget.CalendarView
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ravi.planner.data.Page
import com.ravi.planner.data.Planner
import com.ravi.planner.data.Repo
import com.ravi.planner.data.Template
import java.io.File
import java.util.Locale

/** Home screen with three tabs: Templates, My Planners and Calendar. */
class MainActivity : Activity() {
    private lateinit var repo: Repo
    private lateinit var body: LinearLayout
    private var tab = 0
    private var status = ""
    private var selectedDate = Repo.today()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = Repo.get(this)
        tab = savedInstanceState?.getInt("tab") ?: 0
        body = column()
        val tabs = row(*listOf("Templates", "My Planners", "Calendar").mapIndexed { i, name ->
            button(name) { tab = i; render() }.weighted()
        }.toTypedArray())
        setContentView(column(tabs, ScrollView(this).apply { addView(body) }))
        com.ravi.planner.Reminders.rescheduleAll(this)
        refresh()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    override fun onResume() {
        super.onResume()
        render()
        repo.sync { error -> if (error == null && !isDestroyed) render() }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Refresh templates")
        menu.add(0, 2, 1, "Backend")
        menu.add(0, 3, 2, "Blank planner")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            1 -> refresh()
            2 -> backendDialog()
            3 -> open(repo.db.createPlanner("My planner", Repo.today(), Page().toJson(), null).id)
        }
        return true
    }

    private fun refresh() {
        if (!repo.configured) {
            status = "Backend not set up. Open the menu (⋮) and choose Backend."
            render()
            return
        }
        status = "Loading templates…"
        render()
        repo.refreshTemplates { error ->
            if (isDestroyed) return@refreshTemplates
            status = if (error == null) "" else "$error Showing saved templates."
            render()
        }
    }

    private fun render() {
        body.removeAllViews()
        when (tab) {
            0 -> templates()
            1 -> planners(repo.db.planners(), "No planners yet. Pick a template to start.")
            else -> calendar()
        }
    }

    private fun templates() {
        if (status.isNotEmpty()) body.addView(label(status, 14f, Color.parseColor("#9A3412")))
        val list = repo.db.templates()
        if (list.isEmpty() && repo.configured) body.addView(button("Retry") { refresh() })
        list.forEach { body.addView(templateCard(it)) }
    }

    private fun templateCard(t: Template): LinearLayout {
        val state = when {
            t.content == null -> "Not downloaded"
            t.downloadedVersion < t.meta.version -> "Update available"
            else -> "Downloaded"
        }
        val icon = label(t.meta.icon, 30f).apply { gravity = Gravity.CENTER }
        val text = column(
            label(t.meta.name, 18f, Color.BLACK),
            label("${t.meta.category} · $state", 13f)
        )
        return card(t.meta.color, row(icon, text)) {
            startActivity(Intent(this, PreviewActivity::class.java).putExtra("id", t.meta.id))
        }
    }

    private fun calendar() {
        val view = CalendarView(this)
        val parts = selectedDate.split("-").map { it.toInt() }
        view.date = java.util.GregorianCalendar(parts[0], parts[1] - 1, parts[2]).timeInMillis
        view.setOnDateChangeListener { _, year, month, day ->
            selectedDate = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day)
            view.post { render() }
        }
        body.addView(view)
        body.addView(label("Planners for $selectedDate", 16f, Color.BLACK))
        planners(repo.db.planners(selectedDate), "Nothing planned for this day.")
    }

    private fun planners(list: List<Planner>, empty: String) {
        if (list.isEmpty()) body.addView(label(empty))
        val renderer = PageRenderer(File(filesDir, "images"))
        list.forEach { p ->
            val thumb = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(72), dp(96))
                try {
                    setImageBitmap(renderer.toBitmap(Page.parse(p.content), dp(72)))
                } catch (e: Exception) {
                    setBackgroundColor(Color.LTGRAY)
                }
            }
            val text = column(label(p.title, 18f, Color.BLACK), label(p.date + if (p.dirty) " · not backed up yet" else "", 13f))
            body.addView(card("#F4F4F5", row(thumb, text)) { open(p.id) }.apply {
                setOnLongClickListener {
                    confirm("Delete \"${p.title}\"?", "Delete") { delete(p) }
                    true
                }
            })
        }
    }

    private fun delete(p: Planner) {
        repo.db.reminders("planner_id=?", arrayOf(p.id)).forEach {
            com.ravi.planner.Reminders.cancel(this, it)
            repo.db.saveReminder(it.copy(enabled = false, dirty = true))
        }
        p.deleted = true
        repo.db.save(p)
        render()
        repo.sync()
    }

    private fun card(color: String, content: LinearLayout, action: () -> Unit) = content.apply {
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setGravity(Gravity.CENTER_VERTICAL)
        background = GradientDrawable().apply {
            setCornerRadius(dp(14).toFloat())
            setColor(try { Color.parseColor(color) } catch (e: IllegalArgumentException) { Color.LTGRAY })
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(12), dp(6), dp(12), dp(6)) }
        setOnClickListener { action() }
    }

    private fun open(id: String) = startActivity(Intent(this, EditorActivity::class.java).putExtra("id", id))

    private fun backendDialog() {
        val url = EditText(this).apply { hint = "https://xxxx.supabase.co"; setText(repo.backendUrl); setSingleLine() }
        val key = EditText(this).apply { hint = "anon / publishable key"; setText(repo.backendKey); setSingleLine() }
        AlertDialog.Builder(this).setTitle("Supabase project").setView(column(url, key))
            .setPositiveButton("Save") { _, _ ->
                repo.configure(url.text.toString().trim().substringBefore("/rest/v1").trimEnd('/'), key.text.toString().trim())
                if (!repo.configured) toast("Enter an https URL and a key")
                refresh()
            }
            .setNegativeButton("Cancel", null).show()
    }
}
