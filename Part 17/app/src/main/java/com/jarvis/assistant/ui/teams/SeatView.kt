package com.jarvis.assistant.ui.teams

import android.content.Context
import android.graphics.*
import android.view.View
import android.widget.FrameLayout
import kotlin.math.*
import com.jarvis.assistant.background.JarvisConversationService as Live

class SeatView(context:Context,val seat:TeamRoster.Seat,val hero:Boolean=false):View(context){
    private val id=TeamRoster.seats(TeamRoster.ALL).indexOf(seat)
    private val hue=when(seat.name) {
        "Alex"->197f; "Max"->29f; "Nisha"->276f; "Ira"->155f
        else->(id*137.51f+177f)%360f
    }
    val tint=Color.HSVToColor(floatArrayOf(hue,.7f,1f))
    private val jade=Color.rgb(60,251,188)
    private val dark=Color.HSVToColor(floatArrayOf((hue+34)%360,.98f,.48f))
    private val p=Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign=Paint.Align.CENTER;typeface=Typeface.DEFAULT_BOLD }
    private val facet=Path().apply {
        when(id%4){
            0->{moveTo(-.2f,.15f);cubicTo(-.88f,-.18f,-.39f,-.75f,.59f,-.87f);quadTo(.08f,-.48f,-.2f,.15f)}
            1->{moveTo(-.55f,.24f);lineTo(-.5f,-.45f);lineTo(.62f,-.9f);lineTo(.24f,-.04f)}
            2->{moveTo(0f,.24f);quadTo(-.64f,-.28f,0f,-1f);quadTo(.56f,-.34f,0f,.24f)}
            else->{addOval(-.35f,-.96f,.33f,.48f,Path.Direction.CW);addOval(-.28f,-.75f,.27f,.34f,Path.Direction.CCW)}
        }
        close()
    }
    private val shine=LinearGradient(-.47f,-.79f,.42f,.08f,intArrayOf(dark,tint,Color.WHITE,tint,dark),
        floatArrayOf(0f,.36f,.48f,.61f,1f),Shader.TileMode.CLAMP)
    private fun light(color:Int)=RadialGradient(0f,0f,1.4f,color and 0x66ffffff,Color.TRANSPARENT,Shader.TileMode.CLAMP)
    private val glow=light(tint)
    private val green=light(jade)
    var focusSeat=false
        set(v){field=v;isSelected=v;invalidate()}
    var heard=false
        set(v){field=v;invalidate()}
    var level=0f
        set(v){field=v;invalidate()}
    var listening=false
        set(v){field=v;invalidate()}
    init { isFocusable=true;contentDescription="Ask ${seat.name}, ${seat.team} ${seat.role}" }
    override fun onDraw(c:Canvas){
        val time=(android.os.SystemClock.uptimeMillis()%360000L)/1000f
        val textSpace=if(hero) 0f else min(height*.24f,14f*resources.displayMetrics.density)
        val r=min(width.toFloat(),height-textSpace)*(if(hero) .345f else .36f)
        if(r<1f)return
        val amplitude=if(listening) Live.audioLevel.value.coerceIn(.05f,1f) else level
        c.save()
        c.translate(width*.5f,(height-textSpace)*.5f)
        c.scale(r,r)
        p.style=Paint.Style.FILL
        p.shader=if(listening) green else glow
        c.drawCircle(0f,0f,1.39f,p)
        p.shader=null
        if(hero || focusSeat){
            p.color=if(listening) jade else tint
            p.strokeWidth=.018f
            p.style=Paint.Style.STROKE
            c.drawCircle(0f,0f,1.07f,p)
            if(hero){
                c.save()
                repeat(96){i->
                    val h=.03f+amplitude*(.07f+.19f*abs(sin(i*.74f+time*8)))
                    p.alpha=if(i%3==0) 230 else 140
                    c.drawLine(0f,1.12f,0f,1.12f+h,p)
                    c.rotate(3.75f)
                }
                c.restore()
            }
        }
        p.alpha=255
        if(listening){
            p.color=jade
            p.strokeWidth=.035f
            for(i in -16..16){
                val h=.045f+amplitude*abs(sin(i*.52f+time*5))*(.7f-abs(i)*.035f)
                c.drawLine(i*.05f,-h,i*.05f,h,p)
            }
        }else{
            c.rotate((id*47%360).toFloat()+if(hero||level>0) time*9f else 0f)
            val blades=2+id/4
            repeat(blades){
                p.style=Paint.Style.FILL
                p.shader=shine
                p.alpha=222
                c.drawPath(facet,p)
                p.shader=null
                p.color=Color.WHITE
                p.alpha=165
                p.strokeWidth=.012f
                p.style=Paint.Style.STROKE
                c.drawPath(facet,p)
                c.rotate(360f/blades)
            }
            p.style=Paint.Style.FILL
            p.shader=shine
            p.alpha=255
            c.drawCircle(0f,0f,.19f+(id%3)*.04f,p)
            p.shader=null
        }
        c.restore()
        if(!hero){
            p.style=Paint.Style.FILL
            p.color=if(heard) jade else if(focusSeat) tint else Color.WHITE
            p.textSize=textSpace*.88f
            p.textSize*=min(1f,(width-3f)/p.measureText(seat.name).coerceAtLeast(1f))
            c.drawText(seat.name,width*.5f,height-2f,p)
        }
        if(hero || level>0f) postInvalidateDelayed(33)
    }
}

internal class Orbit(context:Context,private val seats:List<SeatView>,val core:FrameLayout):FrameLayout(context){
    private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=0x4463D0FF;style=Paint.Style.STROKE;strokeWidth=2f }
    init { setWillNotDraw(false);addView(core);seats.forEach { addView(it) } }
    override fun onDraw(c:Canvas){
        super.onDraw(c)
        c.drawOval(width*.082f,height*.082f,width*.918f,height*.918f,pen)
        if(seats.size>16)c.drawOval(width*.225f,height*.225f,width*.775f,height*.775f,pen)
    }
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        val many=seats.size>16
        val short=min(width,height)
        fun place(v:View,x:Float,y:Float,w:Int,h:Int){
            v.measure(MeasureSpec.makeMeasureSpec(w,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(h,MeasureSpec.EXACTLY))
            val left=x.toInt()-w/2;val top=y.toInt()-h/2
            v.layout(left,top,left+w,top+h)
        }
        val size=(short*(if(many) .39f else .62f)).toInt()
        place(core,width*.5f,height*.5f,size,size)
        seats.forEachIndexed { i,v->
            val inner=many && i>=19
            val n=if(!many) seats.size else if(inner) seats.size-19 else 19
            val a=(i-(if(inner)19 else 0))*2*PI/n-PI/2
            val d=if(inner) .275f else .418f
            val w=(short*min(.16f,5f*d/n)).toInt()
            place(v,width*(.5f+d*cos(a).toFloat()),height*(.5f+d*sin(a).toFloat()),w,min((height*.165f).toInt(),(w*1.16f).toInt()))
        }
    }
}
