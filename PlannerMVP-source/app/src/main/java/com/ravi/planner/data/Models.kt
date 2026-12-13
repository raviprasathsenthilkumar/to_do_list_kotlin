package com.ravi.planner.data

import org.json.JSONArray
import org.json.JSONObject

/** Logical page size. Every coordinate is stored in these units, so planners look the same on any screen. */
const val PAGE_W = 1080f
const val PAGE_H = 1440f
const val SCHEMA_VERSION = 1
const val MAX_ELEMENTS = 200

val ELEMENT_TYPES = setOf("text", "checklist", "bullets", "numbered", "schedule", "habit", "image", "sticker", "drawing")

class InvalidContent(message: String) : Exception(message)

data class Item(var text: String, var done: Boolean = false, var days: Int = 0)

data class Element(
    var id: String,
    var type: String,
    var x: Float,
    var y: Float,
    var w: Float = 400f,
    var h: Float = 100f,
    var text: String = "",
    var size: Float = 40f,
    var color: String = "#222222",
    var font: String = "sans-serif",
    var src: String = "",
    var items: MutableList<Item> = mutableListOf(),
    /** Drawing points as x0,y0,x1,y1... relative to (x, y). */
    var points: MutableList<Float> = mutableListOf()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("type", type)
        put("x", x.toDouble()); put("y", y.toDouble()); put("w", w.toDouble()); put("h", h.toDouble())
        put("text", text); put("size", size.toDouble()); put("color", color); put("font", font)
        if (src.isNotEmpty()) put("src", src)
        if (items.isNotEmpty()) put("items", JSONArray().also { a ->
            items.forEach { a.put(JSONObject().put("text", it.text).put("done", it.done).put("days", it.days)) }
        })
        if (points.isNotEmpty()) put("points", JSONArray().also { a -> points.forEach { a.put(it.toDouble()) } })
    }

    fun deepCopy(newId: String) = copy(
        id = newId, items = items.map { it.copy() }.toMutableList(), points = points.toMutableList()
    )

    /** Uniform resize: width, height, font size and drawing points scale together. */
    fun scale(factor: Float) {
        val f = factor.coerceIn(60f / w, PAGE_W * 1.5f / w)
        w *= f; h *= f; size *= f
        for (i in points.indices) points[i] = points[i] * f
    }

    companion object {
        fun fromJson(o: JSONObject, fallbackId: String): Element {
            val e = Element(
                id = o.optString("id", fallbackId), type = o.optString("type"),
                x = o.optDouble("x", 0.0).toFloat(), y = o.optDouble("y", 0.0).toFloat(),
                w = o.optDouble("w", 400.0).toFloat(), h = o.optDouble("h", 100.0).toFloat(),
                text = o.optString("text"), size = o.optDouble("size", 40.0).toFloat(),
                color = o.optString("color", "#222222"), font = o.optString("font", "sans-serif"),
                src = o.optString("src")
            )
            if (!(e.w > 0f && e.h > 0f && e.size > 0f)) throw InvalidContent("Element ${e.id} has an invalid size")
            o.optJSONArray("items")?.let { a ->
                for (i in 0 until a.length()) {
                    val v = a.opt(i)
                    e.items.add(
                        if (v is JSONObject) Item(v.optString("text"), v.optBoolean("done"), v.optInt("days"))
                        else Item(v.toString())
                    )
                }
            }
            o.optJSONArray("points")?.let { a -> for (i in 0 until a.length()) e.points.add(a.optDouble(i).toFloat()) }
            return e
        }
    }
}

data class Page(var background: String = "#FFFFFF", val elements: MutableList<Element> = mutableListOf()) {
    fun toJson(): String = JSONObject()
        .put("schemaVersion", SCHEMA_VERSION)
        .put("background", background)
        .put("elements", JSONArray().also { a -> elements.forEach { a.put(it.toJson()) } })
        .toString()

    companion object {
        /** Parses and validates template or planner content. Unknown element types are skipped. */
        fun parse(json: String): Page {
            val o = try { JSONObject(json) } catch (e: Exception) { throw InvalidContent("Content is not valid JSON") }
            val version = o.optInt("schemaVersion", -1)
            if (version < 1) throw InvalidContent("Missing schemaVersion")
            if (version > SCHEMA_VERSION) throw InvalidContent("This template needs a newer version of the app")
            val array = o.optJSONArray("elements") ?: throw InvalidContent("Missing elements")
            if (array.length() > MAX_ELEMENTS) throw InvalidContent("Too many elements")
            val page = Page(o.optString("background", "#FFFFFF"))
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: throw InvalidContent("Element $i is not an object")
                val element = Element.fromJson(item, "e$i")
                if (element.type in ELEMENT_TYPES) page.elements.add(element)
            }
            return page
        }
    }
}

/** Snapshot-based undo/redo. Pages are a few KB, so whole snapshots are cheap and hard to get wrong. */
class UndoStack(private val limit: Int = 50) {
    private val undo = ArrayList<String>()
    private val redo = ArrayList<String>()

    /** Call with the state as it was before a change. */
    fun record(before: String) {
        undo.add(before)
        if (undo.size > limit) undo.removeAt(0)
        redo.clear()
    }

    fun undo(current: String): String? {
        if (undo.isEmpty()) return null
        redo.add(current)
        return undo.removeAt(undo.size - 1)
    }

    fun redo(current: String): String? {
        if (redo.isEmpty()) return null
        undo.add(current)
        return redo.removeAt(redo.size - 1)
    }
}
