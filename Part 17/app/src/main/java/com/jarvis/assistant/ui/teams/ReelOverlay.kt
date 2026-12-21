package com.jarvis.assistant.ui.teams

import android.graphics.*
import android.text.*
import android.text.style.ForegroundColorSpan
import androidx.media3.effect.BitmapOverlay

internal data class ReelStyle(val accent:Int=0xFF5DFFDF.toInt(),val pulse:Boolean=true,val brand:String="",val uhd:Boolean=false,val fade:Boolean=false,val grade:Int=0)

/** One reusable canvas for the entire composition, including cuts between videos. */
internal class ReelOverlay(shots:List<Shot>,pcm:ByteArray?,private val style:ReelStyle):BitmapOverlay() {
    private val energy=pcm?.let { ReelPlan.levels(it) }.orEmpty()
    private val duration=shots.sumOf { it.ms }
    private val pages=buildList<List<ReelPlan.Word>> {
        var offset=0L
        shots.forEach { shot ->
            ReelPlan.words(shot.caption,offset,offset+shot.ms,energy).chunked(4).forEach { add(it) }
            offset+=shot.ms
        }
    }
    private val bitmap by lazy { Bitmap.createBitmap(if(style.uhd)2160 else 1080,if(style.uhd)3840 else 1920,Bitmap.Config.ARGB_8888) }
    private val pen=TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface=Typeface.DEFAULT_BOLD
        textLocale=java.util.Locale("te","IN")
    }
    private var last=-1L
    override fun getBitmap(presentationTimeUs:Long):Bitmap {
        val t=presentationTimeUs/1000L
        val page=pages.indexOfFirst { t>=it.first().start && t<it.last().end }
        val words=pages.getOrNull(page).orEmpty()
        val active=words.indexOfFirst { t in it.start until it.end }
        val level=if(style.pulse) ((energy.getOrNull((t/20).toInt()) ?: 0)/360).coerceIn(0,8) else 0
        val intro=if(page==0) ((t-words.first().start)/40).coerceIn(0L,5L) else 5L
        val closing=style.brand.isNotBlank() && t>=duration-1500
        val key=((((page+1L)*8+active+1)*10+level)*10+intro)*2+(if(closing) 1 else 0)
        if(last==key) return bitmap
        last=key
        bitmap.eraseColor(Color.TRANSPARENT)
        val canvas=Canvas(bitmap).apply { if(style.uhd) scale(2f,2f) }
        if(words.isNotEmpty()) {
            val phrase=SpannableStringBuilder()
            words.forEachIndexed { i,w ->
                if(i!=0) phrase.append(" ")
                val at=phrase.length
                phrase.append(w.text)
                if(i==active) phrase.setSpan(ForegroundColorSpan(style.accent),at,phrase.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            pen.color=Color.WHITE
            pen.textSize=if(page==0) 74f else 62f
            fun layout()=StaticLayout.Builder.obtain(phrase,0,phrase.length,pen,826)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(true).build()
            var lines=layout()
            while(lines.height>420 && pen.textSize>30) { pen.textSize-=4f;lines=layout() }
            canvas.save()
            canvas.translate(96f,1450f-lines.height+(5-intro)*6f)
            canvas.drawRoundRect(-20f,-12f,846f,lines.height+16f,32f,32f,Paint().apply{color=0xDB081226.toInt()})
            lines.draw(canvas)
            canvas.restore()
        }
        if(style.pulse && energy.isNotEmpty()) {
            pen.color=style.accent
            for(i in -2..2) {
                val x=507f+i*23
                val h=6f+level*(5-kotlin.math.abs(i))*1.35f
                canvas.drawRoundRect(x-7,1550f-h,x+7,1550f+h,8f,8f,pen)
            }
        }
        if(style.brand.isNotBlank()){
            pen.textSize=if(closing) 66f else 39f
            pen.color=style.accent
            val label=TextUtils.ellipsize(style.brand,pen,800f,TextUtils.TruncateAt.END).toString()
            val x=if(closing) 510f-pen.measureText(label)/2 else 92f
            val y=if(closing) 780f else 302f
            canvas.drawRoundRect(x-22,y-pen.textSize-13,x+pen.measureText(label)+22,y+31,28f,28f,Paint().apply {color=0xDE06152B.toInt()})
            canvas.drawText(label,x,y,pen)
        }
        return bitmap
    }
}
