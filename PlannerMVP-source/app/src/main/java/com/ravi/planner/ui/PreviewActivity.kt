package com.ravi.planner.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import com.ravi.planner.data.Page
import com.ravi.planner.data.Repo
import java.io.File

/** Shows one template. Download stores it for offline use; "Use template" makes a planner from it. */
class PreviewActivity : Activity() {
    private lateinit var repo: Repo
    private lateinit var id: String
    private var busy = false
    private var error: String? = null
    private var fetched: Pair<Int, String>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = Repo.get(this)
        id = intent.getStringExtra("id") ?: return finish()
        render()
        val t = repo.db.template(id) ?: return finish()
        if (t.content == null) fetch()
    }

    /** Gets the layout from the backend. It is kept in memory until the user downloads it. */
    private fun fetch() {
        busy = true
        error = null
        render()
        repo.fetch(id) { message, result ->
            if (isDestroyed) return@fetch
            busy = false
            error = message
            fetched = result
            render()
        }
    }

    private fun download() {
        val (version, content) = fetched ?: return
        repo.db.saveDownload(id, version, content)
        fetched = null
        toast("Downloaded. Available offline.")
        render()
    }

    private fun render() {
        val t = repo.db.template(id) ?: return
        title = t.meta.name
        val page = (fetched?.second ?: t.content)?.let {
            try { Page.parse(it) } catch (e: Exception) { error = e.message; null }
        }
        val preview = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.parseColor("#D9D9DE"))
            if (page != null) setImageBitmap(PageRenderer(File(filesDir, "images")).toBitmap(page, 810))
        }
        val views = arrayListOf(preview, label(t.meta.description))
        if (busy) views.add(label("Loading…"))
        error?.let { views.add(label(it, 14f, Color.parseColor("#B91C1C"))) }
        if (!busy && page == null) views.add(button("Retry") { fetch() })
        if (fetched != null) {
            views.add(button("Download") { download() })
        } else if (!busy && t.content != null && t.downloadedVersion < t.meta.version) {
            views.add(button("Get the new version") { fetch() })
        }
        val saved = t.content
        if (saved != null) {
            val use: Button = button("Use template") {
                val planner = repo.db.createPlanner(t.meta.name, Repo.today(), Page.parse(saved).toJson(), t.meta.id)
                startActivity(Intent(this, EditorActivity::class.java).putExtra("id", planner.id))
                finish()
            }
            views.add(use)
        }
        setContentView(column(*views.toTypedArray()))
    }
}
