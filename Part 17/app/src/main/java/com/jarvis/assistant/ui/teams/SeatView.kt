package com.jarvis.assistant.ui.teams

import android.content.Context
import android.graphics.*
import android.view.View
import kotlin.math.*

/** Compact, touchable portrait. Only the speaker invalidates during playback. */
class SeatView(context: Context, val seat: TeamRoster.Seat) : View(context) {
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val seed = seat.name.hashCode() and 0xffff
    private val hue = when (seat.team) {
        TeamRoster.CODE -> 249
        TeamRoster.VIDEO -> 164
        else -> 24
    } + seed % 34
    val tint = Color.HSVToColor(floatArrayOf(hue.toFloat(), .52f, 1f))
    private val skin = Color.HSVToColor(floatArrayOf(18f + seed%14, .26f + seed%22/100f, .98f - seed%27/100f))
    private val hair = Color.rgb(23 + seed%49, 21 + seed%20, 39 + seed%31)
    private val scale = resources.displayMetrics.density
    var focusSeat = false
        set(value) { field = value; isSelected = value; invalidate() }
    var heard = false
        set(value) { field = value; invalidate() }
    var level = 0f
        set(value) { field = value; invalidate() }

    init {
        isFocusable = true
        contentDescription = "Ask ${seat.name}, ${seat.team} ${seat.role}"
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val x = width / 2f
        val textH = min(13f*scale,height*.24f)
        val y = (height - textH - scale) / 2f
        val r = min(x*.66f,y*.73f)
        if (r < 1f) return
        brush.style = Paint.Style.FILL
        brush.color = if (focusSeat || isPressed) Color.rgb(32,53,81) else Color.rgb(15,28,49)
        canvas.drawRoundRect(scale,scale,width-scale,height-scale,12*scale,12*scale,brush)
        if (focusSeat) {
            brush.style = Paint.Style.STROKE
            brush.strokeWidth = scale * 1.55f
            brush.color = tint
            canvas.drawCircle(x,y,r*1.09f,brush)
            if (level > 0f) {
                brush.alpha = 110
                brush.strokeWidth = r*.13f
                canvas.drawCircle(x,y,r*(1.16f+.14f*level),brush)
                brush.alpha = 255
                brush.strokeWidth = 1.6f*scale
                for (i in -2..2) {
                    val bar = r * (.05f + level * (.16f + .26f * abs(cos(i*1.4f+level*3f))))
                    val bx = x + (if (i < 0) -1 else 1) * (x*.73f + abs(i)*2.4f*scale)
                    canvas.drawLine(bx,y-bar,bx,y+bar,brush)
                }
            }
            brush.style = Paint.Style.FILL
        }
        brush.color = tint
        canvas.drawCircle(x,y,r,brush)
        canvas.save()
        canvas.translate(x,y)
        canvas.scale(r,r)
        brush.color = hair
        canvas.drawOval(-.64f,-.92f,.64f,if(seed%2==0) .60f else .1f,brush)
        brush.color = skin
        canvas.drawOval(-.51f,-.68f,.51f,.61f,brush)
        brush.color = hair
        canvas.rotate((seed%41-20).toFloat(),0f,-.56f)
        canvas.drawOval(-.56f,-.82f,.53f,-.40f,brush)
        canvas.rotate(-(seed%41-20).toFloat(),0f,-.56f)
        for (side in listOf(-1,1)) {
            canvas.drawCircle(side*.205f,-.04f,.061f,brush)
            if (seed%3 == 0) {
                brush.style = Paint.Style.STROKE
                brush.strokeWidth = .035f
                canvas.drawCircle(side*.205f,-.04f,.174f,brush)
                brush.style = Paint.Style.FILL
            }
        }
        canvas.drawOval(-.135f,.265f,.135f,.307f + level*.13f,brush)
        canvas.restore()
        brush.color = if (focusSeat) tint else Color.WHITE
        brush.textSize = textH*.94f
        if (brush.measureText(seat.name)>width-4*scale)
            brush.textSize *= (width-4*scale).coerceAtLeast(1f)/brush.measureText(seat.name)
        canvas.drawText(seat.name,x,height-4*scale,brush)
        if (heard) {
            brush.color = tint
            canvas.drawCircle(width-7*scale,7*scale,2.5f*scale,brush)
        }
    }
}
