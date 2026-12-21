package com.kan.coda

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/** SF Symbols 风格矢量图标（自绘路径，圆头线条），去掉安卓 Material 味 */
class IconView(c: Context, private val name: String, private var color: Int) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    fun setColor(col: Int) { color = col; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val s = minOf(w, h)
        paint.color = color; fill.color = color; paint.strokeWidth = s * 0.085f
        fun x(v: Float) = (w - s) / 2 + s * v
        fun y(v: Float) = (h - s) / 2 + s * v
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            canvas.drawLine(x(x1), y(y1), x(x2), y(y2), paint)
        fun circle(cx: Float, cy: Float, r: Float, filled: Boolean = false) =
            canvas.drawCircle(x(cx), y(cy), s * r, if (filled) fill else paint)
        fun path(filled: Boolean = false, block: Path.() -> Unit) {
            val p = Path(); p.block(); canvas.drawPath(p, if (filled) fill else paint)
        }
        when (name) {
            "house" -> { path { moveTo(x(.18f), y(.48f)); lineTo(x(.5f), y(.2f)); lineTo(x(.82f), y(.48f))
                moveTo(x(.28f), y(.42f)); lineTo(x(.28f), y(.8f)); lineTo(x(.72f), y(.8f)); lineTo(x(.72f), y(.42f)) } }
            "compass" -> { circle(.5f, .5f, .34f)
                path(true) { moveTo(x(.62f), y(.38f)); lineTo(x(.54f), y(.54f)); lineTo(x(.38f), y(.62f)); lineTo(x(.46f), y(.46f)); close() } }
            "music" -> { line(.62f, .22f, .62f, .68f); line(.62f, .22f, .82f, .3f)
                circle(.5f, .72f, .13f, true) }
            "heart" -> path { moveTo(x(.5f), y(.82f))
                cubicTo(x(.15f), y(.58f), x(.2f), y(.24f), x(.38f), y(.24f))
                cubicTo(x(.46f), y(.24f), x(.5f), y(.3f), x(.5f), y(.36f))
                cubicTo(x(.5f), y(.3f), x(.54f), y(.24f), x(.62f), y(.24f))
                cubicTo(x(.8f), y(.24f), x(.85f), y(.58f), x(.5f), y(.82f)) }
            "heartFill" -> path(true) { moveTo(x(.5f), y(.82f))
                cubicTo(x(.15f), y(.58f), x(.2f), y(.24f), x(.38f), y(.24f))
                cubicTo(x(.46f), y(.24f), x(.5f), y(.3f), x(.5f), y(.36f))
                cubicTo(x(.5f), y(.3f), x(.54f), y(.24f), x(.62f), y(.24f))
                cubicTo(x(.8f), y(.24f), x(.85f), y(.58f), x(.5f), y(.82f)); close() }
            "clock" -> { circle(.5f, .5f, .34f); line(.5f, .5f, .5f, .32f); line(.5f, .5f, .64f, .58f) }
            "puzzle" -> { canvas.drawRoundRect(x(.24f), y(.24f), x(.76f), y(.76f), s*.14f, s*.14f, paint)
                circle(.5f, .24f, .09f, true) }
            "gear" -> { circle(.5f, .5f, .13f)
                for (i in 0 until 8) { val a = Math.PI * i / 4
                    line(.5f + .24f * kotlin.math.cos(a).toFloat(), .5f + .24f * kotlin.math.sin(a).toFloat(),
                         .5f + .34f * kotlin.math.cos(a).toFloat(), .5f + .34f * kotlin.math.sin(a).toFloat()) } }
            "search" -> { circle(.44f, .44f, .26f); line(.63f, .63f, .82f, .82f) }
            "play" -> path(true) { moveTo(x(.34f), y(.24f)); lineTo(x(.78f), y(.5f)); lineTo(x(.34f), y(.76f)); close() }
            "pause" -> { line(.38f, .26f, .38f, .74f); line(.62f, .26f, .62f, .74f)
                paint.strokeWidth = s * .13f; line(.38f, .26f, .38f, .74f); line(.62f, .26f, .62f, .74f) }
            "next" -> { path(true) { moveTo(x(.24f), y(.28f)); lineTo(x(.58f), y(.5f)); lineTo(x(.24f), y(.72f)); close() }
                paint.strokeWidth = s * .11f; line(.7f, .28f, .7f, .72f) }
            "prev" -> { path(true) { moveTo(x(.76f), y(.28f)); lineTo(x(.42f), y(.5f)); lineTo(x(.76f), y(.72f)); close() }
                paint.strokeWidth = s * .11f; line(.3f, .28f, .3f, .72f) }
            "download" -> { line(.5f, .2f, .5f, .62f)
                path { moveTo(x(.34f), y(.48f)); lineTo(x(.5f), y(.64f)); lineTo(x(.66f), y(.48f))
                    moveTo(x(.24f), y(.78f)); lineTo(x(.76f), y(.78f)) } }
            "list" -> { for (i in 0..2) { val yy = .3f + i * .2f; circle(.26f, yy, .035f, true); line(.4f, yy, .8f, yy) } }
            "moon" -> path { moveTo(x(.72f), y(.68f))
                cubicTo(x(.5f), y(.78f), x(.26f), y(.64f), x(.26f), y(.44f))
                cubicTo(x(.26f), y(.28f), x(.38f), y(.18f), x(.52f), y(.16f))
                cubicTo(x(.4f), y(.3f), x(.42f), y(.52f), x(.56f), y(.62f))
                cubicTo(x(.62f), y(.66f), x(.68f), y(.68f), x(.72f), y(.68f)) }
            "share" -> { line(.5f, .62f, .5f, .22f)
                path { moveTo(x(.36f), y(.36f)); lineTo(x(.5f), y(.2f)); lineTo(x(.64f), y(.36f))
                    moveTo(x(.28f), y(.48f)); lineTo(x(.28f), y(.8f)); lineTo(x(.72f), y(.8f)); lineTo(x(.72f), y(.48f)) } }
            "plus" -> { line(.5f, .26f, .5f, .74f); line(.26f, .5f, .74f, .5f) }
            "chevron" -> path { moveTo(x(.4f), y(.28f)); lineTo(x(.62f), y(.5f)); lineTo(x(.4f), y(.72f)) }
            "shuffle" -> path { moveTo(x(.2f), y(.32f)); cubicTo(x(.45f), y(.32f), x(.55f), y(.68f), x(.74f), y(.68f))
                moveTo(x(.64f), y(.56f)); lineTo(x(.76f), y(.68f)); lineTo(x(.64f), y(.8f))
                moveTo(x(.2f), y(.68f)); cubicTo(x(.4f), y(.68f), x(.5f), y(.44f), x(.62f), y(.36f)) }
            "repeat" -> path { moveTo(x(.3f), y(.42f)); cubicTo(x(.3f), y(.3f), x(.4f), y(.26f), x(.52f), y(.26f)); lineTo(x(.72f), y(.26f))
                moveTo(x(.62f), y(.16f)); lineTo(x(.74f), y(.26f)); lineTo(x(.62f), y(.36f))
                moveTo(x(.7f), y(.58f)); cubicTo(x(.7f), y(.7f), x(.6f), y(.74f), x(.48f), y(.74f)); lineTo(x(.28f), y(.74f))
                moveTo(x(.38f), y(.64f)); lineTo(x(.26f), y(.74f)); lineTo(x(.38f), y(.84f)) }
            "car" -> { canvas.drawRoundRect(x(.18f), y(.42f), x(.82f), y(.66f), s*.1f, s*.1f, paint)
                path { moveTo(x(.3f), y(.42f)); lineTo(x(.38f), y(.28f)); lineTo(x(.62f), y(.28f)); lineTo(x(.7f), y(.42f)) }
                circle(.32f, .7f, .06f, true); circle(.68f, .7f, .06f, true) }
            "paint" -> { path { moveTo(x(.66f), y(.18f)); lineTo(x(.82f), y(.34f)); lineTo(x(.44f), y(.72f))
                lineTo(x(.3f), y(.76f)); lineTo(x(.34f), y(.62f)); close() } }
            "slider" -> { for (i in 0..2) { val xx = .3f + i * .2f; line(xx, .22f, xx, .78f); circle(xx, .38f + i * .14f, .07f, true) } }
            "wave" -> { for (i in 0..4) { val xx = .22f + i * .14f; val hh = listOf(.16f, .3f, .42f, .3f, .16f)[i]
                line(xx, .5f - hh / 2, xx, .5f + hh / 2) } }
            "disk" -> { canvas.drawRoundRect(x(.2f), y(.3f), x(.8f), y(.7f), s*.12f, s*.12f, paint)
                line(.2f, .52f, .8f, .52f); circle(.68f, .61f, .035f, true) }
            "cloud" -> path { moveTo(x(.3f), y(.72f)); cubicTo(x(.16f), y(.72f), x(.16f), y(.5f), x(.3f), y(.48f))
                cubicTo(x(.34f), y(.32f), x(.56f), y(.28f), x(.64f), y(.4f))
                cubicTo(x(.8f), y(.42f), x(.84f), y(.72f), x(.7f), y(.72f)); close() }
            "leaf" -> path { moveTo(x(.76f), y(.24f)); cubicTo(x(.44f), y(.24f), x(.26f), y(.42f), x(.26f), y(.74f))
                cubicTo(x(.58f), y(.74f), x(.76f), y(.56f), x(.76f), y(.24f))
                moveTo(x(.26f), y(.74f)); cubicTo(x(.4f), y(.56f), x(.56f), y(.42f), x(.72f), y(.3f)) }
            "info" -> { circle(.5f, .5f, .34f); circle(.5f, .36f, .04f, true); line(.5f, .48f, .5f, .68f) }
            "person" -> { circle(.5f, .38f, .15f)
                path { moveTo(x(.26f), y(.8f)); cubicTo(x(.3f), y(.62f), x(.7f), y(.62f), x(.74f), y(.8f)) } }
            "image" -> { canvas.drawRoundRect(x(.18f), y(.24f), x(.82f), y(.76f), s*.1f, s*.1f, paint)
                circle(.36f, .4f, .06f, true)
                path { moveTo(x(.2f), y(.72f)); lineTo(x(.44f), y(.5f)); lineTo(x(.58f), y(.62f))
                    lineTo(x(.68f), y(.54f)); lineTo(x(.8f), y(.72f)) } }
            else -> circle(.5f, .5f, .3f)
        }
    }
}
