package com.ravi.planner.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors

/** Single entry point for the UI: local database first, network in the background. */
class Repo private constructor(context: Context) {
    private val app = context.applicationContext
    private val prefs: SharedPreferences = app.getSharedPreferences("backend", Context.MODE_PRIVATE)
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    val db = Db(app)

    var backendUrl: String
        get() = prefs.getString("url", null) ?: bundled("url")
        private set(v) = prefs.edit().putString("url", v).apply()
    var backendKey: String
        get() = prefs.getString("key", null) ?: bundled("anonKey")
        private set(v) = prefs.edit().putString("key", v).apply()
    val configured get() = backendUrl.startsWith("https://") && backendKey.isNotEmpty()

    fun configure(url: String, key: String) {
        if (url != backendUrl) prefs.edit().remove("access").remove("refresh").remove("expires").apply()
        backendUrl = url
        backendKey = key
    }

    private fun bundled(name: String): String = try {
        JSONObject(app.assets.open("backend.json").bufferedReader().use { it.readText() }).optString(name)
    } catch (e: Exception) { "" }

    private val session = object : SessionStore {
        override var accessToken: String
            get() = prefs.getString("access", "") ?: ""
            set(v) = prefs.edit().putString("access", v).apply()
        override var refreshToken: String
            get() = prefs.getString("refresh", "") ?: ""
            set(v) = prefs.edit().putString("refresh", v).apply()
        override var expiresAt: Long
            get() = prefs.getLong("expires", 0)
            set(v) = prefs.edit().putLong("expires", v).apply()
    }

    private fun api(): Api {
        if (!configured) throw IllegalStateException("Backend is not set up. Open the menu and choose Backend.")
        return Api(backendUrl, backendKey, session)
    }

    fun refreshTemplates(done: (String?) -> Unit) = background(done) { db.saveCatalog(api().listTemplates()) }

    /** Fetches and validates a template for preview. Nothing is stored until the user taps Download. */
    fun fetch(templateId: String, done: (error: String?, template: Pair<Int, String>?) -> Unit) {
        var result: Pair<Int, String>? = null
        background({ done(it, result) }) {
            val fetched = api().templateContent(templateId)
            Page.parse(fetched.second)
            result = fetched
        }
    }

    /** Pushes unsynced planners and reminders, then restores any the phone is missing. */
    fun sync(done: (String?) -> Unit = {}) = background(done) {
        if (!configured) return@background
        val api = api()
        for (p in db.dirtyPlanners()) {
            api.upsertPlanner(
                JSONObject()
                    .put("id", p.id)
                    .put("template_id", p.templateId ?: JSONObject.NULL)
                    .put("title", p.title)
                    .put("plan_date", p.date)
                    .put("content", JSONObject(p.content))
                    .put("updated_at_ms", p.updatedAt)
                    .put("deleted_at", if (p.deleted) iso(p.updatedAt) else JSONObject.NULL)
            )
            db.markSynced(p)
        }
        for (r in db.reminders("dirty=1", emptyArray())) {
            api.upsertReminder(
                JSONObject().put("id", r.id).put("planner_id", r.plannerId).put("title", r.title)
                    .put("remind_at", iso(r.remindAt)).put("enabled", r.enabled)
            )
            db.markReminderSynced(r)
        }
        // Restore only when there is an existing account and nothing local, to avoid needless calls.
        if (session.refreshToken.isEmpty() || !db.hasNoPlanners()) return@background
        val remote = api.listPlanners()
        for (i in 0 until remote.length()) {
            val o = remote.getJSONObject(i)
            db.insertFromServer(
                Planner(
                    o.getString("id"), o.getString("title"), o.getString("plan_date"), o.getJSONObject("content").toString(),
                    if (o.isNull("template_id")) null else o.getString("template_id"), o.optLong("updated_at_ms"), false, false
                )
            )
        }
    }

    private fun iso(ms: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(ms))

    private fun background(done: (String?) -> Unit, work: () -> Unit) {
        io.execute {
            val error = try {
                work()
                null
            } catch (e: UnknownHostException) {
                "No internet connection"
            } catch (e: ApiException) {
                if (e.status >= 500) "The server is having trouble. Try again shortly." else e.message
            } catch (e: java.io.IOException) {
                "Network problem. Check your connection and try again."
            } catch (e: Exception) {
                e.message ?: "Something went wrong"
            }
            main.post { done(error) }
        }
    }

    companion object {
        @Volatile private var instance: Repo? = null
        fun get(context: Context): Repo = instance ?: synchronized(this) { instance ?: Repo(context).also { instance = it } }
        fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    }
}
