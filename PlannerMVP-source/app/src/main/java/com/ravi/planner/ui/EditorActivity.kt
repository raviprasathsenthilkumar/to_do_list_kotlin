package com.ravi.planner.ui

import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.ravi.planner.Reminders
import com.ravi.planner.data.Element
import com.ravi.planner.data.Item
import com.ravi.planner.data.MAX_ELEMENTS
import com.ravi.planner.data.Page
import com.ravi.planner.data.Planner
import com.ravi.planner.data.Reminder
import com.ravi.planner.data.Repo
import com.ravi.planner.data.UndoStack
import java.io.File
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

class EditorActivity : Activity() {
    private lateinit var repo: Repo
    private lateinit var planner: Planner
    private lateinit var canvas: CanvasView
    private lateinit var toolbar: LinearLayout
    private val undo = UndoStack()
    private val handler = Handler(Looper.getMainLooper())
    private val autoSave = Runnable { save() }
    private var saveFailed = false
    private var lastSnapshot = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = Repo.get(this)
        val found = intent.getStringExtra("id")?.let { repo.db.planner(it) }
        if (found == null || found.deleted) {
            toast("Planner not found")
            return finish()
        }
        planner = found
        val images = File(filesDir, "images").apply { mkdirs() }
        canvas = CanvasView(this, images)
        canvas.page = try {
            Page.parse(planner.content)
        } catch (e: Exception) {
            toast("This planner could not be opened: ${e.message}")
            return finish()
        }
        repo.db.addSnapshot(planner.id, planner.content)
        lastSnapshot = System.currentTimeMillis()

        toolbar = row()
        canvas.onSelect = { buildToolbar() }
        canvas.onBeforeChange = { undo.record(canvas.page.toJson()) }
        canvas.onChanged = { changed() }
        canvas.onEditRequest = { edit(it) }
        canvas.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        setContentView(column(canvas, HorizontalScrollView(this).apply { addView(toolbar) }))
        buildToolbar()
        title = planner.title
    }

    private fun buildToolbar() {
        toolbar.removeAllViews()
        fun add(name: String, action: () -> Unit) = toolbar.addView(button(name, action))
        val e = canvas.selected
        if (canvas.drawMode) {
            add("Done drawing") { canvas.drawMode = false; buildToolbar() }
            add("Pen colour") { pickColor { canvas.penColor = it } }
        } else {
            add("+ Add") { addMenu() }
            add("Draw") { canvas.drawMode = true; buildToolbar() }
        }
        add("Undo") { restore(undo.undo(canvas.page.toJson())) }
        add("Redo") { restore(undo.redo(canvas.page.toJson())) }
        if (e != null) {
            if (e.type !in setOf("image", "drawing")) add("Edit") { edit(e) }
            add("Colour") { pickColor { c -> change { e.color = c } } }
            add("Font") { pickFont(e) }
            add("Bigger") { change { e.scale(1.15f) } }
            add("Smaller") { change { e.scale(0.87f) } }
            add("Duplicate") { duplicate(e) }
            add("Delete") { change { canvas.page.elements.remove(e) }; canvas.selected = null }
        } else if (!canvas.drawMode) {
            add("Paper") { pickColor(PAPER) { c -> change { canvas.page.background = c } } }
        }
    }

    private fun change(edit: () -> Unit) {
        undo.record(canvas.page.toJson())
        edit()
        canvas.invalidate()
        changed()
    }

    private fun changed() {
        handler.removeCallbacks(autoSave)
        handler.postDelayed(autoSave, 800)
        actionBar?.subtitle = "Saving…"
    }

    /** Writes to SQLite. A failure is shown and retried; the in-memory page is kept. */
    private fun save() {
        handler.removeCallbacks(autoSave)
        val content = canvas.page.toJson()
        if (content == planner.content && !saveFailed) {
            actionBar?.subtitle = "Saved"
            return
        }
        try {
            planner.content = content
            repo.db.save(planner)
            if (System.currentTimeMillis() - lastSnapshot > 120_000) {
                repo.db.addSnapshot(planner.id, content)
                lastSnapshot = System.currentTimeMillis()
            }
            saveFailed = false
            actionBar?.subtitle = "Saved"
        } catch (e: Exception) {
            saveFailed = true
            actionBar?.subtitle = "Not saved, retrying"
            toast("Could not save. Check free storage space.")
            handler.postDelayed(autoSave, 5_000)
        }
    }

    /** onPause runs before the app can be swiped away or killed, so pending edits are flushed here. */
    override fun onPause() {
        super.onPause()
        if (!::toolbar.isInitialized) return
        save()
        repo.sync()
    }

    private fun restore(json: String?) {
        if (json == null) return
        canvas.page = Page.parse(json)
        buildToolbar()
        changed()
    }

    // Adding and editing elements

    private fun addMenu() {
        val names = listOf("Text / note", "Task list", "Checklist", "Bullet list", "Numbered list", "Schedule", "Habit tracker", "Image", "Sticker")
        choose("Add", names) { i ->
            when (i) {
                0 -> addBlock("text", "", "Write a note")
                1 -> addBlock("checklist", "Tasks", "")
                2 -> addBlock("checklist", "", "")
                3 -> addBlock("bullets", "", "")
                4 -> addBlock("numbered", "", "")
                5 -> addBlock("schedule", "Schedule", "")
                6 -> addBlock("habit", "Habits", "")
                7 -> pickImage()
                else -> choose("Sticker", STICKERS) { s -> insert(Element(newId(), "sticker", 440f, 600f, 200f, 200f, STICKERS[s])) }
            }
        }
    }

    private fun addBlock(type: String, heading: String, hint: String) {
        val e = Element(newId(), type, 120f, 520f, w = if (type == "habit") 840f else 640f, size = 44f)
        if (type == "text") {
            prompt("Note", "", hint, multiline = true) { if (it.isNotBlank()) { e.text = it; insert(e) } }
        } else {
            e.text = heading
            val help = if (type == "schedule") "One per line, e.g. 09:00 Gym" else "One item per line"
            prompt(help, "", multiline = true) { value ->
                e.items = lines(value, emptyList())
                if (e.items.isNotEmpty()) insert(e)
            }
        }
    }

    private fun edit(e: Element) {
        when (e.type) {
            "text" -> prompt("Edit note", e.text, multiline = true) { change { e.text = it } }
            "sticker" -> choose("Sticker", STICKERS) { change { e.text = STICKERS[it] } }
            "image", "drawing" -> Unit
            else -> choose("Edit", listOf("Heading", "Items")) { which ->
                if (which == 0) prompt("Heading", e.text) { change { e.text = it } }
                else prompt("One item per line", e.items.joinToString("\n") { it.text }, multiline = true) {
                    change { e.items = lines(it, e.items) }
                }
            }
        }
    }

    /** Keeps ticks and habit days for lines whose text did not change. */
    private fun lines(value: String, old: List<Item>): MutableList<Item> {
        val remaining = old.toMutableList()
        return value.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.map { line ->
            val match = remaining.firstOrNull { it.text == line }
            if (match != null) remaining.remove(match)
            match?.copy() ?: Item(line)
        }.toMutableList()
    }

    private fun insert(e: Element) {
        if (canvas.page.elements.size >= MAX_ELEMENTS) return toast("This page is full")
        change { canvas.page.elements.add(e) }
        canvas.selected = e
    }

    private fun duplicate(e: Element) = insert(e.deepCopy(newId()).apply { x += 40; y += 40 })

    private fun newId() = UUID.randomUUID().toString()

    private fun pickColor(colors: List<Pair<String, String>> = INK, action: (String) -> Unit) =
        choose("Colour", colors.map { it.first }) { action(colors[it].second) }

    private fun pickFont(e: Element) {
        val fonts = listOf("Sans" to "sans-serif", "Serif" to "serif", "Condensed" to "sans-serif-condensed", "Monospace" to "monospace", "Handwriting" to "cursive", "Casual" to "casual")
        choose("Font", fonts.map { it.first }) { change { e.font = fonts[it].second } }
    }

    // Images

    private fun pickImage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        startActivityForResult(intent, PICK_IMAGE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (requestCode != PICK_IMAGE || resultCode != RESULT_OK || uri == null) return
        try {
            val (name, width, height) = importImage(uri)
            val w = 600f
            insert(Element(newId(), "image", 240f, 400f, w, w * height / width, src = name))
        } catch (e: Exception) {
            toast("Could not add that image: ${e.message}")
        } catch (e: OutOfMemoryError) {
            toast("That image is too large")
        }
    }

    /** Copies the picture into app storage, at most 1600 px on the long side, upright. */
    private fun importImage(uri: Uri): Triple<String, Int, Int> {
        val temp = File(cacheDir, "import")
        (contentResolver.openInputStream(uri) ?: throw IllegalStateException("File unavailable")).use { input ->
            temp.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > MAX_IMPORT_BYTES) throw IllegalStateException("File is over 25 MB")
                    output.write(buffer, 0, n)
                }
            }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(temp.path, bounds)
        if (bounds.outWidth <= 0) throw IllegalStateException("Not an image")
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
        var bitmap = BitmapFactory.decodeFile(temp.path, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalStateException("Could not read the image")
        val degrees = try {
            when (ExifInterface(temp.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } catch (e: Exception) { 0f }
        if (degrees != 0f) {
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)
        }
        val format = if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        val name = newId() + if (format == Bitmap.CompressFormat.PNG) ".png" else ".jpg"
        File(File(filesDir, "images"), name).outputStream().use { bitmap.compress(format, 88, it) }
        temp.delete()
        return Triple(name, bitmap.width, bitmap.height)
    }

    // Menu: title, date, reminder, gallery, history

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        listOf("Add reminder", "Reminders", "Save to gallery", "History", "Rename", "Change date")
            .forEachIndexed { i, name -> menu.add(0, i, i, name) }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            0 -> addReminder()
            1 -> listReminders()
            2 -> saveToGallery()
            3 -> history()
            4 -> prompt("Name", planner.title) { if (it.isNotBlank()) { planner.title = it.trim(); title = planner.title; persistMeta() } }
            5 -> changeDate()
        }
        return true
    }

    private fun persistMeta() {
        repo.db.save(planner)
        repo.sync()
    }

    private fun changeDate() {
        val (y, m, d) = planner.date.split("-").map { it.toInt() }
        DatePickerDialog(this, { _, year, month, day ->
            planner.date = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day)
            persistMeta()
            toast("Planner date: ${planner.date}")
        }, y, m - 1, d).show()
    }

    private fun addReminder() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(NOTIFY) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(NOTIFY), ASK_NOTIFY)
            return
        }
        prompt("Remind me to", planner.title) { text ->
            val time = Calendar.getInstance().apply { add(Calendar.HOUR_OF_DAY, 1) }
            DatePickerDialog(this, { _, year, month, day ->
                TimePickerDialog(this, { _, hour, minute ->
                    val at = Calendar.getInstance().apply { set(year, month, day, hour, minute, 0) }.timeInMillis
                    if (at <= System.currentTimeMillis()) return@TimePickerDialog toast("Pick a time in the future")
                    val r = Reminder(newId(), planner.id, text.ifBlank { planner.title }, at, enabled = true, dirty = true)
                    repo.db.saveReminder(r)
                    Reminders.schedule(this, r)
                    persistMeta()
                    toast("Reminder set")
                }, time.get(Calendar.HOUR_OF_DAY), time.get(Calendar.MINUTE), false).show()
            }, time.get(Calendar.YEAR), time.get(Calendar.MONTH), time.get(Calendar.DAY_OF_MONTH)).show()
        }
    }

    private fun listReminders() {
        val list = repo.db.reminders("planner_id=? and enabled=1", arrayOf(planner.id))
        if (list.isEmpty()) return toast("No upcoming reminders")
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        choose("Tap to remove", list.map { "${it.title} · ${format.format(Date(it.remindAt))}" }) { i ->
            Reminders.cancel(this, list[i])
            repo.db.saveReminder(list[i].copy(enabled = false, dirty = true))
            repo.sync()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (requestCode == ASK_NOTIFY) {
            if (granted) addReminder() else toast("Allow notifications in Settings to get reminders")
        } else if (requestCode == ASK_STORAGE) {
            if (granted) saveToGallery() else toast("Storage permission is needed to save the image")
        }
    }

    private fun saveToGallery() {
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(STORAGE), ASK_STORAGE)
            return
        }
        var target: Uri? = null
        try {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "planner-${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                if (Build.VERSION.SDK_INT >= 29) put("relative_path", "Pictures/Planner")
            }
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Gallery unavailable")
            target = uri
            (contentResolver.openOutputStream(uri) ?: throw IllegalStateException("Gallery unavailable")).use {
                canvas.renderer.toBitmap(canvas.page, 1080).compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            toast("Saved to your gallery")
        } catch (e: Exception) {
            target?.let { contentResolver.delete(it, null, null) }
            toast("Could not save to gallery: ${e.message}")
        }
    }

    private fun history() {
        save()
        val list = repo.db.history(planner.id)
        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
        choose("Restore a version", list.map { format.format(Date(it.savedAt)) }) { i ->
            repo.db.addSnapshot(planner.id, canvas.page.toJson())
            undo.record(canvas.page.toJson())
            restore(list[i].content)
        }
    }

    private companion object {
        const val PICK_IMAGE = 1
        const val ASK_NOTIFY = 2
        const val ASK_STORAGE = 3
        const val MAX_IMPORT_BYTES = 25L * 1024 * 1024
        const val NOTIFY = "android.permission.POST_NOTIFICATIONS"
        const val STORAGE = "android.permission.WRITE_EXTERNAL_STORAGE"
        val STICKERS = listOf("⭐", "❤️", "✅", "🔥", "🎯", "📚", "💪", "☕", "🌱", "🎉")
        val INK = listOf("Black" to "#222222", "Blue" to "#1E3A8A", "Red" to "#B91C1C", "Green" to "#166534", "Purple" to "#6B21A8", "Orange" to "#C2410C", "Grey" to "#6B7280")
        val PAPER = listOf("White" to "#FFFFFF", "Cream" to "#FFF8E7", "Blush" to "#FDF0F3", "Mint" to "#EFFAF3", "Sky" to "#EFF6FF")
    }
}
