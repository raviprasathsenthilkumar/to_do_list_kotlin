package com.ravi.planner.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.LruCache
import com.ravi.planner.data.Element
import com.ravi.planner.data.PAGE_H
import com.ravi.planner.data.PAGE_W
import com.ravi.planner.data.Page
import java.io.File

/** Draws a page in logical units. Editor, previews and gallery export share it, so they always match. */
class PageRenderer(private val imageDir: File) {
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Paint(Paint.ANTI_ALIAS_FLAG)
    private val images = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    /** Top of each list row from the last draw, used for tap detection. */
    val rowTops = HashMap<String, FloatArray>()

    fun draw(canvas: Canvas, page: Page) {
        shape.style = Paint.Style.FILL
        shape.color = parseColor(page.background, Color.WHITE)
        canvas.drawRect(0f, 0f, PAGE_W, PAGE_H, shape)
        page.elements.forEach { draw(canvas, it) }
    }

    fun toBitmap(page: Page, width: Int): Bitmap {
        val scale = width / PAGE_W
        val bitmap = Bitmap.createBitmap(width, (PAGE_H * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        draw(canvas, page)
        return bitmap
    }

    private fun draw(canvas: Canvas, e: Element) {
        val color = parseColor(e.color, Color.DKGRAY)
        text.color = color
        text.typeface = Typeface.create(e.font, Typeface.NORMAL)
        text.textSize = e.size
        when (e.type) {
            "text" -> e.h = paragraph(canvas, e.text, e.x, e.y, e.w)
            "checklist", "bullets", "numbered", "schedule" -> list(canvas, e, color)
            "habit" -> habit(canvas, e, color)
            "sticker" -> {
                text.textSize = e.h * 0.8f
                canvas.drawText(e.text, e.x, e.y + e.h * 0.75f, text)
            }
            "image" -> image(canvas, e)
            "drawing" -> drawing(canvas, e, color)
        }
    }

    /** Wrapped text. Returns the height used. */
    private fun paragraph(canvas: Canvas, value: String, x: Float, y: Float, width: Float): Float {
        @Suppress("DEPRECATION")
        val layout = StaticLayout(value, text, width.toInt().coerceAtLeast(1), Layout.Alignment.ALIGN_NORMAL, 1f, 0f, false)
        canvas.save()
        canvas.translate(x, y)
        layout.draw(canvas)
        canvas.restore()
        return layout.height.toFloat()
    }

    private fun title(canvas: Canvas, e: Element): Float {
        if (e.text.isEmpty()) return e.y
        text.isFakeBoldText = true
        val used = paragraph(canvas, e.text, e.x, e.y, e.w)
        text.isFakeBoldText = false
        return e.y + used + e.size * 0.3f
    }

    private fun list(canvas: Canvas, e: Element, color: Int) {
        var y = title(canvas, e)
        val indent = if (e.type == "schedule") 0f else e.size * 1.5f
        val tops = FloatArray(e.items.size)
        rowTops[e.id] = tops
        e.items.forEachIndexed { index, item ->
            val top = y
            tops[index] = top
            when (e.type) {
                "checklist" -> checkbox(canvas, RectF(e.x, top + e.size * 0.2f, e.x + e.size * 0.85f, top + e.size * 1.05f), item.done, color)
                "bullets" -> canvas.drawText("•", e.x + e.size * 0.3f, top + e.size * 0.95f, text)
                "numbered" -> canvas.drawText("${index + 1}.", e.x, top + e.size * 0.95f, text)
            }
            text.isStrikeThruText = item.done && e.type == "checklist"
            val used = paragraph(canvas, item.text.ifEmpty { " " }, e.x + indent, top, e.w - indent)
            text.isStrikeThruText = false
            y += maxOf(used, e.size * 1.4f) + e.size * 0.15f
            shape.style = Paint.Style.STROKE
            shape.strokeWidth = 1.5f
            shape.color = Color.argb(50, 0, 0, 0)
            canvas.drawLine(e.x + indent, y - e.size * 0.08f, e.x + e.w, y - e.size * 0.08f, shape)
        }
        e.h = maxOf(y - e.y, e.size)
    }

    private fun checkbox(canvas: Canvas, box: RectF, done: Boolean, color: Int) {
        shape.color = color
        shape.strokeWidth = 3f
        shape.style = if (done) Paint.Style.FILL else Paint.Style.STROKE
        canvas.drawRoundRect(box, 6f, 6f, shape)
    }

    private fun habit(canvas: Canvas, e: Element, color: Int) {
        var y = title(canvas, e)
        val cell = e.w * 0.6f / 7
        val start = e.x + e.w * 0.4f
        text.textSize = e.size * 0.7f
        "MTWTFSS".forEachIndexed { d, letter -> canvas.drawText(letter.toString(), start + d * cell + cell * 0.3f, y + e.size * 0.7f, text) }
        y += e.size
        val tops = FloatArray(e.items.size)
        rowTops[e.id] = tops
        e.items.forEachIndexed { index, item ->
            tops[index] = y
            text.textSize = e.size
            val used = paragraph(canvas, item.text.ifEmpty { " " }, e.x, y, e.w * 0.38f)
            shape.color = color
            shape.strokeWidth = 3f
            for (d in 0 until 7) {
                shape.style = if (item.days and (1 shl d) != 0) Paint.Style.FILL else Paint.Style.STROKE
                canvas.drawCircle(start + d * cell + cell / 2, y + e.size * 0.65f, minOf(cell, e.size) * 0.35f, shape)
            }
            y += maxOf(used, e.size * 1.4f) + e.size * 0.2f
        }
        e.h = maxOf(y - e.y, e.size)
    }

    private fun image(canvas: Canvas, e: Element) {
        val bitmap = images.get(e.src) ?: BitmapFactory.decodeFile(File(imageDir, e.src).path)?.also { images.put(e.src, it) }
        val dst = RectF(e.x, e.y, e.x + e.w, e.y + e.h)
        if (bitmap != null) {
            shape.style = Paint.Style.FILL
            shape.color = Color.BLACK
            canvas.drawBitmap(bitmap, null, dst, shape)
        } else {
            shape.style = Paint.Style.STROKE
            shape.color = Color.GRAY
            canvas.drawRect(dst, shape)
            text.textSize = 32f
            canvas.drawText("Image not on this device", e.x + 16, e.y + 48, text)
        }
    }

    private fun drawing(canvas: Canvas, e: Element, color: Int) {
        if (e.points.size < 2) return
        val path = Path()
        path.moveTo(e.x + e.points[0], e.y + e.points[1])
        var i = 2
        while (i + 1 < e.points.size) {
            path.lineTo(e.x + e.points[i], e.y + e.points[i + 1])
            i += 2
        }
        shape.style = Paint.Style.STROKE
        shape.strokeWidth = (e.size / 5).coerceAtLeast(3f)
        shape.strokeCap = Paint.Cap.ROUND
        shape.strokeJoin = Paint.Join.ROUND
        shape.color = color
        canvas.drawPath(path, shape)
        shape.strokeCap = Paint.Cap.BUTT
    }

    private fun parseColor(value: String, fallback: Int): Int =
        try { Color.parseColor(value) } catch (e: IllegalArgumentException) { fallback }
}
