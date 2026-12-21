package com.jarvis.assistant.ui.teams
import android.graphics.*
import android.view.View

internal class ReelWave(c:android.content.Context):View(c){
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG)
    private val peaks=FloatArray(86)
    private var accent=Color.WHITE
    private var start=0f
    private var end=0f
    fun update(pcm:ByteArray?,shots:List<Shot>,index:Int,tint:Int){
        accent=tint
        val length=shots.sumOf{it.ms}.coerceAtLeast(1L)
        start=shots.take(index).sumOf{it.ms}.toFloat()/length
        end=start+(shots.getOrNull(index)?.ms ?: 0L).toFloat()/length
        peaks.fill(0f)
        if(pcm!=null) for(i in 1 until pcm.size step 48){
            val bar=(i*peaks.size/(48*length)).toInt().coerceAtMost(peaks.lastIndex)
            peaks[bar]=maxOf(peaks[bar],kotlin.math.abs(pcm[i].toInt())/128f)
        }
        contentDescription=if(pcm==null)"Timeline" else "Narration waveform"
        invalidate()
    }
    override fun onDraw(c:Canvas){
        val step=width.toFloat()/peaks.size
        val y=height*.48f
        for(i in peaks.indices){
            val x=i*step
            pen.color=if(x>=width*start && x<width*end) accent else 0xff54647b.toInt()
            val h=2f+peaks[i]*y
            c.drawRoundRect(x,y-h,x+step*.62f,y+h,4f,4f,pen)
        }
        pen.color=accent
        c.drawRoundRect(start*width,height*.93f,end*width,height.toFloat(),4f,4f,pen)
    }
}