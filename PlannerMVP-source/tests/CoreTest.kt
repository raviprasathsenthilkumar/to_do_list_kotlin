import com.ravi.planner.data.*
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import java.net.InetSocketAddress

var passed = 0
fun check(name: String, ok: Boolean) { if (!ok) throw AssertionError("FAIL $name"); passed++; println("PASS $name") }
fun rejects(name: String, json: String) = check(name, try { Page.parse(json); false } catch (e: InvalidContent) { true })

fun main(args: Array<String>) {
    // Every seeded template must load in the app.
    val seed = java.io.File(args[0]).readText()
    val contents = Regex("'(\\{\"schemaVersion\".*)'::jsonb").findAll(seed).map { it.groupValues[1].replace("''", "'") }.toList()
    check("all 5 seed templates parse", contents.size == 5 && contents.all { Page.parse(it).elements.isNotEmpty() })

    val page = Page.parse(contents[0])
    check("page survives a save and reload", Page.parse(page.toJson()) == page)
    rejects("rejects broken JSON", "{oops")
    rejects("rejects missing version", """{"elements":[]}""")
    rejects("rejects a newer schema", """{"schemaVersion":9,"elements":[]}""")
    rejects("rejects zero-size element", """{"schemaVersion":1,"elements":[{"type":"text","w":0}]}""")
    rejects("rejects too many elements", """{"schemaVersion":1,"elements":[${List(201) { "{}" }.joinToString(",")}]}""")
    check("skips unknown element types", Page.parse("""{"schemaVersion":1,"elements":[{"type":"hologram"},{"type":"text"}]}""").elements.size == 1)

    val undo = UndoStack(limit = 2)
    undo.record("a"); undo.record("b"); undo.record("c")
    check("undo returns the previous state", undo.undo("d") == "c")
    check("redo returns it again", undo.redo("c") == "d")
    check("undo depth is capped", undo.undo("d") == "c" && undo.undo("c") == "b" && undo.undo("b") == null)

    // Api against a local fake of Supabase.
    val log = ArrayList<String>()
    var listFailures = 1
    var refreshStatus = 500
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext("/") { x ->
        val path = x.requestURI.toString()
        log.add("${x.requestMethod} $path auth=${x.requestHeaders.getFirst("Authorization")} prefer=${x.requestHeaders.getFirst("Prefer")}")
        x.requestBody.readBytes()
        var status = 200
        val body = when {
            path.startsWith("/auth/v1/token") -> { status = refreshStatus; """{"access_token":"T2","refresh_token":"R2","expires_in":3600}""" }
            path.startsWith("/auth/v1/signup") -> """{"access_token":"T1","refresh_token":"R1","expires_in":3600}"""
            path.contains("select=id,name") && listFailures-- > 0 -> { status = 503; "busy" }
            path.contains("select=id,name") -> """[{"id":"x","name":"Daily","version":3}]"""
            path.contains("select=version,content") -> "[]"
            else -> { status = 201; "" }
        }.toByteArray()
        x.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
        if (body.isNotEmpty()) x.responseBody.write(body)
        x.close()
    }
    server.start()
    val session = object : SessionStore {
        override var accessToken = ""
        override var refreshToken = ""
        override var expiresAt = 0L
    }
    val api = Api("http://127.0.0.1:${server.address.port}", "anon", session)

    check("lists templates after retrying a 503", api.listTemplates().single().version == 3 && log.size == 2)
    check("browsing templates needs no sign-in", log.none { "/auth/" in it })
    check("a missing template is a 404", try { api.templateContent("gone"); false } catch (e: ApiException) { e.status == 404 })

    log.clear()
    api.upsertPlanner(JSONObject().put("id", "p1"))
    check("first save signs in anonymously", log[0].contains("/auth/v1/signup") && log[1].contains("auth=Bearer T1"))
    check("save is an idempotent upsert", log[1].contains("on_conflict=id") && log[1].contains("resolution=merge-duplicates"))

    session.expiresAt = 0
    log.clear()
    check("a failing refresh does not create a new user",
        try { api.upsertPlanner(JSONObject()); false } catch (e: ApiException) { log.none { "signup" in it } })
    refreshStatus = 200
    api.upsertPlanner(JSONObject())
    check("expired token is refreshed", log.last().contains("auth=Bearer T2"))
    server.stop(0)
    println("$passed checks passed")
}
