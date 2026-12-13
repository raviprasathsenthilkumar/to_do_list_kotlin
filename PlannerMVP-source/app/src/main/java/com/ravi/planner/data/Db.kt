package com.ravi.planner.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

data class Planner(
    val id: String, var title: String, var date: String, var content: String,
    val templateId: String?, var updatedAt: Long, var dirty: Boolean, var deleted: Boolean
)

data class Reminder(
    val id: String, val plannerId: String, val title: String, val remindAt: Long,
    val enabled: Boolean, val dirty: Boolean
)

data class Template(val meta: TemplateMeta, val content: String?, val downloadedVersion: Int)

data class Snapshot(val rowId: Long, val savedAt: Long, val content: String)

/** Local store. It is the source of truth; the server is a backup that catches up when online. */
class Db(context: Context) : SQLiteOpenHelper(context.applicationContext, "planner.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("create table templates(id text primary key, name text, category text, description text, color text, icon text, version integer, position integer, listed integer, content text, downloaded_version integer default 0)")
        db.execSQL("create table planners(id text primary key, template_id text, title text, plan_date text, content text, updated_at integer, dirty integer, deleted integer default 0)")
        db.execSQL("create table history(planner_id text, saved_at integer, content text)")
        db.execSQL("create table reminders(id text primary key, planner_id text, title text, remind_at integer, enabled integer, dirty integer)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    // Templates

    fun saveCatalog(list: List<TemplateMeta>) = transaction { db ->
        db.execSQL("update templates set listed = 0")
        list.forEachIndexed { index, t ->
            val v = ContentValues().apply {
                put("name", t.name); put("category", t.category); put("description", t.description)
                put("color", t.color); put("icon", t.icon); put("version", t.version)
                put("position", index); put("listed", 1)
            }
            if (db.update("templates", v, "id=?", arrayOf(t.id)) == 0) {
                v.put("id", t.id)
                db.insert("templates", null, v)
            }
        }
    }

    /** Listed templates, plus downloaded ones even if the server has unpublished them. */
    fun templates(): List<Template> = query(
        "select id,name,category,description,color,icon,version,content,downloaded_version from templates where listed=1 or content is not null order by position", emptyArray()
    ) { c -> readTemplate(c) }

    fun template(id: String): Template? = query(
        "select id,name,category,description,color,icon,version,content,downloaded_version from templates where id=?", arrayOf(id)
    ) { c -> readTemplate(c) }.firstOrNull()

    fun saveDownload(id: String, version: Int, content: String) {
        writableDatabase.update("templates", ContentValues().apply {
            put("content", content); put("downloaded_version", version)
        }, "id=?", arrayOf(id))
    }

    private fun readTemplate(c: Cursor) = Template(
        TemplateMeta(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getString(5), c.getInt(6)),
        if (c.isNull(7)) null else c.getString(7), c.getInt(8)
    )

    // Planners

    fun createPlanner(title: String, date: String, content: String, templateId: String?): Planner {
        val p = Planner(UUID.randomUUID().toString(), title, date, content, templateId, System.currentTimeMillis(), true, false)
        writableDatabase.insertOrThrow("planners", null, values(p))
        return p
    }

    fun save(p: Planner) {
        p.updatedAt = System.currentTimeMillis()
        p.dirty = true
        if (writableDatabase.update("planners", values(p), "id=?", arrayOf(p.id)) != 1) {
            throw IllegalStateException("Planner not found")
        }
    }

    fun insertFromServer(p: Planner) {
        writableDatabase.insertWithOnConflict("planners", null, values(p), SQLiteDatabase.CONFLICT_IGNORE)
    }

    /** Clears the dirty flag only if nothing changed while the upload was in flight. */
    fun markSynced(p: Planner) {
        writableDatabase.execSQL("update planners set dirty=0 where id=? and updated_at=?", arrayOf<Any>(p.id, p.updatedAt))
    }

    fun planners(date: String? = null): List<Planner> =
        if (date == null) planners("deleted=0", emptyArray()) else planners("deleted=0 and plan_date=?", arrayOf(date))

    fun planner(id: String): Planner? = planners("id=?", arrayOf(id)).firstOrNull()

    fun dirtyPlanners(): List<Planner> = planners("dirty=1", emptyArray())

    private fun planners(where: String, args: Array<String>): List<Planner> = query(
        "select id,title,plan_date,content,template_id,updated_at,dirty,deleted from planners where $where order by updated_at desc", args
    ) { c ->
        Planner(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4), c.getLong(5), c.getInt(6) == 1, c.getInt(7) == 1)
    }

    private fun values(p: Planner) = ContentValues().apply {
        put("id", p.id); put("template_id", p.templateId); put("title", p.title); put("plan_date", p.date)
        put("content", p.content); put("updated_at", p.updatedAt)
        put("dirty", if (p.dirty) 1 else 0); put("deleted", if (p.deleted) 1 else 0)
    }

    // History

    fun addSnapshot(plannerId: String, content: String) = transaction { db ->
        val latest = history(plannerId).firstOrNull()
        if (latest?.content == content) return@transaction
        db.insert("history", null, ContentValues().apply {
            put("planner_id", plannerId); put("saved_at", System.currentTimeMillis()); put("content", content)
        })
        db.execSQL(
            "delete from history where planner_id=? and rowid not in (select rowid from history where planner_id=? order by saved_at desc limit 20)",
            arrayOf<Any>(plannerId, plannerId)
        )
    }

    fun history(plannerId: String): List<Snapshot> = query(
        "select rowid,saved_at,content from history where planner_id=? order by saved_at desc", arrayOf(plannerId)
    ) { c -> Snapshot(c.getLong(0), c.getLong(1), c.getString(2)) }

    // Reminders

    fun saveReminder(r: Reminder) {
        writableDatabase.insertWithOnConflict("reminders", null, ContentValues().apply {
            put("id", r.id); put("planner_id", r.plannerId); put("title", r.title); put("remind_at", r.remindAt)
            put("enabled", if (r.enabled) 1 else 0); put("dirty", if (r.dirty) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun markReminderSynced(r: Reminder) {
        writableDatabase.execSQL("update reminders set dirty=0 where id=? and enabled=?", arrayOf<Any>(r.id, if (r.enabled) 1 else 0))
    }

    /** True on a fresh database, before any planner has been created or deleted. */
    fun hasNoPlanners(): Boolean = planners("1=1", emptyArray()).isEmpty()

    fun reminders(where: String, args: Array<String>): List<Reminder> = query(
        "select id,planner_id,title,remind_at,enabled,dirty from reminders where $where order by remind_at", args
    ) { c -> Reminder(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) == 1, c.getInt(5) == 1) }

    // Helpers

    private fun <T> query(sql: String, args: Array<String>, read: (Cursor) -> T): List<T> =
        readableDatabase.rawQuery(sql, args).use { c ->
            val out = ArrayList<T>(c.count)
            while (c.moveToNext()) out.add(read(c))
            out
        }

    private inline fun transaction(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
