package com.ravi.planner.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.ravi.planner.data.Element
import com.ravi.planner.data.MAX_ELEMENTS
import com.ravi.planner.data.PAGE_H
import com.ravi.planner.data.PAGE_W
import com.ravi.planner.data.Page
import java.io.File
import java.util.UUID

/** The editing surface: select, drag, resize from the corner handle, tick boxes and draw freehand. */
class CanvasView(context: Context, imageDir: File) : View(context) {
    val renderer = PageRenderer(imageDir)
    var page = Page()
        set(value) { field = value; selected = null; invalidate() }
    var selected: Element? = null
        set(value) { field = value; onSelect(value); invalidate() }
    var drawMode = false
        set(value) { field = value; selected = null }
    var penColor = "#1E3A8A"

    var onSelect: (Element?) -> Unit = {}
    /** Called once before a gesture or tap modifies the page, for undo. */
    var onBeforeChange: () -> Unit = {}
    var onChanged: () -> Unit = {}
    var onEditRequest: (Element) -> Unit = {}

    private val outline = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var scale = 1f
    private var offsetX = 0f
    private var offsetY = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var moving = false
    private var resizing = false
    private var changed = false
    private var wasSelected = false
    private var stroke: Element? = null

    override fun onDraw(canvas: Canvas) {
        scale = minOf(width / PAGE_W, height / PAGE_H)
        offsetX = (width - PAGE_W * scale) / 2
        offsetY = (height - PAGE_H * scale) / 2
        canvas.drawColor(Color.parseColor("#D9D9DE"))
        canvas.save()
        canvas.translate(offsetX, offsetY)
        canvas.scale(scale, scale)
        canvas.clipRect(0f, 0f, PAGE_W, PAGE_H)
        renderer.draw(canvas, page)
        selected?.let { e ->
            outline.style = Paint.Style.STROKE
            outline.color = Color.parseColor("#4F46E5")
            outline.strokeWidth = 4f
            outline.pathEffect = DashPathEffect(floatArrayOf(14f, 8f), 0f)
            canvas.drawRect(e.x - 8, e.y - 8, e.x + e.w + 8, e.y + e.h + 8, outline)
            outline.pathEffect = null
            outline.style = Paint.Style.FILL
            canvas.drawCircle(e.x + e.w + 8, e.y + e.h + 8, 22f, outline)
        }
        canvas.restore()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = (event.x - offsetX) / scale
        val y = (event.y - offsetY) / scale
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y; lastX = x; lastY = y
                moving = false; changed = false; resizing = false
                if (drawMode && page.elements.size < MAX_ELEMENTS) {
                    onBeforeChange()
                    stroke = Element(UUID.randomUUID().toString(), "drawing", 0f, 0f, size = 30f, color = penColor,
                        points = mutableListOf(x, y)).also { page.elements.add(it) }
                } else if (!drawMode) {
                    val current = selected
                    resizing = current != null && near(x, y, current.x + current.w + 8, current.y + current.h + 8)
                    if (!resizing) {
                        val hit = page.elements.lastOrNull { contains(it, x, y) }
                        wasSelected = hit != null && hit === current
                        selected = hit
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val s = stroke
                if (s != null) {
                    s.points.add(x); s.points.add(y)
                } else {
                    val e = selected ?: return true
                    if (!moving && Math.hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) < slop) return true
                    if (!moving) { onBeforeChange(); moving = true; changed = true }
                    if (resizing) {
                        e.scale((x - e.x).coerceAtLeast(40f) / e.w)
                    } else {
                        e.x = (e.x + x - lastX).coerceIn(-e.w / 2, PAGE_W - e.w / 2)
                        e.y = (e.y + y - lastY).coerceIn(-e.h / 2, PAGE_H - e.h / 2)
                    }
                    lastX = x; lastY = y
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val s = stroke
                if (s != null) {
                    if (s.points.size < 4) page.elements.remove(s) else normalise(s)
                    stroke = null
                    onChanged()
                } else if (changed) {
                    onChanged()
                } else if (event.actionMasked == MotionEvent.ACTION_UP && !resizing) {
                    selected?.let { tap(it, x, y) }
                }
                invalidate()
            }
        }
        return true
    }

    /** A tap ticks a box or a habit day; a second tap on a selected text block edits it. */
    private fun tap(e: Element, x: Float, y: Float) {
        if (e.type == "checklist" && x < e.x + e.size * 1.5f) {
            val row = rowAt(e, y) ?: return
            onBeforeChange(); e.items[row].done = !e.items[row].done; onChanged()
        } else if (e.type == "habit" && x >= e.x + e.w * 0.4f) {
            val row = rowAt(e, y) ?: return
            val day = ((x - e.x - e.w * 0.4f) / (e.w * 0.6f / 7)).toInt().coerceIn(0, 6)
            onBeforeChange(); e.items[row].days = e.items[row].days xor (1 shl day); onChanged()
        } else if (wasSelected && e.type !in setOf("image", "drawing", "sticker")) {
            onEditRequest(e)
        }
    }

    private fun rowAt(e: Element, y: Float): Int? =
        renderer.rowTops[e.id]?.indexOfLast { it <= y }?.takeIf { it >= 0 && it < e.items.size }

    /** Turns absolute stroke points into an element box with relative points. */
    private fun normalise(s: Element) {
        val xs = s.points.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = s.points.filterIndexed { i, _ -> i % 2 == 1 }
        val left = xs.min()
        val top = ys.min()
        s.x = left; s.y = top
        s.w = (xs.max() - left).coerceAtLeast(20f)
        s.h = (ys.max() - top).coerceAtLeast(20f)
        for (i in s.points.indices) s.points[i] = s.points[i] - if (i % 2 == 0) left else top
    }

    private fun contains(e: Element, x: Float, y: Float) = x >= e.x - 8 && x <= e.x + e.w + 8 && y >= e.y - 8 && y <= e.y + e.h + 8

    private fun near(x: Float, y: Float, cx: Float, cy: Float) = Math.abs(x - cx) < 50 && Math.abs(y - cy) < 50
}
