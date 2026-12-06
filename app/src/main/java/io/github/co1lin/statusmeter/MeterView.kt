package io.github.co1lin.statusmeter

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.view.View
import kotlin.math.ceil
import kotlin.math.max

/**
 * Two stacked lines, up to two columns:
 *
 *     ↑ 120K  C 23%
 *     ↓ 3.4M  M 62%
 *
 * Column widths come from the widest possible text, not the current text, so the meter never
 * jiggles as numbers change.
 */
class MeterView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        fontFeatureSettings = "'tnum'"
    }

    /** Each column is (top line, bottom line). */
    private var columns: List<Pair<String, String>> = emptyList()
    private var templates: List<String> = emptyList()
    private var lineFactor = 0.88f
    private val gapPx get() = paint.textSize * 0.55f

    fun configure(textSizePx: Float, lineSpacing: Float, dark: Boolean, templates: List<String>) {
        paint.textSize = textSizePx
        paint.color = if (dark) Color.BLACK else Color.WHITE
        // A soft halo keeps the text readable when the status bar is the "wrong" colour.
        paint.setShadowLayer(textSizePx * 0.12f, 0f, 0f, if (dark) 0x99FFFFFF.toInt() else 0x99000000.toInt())
        lineFactor = lineSpacing
        this.templates = templates
        requestLayout()
        invalidate()
    }

    fun setTemplates(t: List<String>) {
        if (t == templates) return
        templates = t
        requestLayout()
        invalidate()
    }

    /** Width the view would take with these column templates, padding included. */
    fun widthFor(t: List<String>): Int {
        var w = 0f
        for (s in t) w += ceil(cellWidth(s))
        if (t.size > 1) w += gapPx * (t.size - 1)
        return ceil(w).toInt() + ceil(paint.textSize * 0.2f).toInt() * 2
    }

    fun setColumns(cols: List<Pair<String, String>>) {
        columns = cols
        invalidate()
    }

    /** A cell is "label\tvalue": label flush left, value flush right, a thin space between. */
    private fun cellWidth(cell: String): Float {
        val tab = cell.indexOf('\t')
        if (tab < 0) return paint.measureText(cell)
        return paint.measureText(cell, 0, tab) + paint.textSize * 0.2f + paint.measureText(cell, tab + 1, cell.length)
    }

    private fun drawCell(canvas: Canvas, cell: String, x: Float, w: Float, y: Float) {
        val tab = cell.indexOf('\t')
        if (tab < 0) {
            canvas.drawText(cell, x + w - paint.measureText(cell), y, paint)
            return
        }
        canvas.drawText(cell, 0, tab, x, y, paint)
        canvas.drawText(cell, tab + 1, cell.length, x + w - paint.measureText(cell, tab + 1, cell.length), y, paint)
    }

    private fun columnWidth(i: Int): Float =
        max(cellWidth(templates.getOrElse(i) { "" }), columns.getOrNull(i)?.let {
            max(cellWidth(it.first), cellWidth(it.second))
        } ?: 0f)

    private fun lineHeight(): Float = (paint.fontMetrics.descent - paint.fontMetrics.ascent) * lineFactor

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val n = templates.size
        var w = 0f
        for (i in 0 until n) w += ceil(columnWidth(i))
        if (n > 1) w += gapPx * (n - 1)
        val pad = ceil(paint.textSize * 0.2f).toInt() // room for the shadow halo
        setMeasuredDimension(
            ceil(w).toInt() + pad * 2,
            resolveSize(ceil(lineHeight() * 2).toInt() + pad * 2, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val fm = paint.fontMetrics
        val lh = lineHeight()
        // Centre the two-line block vertically; position each baseline inside its line box.
        val top = (height - lh * 2) / 2f
        val inset = ((fm.descent - fm.ascent) - lh) / 2f
        val base1 = top - fm.ascent - inset
        val base2 = base1 + lh
        var x = ceil(paint.textSize * 0.2f)
        for ((i, col) in columns.withIndex()) {
            val w = columnWidth(i)
            drawCell(canvas, col.first, x, w, base1)
            drawCell(canvas, col.second, x, w, base2)
            x += w + gapPx
        }
    }
}
