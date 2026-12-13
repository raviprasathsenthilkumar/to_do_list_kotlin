package com.ravi.planner.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class ApiException(val status: Int, message: String) : IOException(message)

/** Persists the anonymous session. Implemented with SharedPreferences in the app and a map in tests. */
interface SessionStore {
    var accessToken: String
    var refreshToken: String
    var expiresAt: Long
}

data class TemplateMeta(
    val id: String, val name: String, val category: String, val description: String,
    val color: String, val icon: String, val version: Int
)

/** Thin client for Supabase's REST and Auth endpoints. All calls block; never call on the main thread. */
class Api(private val baseUrl: String, private val apiKey: String, private val session: SessionStore) {

    fun listTemplates(): List<TemplateMeta> {
        val rows = JSONArray(
            call("GET", "/rest/v1/templates?select=id,name,category,description,color,icon,version&is_published=eq.true&order=sort_order", null, auth = false)
        )
        return (0 until rows.length()).map { i ->
            val o = rows.getJSONObject(i)
            TemplateMeta(
                o.getString("id"), o.getString("name"), o.optString("category"), o.optString("description"),
                o.optString("color", "#EEEEEE"), o.optString("icon"), o.optInt("version", 1)
            )
        }
    }

    /** Downloads one template's layout JSON. */
    fun templateContent(id: String): Pair<Int, String> {
        val rows = JSONArray(call("GET", "/rest/v1/templates?select=version,content&id=eq.$id&is_published=eq.true", null, auth = false))
        if (rows.length() == 0) throw ApiException(404, "This template is no longer available")
        val row = rows.getJSONObject(0)
        return row.getInt("version") to row.getJSONObject("content").toString()
    }

    /** Create, update, save and soft delete are all this one idempotent upsert. */
    fun upsertPlanner(row: JSONObject) = upsert("planners", row)

    fun upsertReminder(row: JSONObject) = upsert("reminders", row)

    fun listPlanners(): JSONArray =
        JSONArray(call("GET", "/rest/v1/planners?select=id,template_id,title,plan_date,content,updated_at_ms&deleted_at=is.null", null, auth = true))

    private fun upsert(table: String, row: JSONObject) {
        call("POST", "/rest/v1/$table?on_conflict=id", row.toString(), auth = true, prefer = "resolution=merge-duplicates,return=minimal")
    }

    private fun token(): String {
        if (session.accessToken.isNotEmpty() && System.currentTimeMillis() < session.expiresAt - 60_000) return session.accessToken
        if (session.refreshToken.isNotEmpty()) {
            val body = JSONObject().put("refresh_token", session.refreshToken).toString()
            try {
                return save(send("POST", "/auth/v1/token?grant_type=refresh_token", body, null, null))
            } catch (e: ApiException) {
                // Only a rejected refresh token justifies a new identity. A 5xx or rate limit must not.
                if (e.status != 400 && e.status != 401) throw e
            }
        }
        return save(send("POST", "/auth/v1/signup", "{}", null, null))
    }

    private fun save(response: String): String {
        val o = JSONObject(response)
        session.accessToken = o.getString("access_token")
        session.refreshToken = o.getString("refresh_token")
        session.expiresAt = System.currentTimeMillis() + o.optLong("expires_in", 3600) * 1000
        return session.accessToken
    }

    private fun call(method: String, path: String, body: String?, auth: Boolean, prefer: String? = null): String {
        val bearer = if (auth) token() else null
        return try {
            send(method, path, body, bearer, prefer)
        } catch (e: ApiException) {
            if (!auth || e.status != 401) throw e
            session.accessToken = ""
            send(method, path, body, token(), prefer)
        }
    }

    /** One request, with retry and backoff for network errors and 5xx. Every write here is safe to repeat. */
    private fun send(method: String, path: String, body: String?, bearer: String?, prefer: String?): String {
        var attempt = 0
        while (true) {
            try {
                return once(method, path, body, bearer, prefer)
            } catch (e: IOException) {
                val permanent = e is ApiException && e.status < 500
                // A repeated anonymous signup would create a second user, so it is never retried.
                if (permanent || path == "/auth/v1/signup" || ++attempt >= 3) throw e
                Thread.sleep(400L * attempt)
            }
        }
    }

    private fun once(method: String, path: String, body: String?, bearer: String?, prefer: String?): String {
        val c = URL(baseUrl.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("apikey", apiKey)
            c.setRequestProperty("Content-Type", "application/json")
            if (bearer != null) c.setRequestProperty("Authorization", "Bearer $bearer")
            if (prefer != null) c.setRequestProperty("Prefer", prefer)
            if (body != null) {
                c.doOutput = true
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status < 400) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (status >= 400) throw ApiException(status, "Server error $status: ${text.take(200)}")
            return text
        } finally {
            c.disconnect()
        }
    }
}
