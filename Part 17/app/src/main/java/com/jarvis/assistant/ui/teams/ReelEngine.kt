package com.jarvis.assistant.ui.teams

import android.content.*
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.text.*
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.*
import androidx.media3.transformer.*
import com.google.common.collect.ImmutableList
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.network.GeminiLiveWebSocket
import java.io.*
import java.nio.*
import kotlin.math.*
import kotlinx.coroutines.*
import okhttp3.*
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class Shot(val uri:Uri,val caption:String,val source:String,val ms:Long,val photo:Boolean=false,val motion:Int=0,val startX:Float=0f,val endX:Float=0f)
internal object ReelEngine {
    private val client=OkHttpClient.Builder().callTimeout(90,TimeUnit.SECONDS).followRedirects(false).build()
    fun length(c:Context,uri:Uri,maxMs:Long=6000L):Long {
        val m=MediaMetadataRetriever()
        return try {
            m.setDataSource(c,uri)
            require(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)=="yes") { "Video required" }
            val duration=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            require(duration>=1500) { "Clip too short" }
            minOf(maxMs,duration)
        } finally { m.release() }
    }
    private fun request(url:String)=client.newCall(Request.Builder().url(url)
        .header("User-Agent","JarvisReels/1.0 (https://github.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-)").build()).execute()

    private fun searchTerm(topic:String):String {
        if(topic.trim() in setOf("హనుమంతుడి","హనుమంతుడు","హనుమాన్","హనుమంతుని","ఆంజనేయుడు","ఆంజనేయుడి")) return "Hanuman"
        if(topic.none { it in '\u0C00'..'\u0C7F' }) return topic
        val url="https://te.wikipedia.org/w/api.php?action=query&format=json&formatversion=2&redirects=1&prop=langlinks&lllang=en&titles="+Uri.encode(topic.take(100).replace(Regex("ుడి$"),"ుడు"))
        return try {
            request(url).use { res ->
                if(!res.isSuccessful) return topic
                JSONObject(res.body!!.string()).optJSONObject("query")?.optJSONArray("pages")?.optJSONObject(0)
                    ?.optJSONArray("langlinks")?.optJSONObject(0)?.optString("title")?.takeIf { it.isNotBlank() } ?: topic
            }
        }catch(_:IOException){topic}catch(_:org.json.JSONException){topic}
    }

    private suspend fun commonsPages(url:String,status:(String)->Unit):org.json.JSONArray? {
        for(attempt in 0..2){
            currentCoroutineContext().ensureActive()
            val payload=request(url).use { response ->
                if(response.code in setOf(502,503,504) && attempt<2) null else {
                    check(response.isSuccessful) { "Commons HTTP ${response.code}" }
                    JSONObject(response.body!!.string())
                }
            }
            val code=payload?.optJSONObject("error")?.optString("code")
            if(payload!=null && code==null) return payload.optJSONObject("query")?.optJSONArray("pages")
            if(attempt==2 || (code!=null && code!="cirrussearch-too-busy-error")) error("Commons: $code")
            status("Commons busy • Retrying search")
            delay(2000L shl attempt)
        }
        return null
    }

    private const val TEMPLE_FILES="File:Tukai Mata Mandir rajgurunagar maharashtra india rupaksane.webm"

    suspend fun collect(c:Context,topic:String,count:Int,exclude:Set<String>,targetMs:Long=Long.MAX_VALUE,videoOnly:Boolean=false,status:(String)->Unit):List<Shot> = withContext(Dispatchers.IO) {
        require(count>0){"Eight scene limit"}
        val terms=if(videoOnly) ReelPlan.footageTerms(topic) else listOf(topic)
        require(terms.isNotEmpty()){"Enter a subject"}
        val out=mutableListOf<Shot>()
        var lastError:String?=null
        val searches=terms.map { it to false }.toMutableList()
        if(videoOnly && "temple India" in terms) searches.add("temple India" to true)
        for(photo in (if(videoOnly) listOf(false) else listOf(false,true))) for((subject,direct) in searches) {
        ensureActive()
        if(out.size>=count || out.sumOf { it.ms }>=targetMs) break
        if(photo && targetMs==Long.MAX_VALUE && out.isNotEmpty()) break
        val term=searchTerm(subject).take(100)
        status(when {direct -> "Checking temple footage • Wikimedia Commons"
            photo -> "Searching public-domain photos • $term"
            else -> "Searching open videos • $term"})
        val q=Uri.encode(term+(if(photo) " filetype:bitmap" else " filetype:video")+
                (if(videoOnly) " haslicense:unrestricted" else ""))
        val selector=if(direct) "titles="+Uri.encode(TEMPLE_FILES)
            else "generator=search&gsrnamespace=6&gsrlimit=40&gsrsearch="+q
        val url="https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2&"+selector+
            "&prop=imageinfo&iiprop=url%7Csize%7Cmime%7Cextmetadata&iiextmetadatafilter=LicenseShortName%7CLicenseUrl%7CAttributionRequired"
        val pages=try { commonsPages(url,status) }
            catch(e:CancellationException){throw e}catch(e:Exception){lastError=e.message;null} ?: continue
        val dir=File(c.cacheDir,"reelSources").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis()-it.lastModified()>86400000L }?.forEach { it.delete() }
        for(i in (0 until pages.length()).sortedBy { pages.getJSONObject(it).optInt("index",Int.MAX_VALUE) }) {
            ensureActive()
            if (out.size>=count || out.sumOf { it.ms }>=targetMs) break
            val info=pages.getJSONObject(i).optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val meta=info.optJSONObject("extmetadata") ?: continue
            val license=meta.optJSONObject("LicenseShortName")?.optString("value").orEmpty().lowercase()
            if(license !in setOf("cc0","public domain","cc zero","cc0 1.0")) continue
            if(meta.optJSONObject("AttributionRequired")?.optString("value")=="true") continue
            val remote=info.optString("url")
            if(!remote.startsWith("https://upload.wikimedia.org/wikipedia/commons/") ||
                info.optString("mime") !in (if(photo) setOf("image/jpeg","image/png") else setOf("video/webm","video/mp4")) ||
                info.optLong("size") !in 10000L..90000000L || info.optInt("height")<480) continue
            val source=info.optString("descriptionurl",remote)
            if(source in exclude || out.any { it.source==source }) continue
            val file=File(dir,remote.hashCode().toUInt().toString()+"."+remote.substringAfterLast('.').take(5))
            try {
                status("Downloading  ${out.size+1} / $count")
                if(file.length()!=info.optLong("size")){
                    val tmp=File.createTempFile("clip",".part",dir)
                    try {
                        request(remote).use { res->
                            check(res.isSuccessful)
                            val body=res.body!!
                            val limit=info.optLong("size")
                            tmp.outputStream().use { output ->
                                val input=body.byteStream()
                                val block=ByteArray(32768)
                                var written=0L
                                while(true){
                                    ensureActive()
                                    val n=input.read(block)
                                    if(n<0) break
                                    written+=n
                                    check(written<=limit)
                                    output.write(block,0,n)
                                }
                            }
                        }
                        check(tmp.length()==info.optLong("size"))
                        check(tmp.renameTo(file))
                    } finally { tmp.delete() }
                }
                if(photo){
                    val image=File(dir,file.name+".portrait.jpg")
                    if(!image.exists()){
                        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                        BitmapFactory.decodeFile(file.path,bounds)
                        require(bounds.outWidth>0 && bounds.outHeight>0)
                        val opts=BitmapFactory.Options().apply {
                            inSampleSize=1
                            while(maxOf(bounds.outWidth,bounds.outHeight)/inSampleSize>2400) inSampleSize*=2
                        }
                        val bitmap=requireNotNull(BitmapFactory.decodeFile(file.path,opts))
                        val tmp=File.createTempFile("still",".part",dir)
                        try {
                            tmp.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG,92,it)) }
                            check(tmp.renameTo(image))
                        }finally{ bitmap.recycle();tmp.delete() }
                    }
                    out.add(Shot(Uri.fromFile(image),"",source,6000L,true))
                    continue
                }
                val uri=Uri.fromFile(file)
                out.add(Shot(uri,"",source,length(c,uri,if(videoOnly && targetMs!=Long.MAX_VALUE) minOf(30000L,targetMs) else 6000L)))
            } catch(e:CancellationException){throw e} catch(e:Exception){lastError="Clip download or decode failed • "+(e.message ?: e.javaClass.simpleName);continue}
        }
        }
        check(out.isNotEmpty()) { lastError ?: "No eligible clips for ${terms.last()} • Try another subject or Scenes → + Device" }
        out
    }

    // Explicit illustrated mode and encoder test fixtures.
    suspend fun cards(context:Context,seconds:Int):List<Shot> = withContext(Dispatchers.IO) {
        val dir=File(context.cacheDir,"reelSources").apply {mkdirs()}
        val count=(seconds+5)/6
        List(count){ i ->
            ensureActive()
            val b=Bitmap.createBitmap(720,1280,Bitmap.Config.ARGB_8888)
            val file=File.createTempFile("sky",".jpg",dir)
            try{
                val c=Canvas(b)
                val paint=Paint(Paint.ANTI_ALIAS_FLAG)
                val dusk= i%2==0
                paint.shader=LinearGradient(0f,0f,0f,1090f,
                    intArrayOf(0xff091430.toInt(), if(dusk) 0xff984663.toInt() else 0xff226879.toInt(),
                    if(dusk) 0xffffb357.toInt() else 0xff7de8d0.toInt()),null,Shader.TileMode.CLAMP)
                c.drawPaint(paint)
                paint.shader=null
                val rand=kotlin.random.Random(i+17)
                paint.color=0xbaffffff.toInt()
                repeat(130){ c.drawCircle(rand.nextFloat()*720,rand.nextFloat()*540,rand.nextFloat()*2,paint) }
                val x=155f+(i*147)%410
                val y=580f-28*(i%10)
                paint.shader=RadialGradient(x,y,310f,0x66ffdda0,Color.TRANSPARENT,Shader.TileMode.CLAMP)
                c.drawCircle(x,y,310f,paint)
                paint.shader=null
                paint.color=0xffffedbd.toInt()
                c.drawCircle(x,y,100f,paint)
                repeat(5){ row ->
                    paint.color=Color.rgb(58-row*12,48-row*7,83-row*11)
                    val path=Path().apply { moveTo(0f,1280f)
                        for(step in 0..24) lineTo(step*30f,670f+row*88+rand.nextFloat()*48+sin(step*.28+row+i).toFloat()*80)
                        lineTo(720f,1280f);close() }
                    c.drawPath(path,paint)
                }
                file.outputStream().use { check(b.compress(Bitmap.CompressFormat.JPEG,94,it)) }
            }finally{ b.recycle() }
            Shot(Uri.fromFile(file),"","JARVIS • Illustrated text",6000L,true)
        }
    }

    fun readBoard(json:JSONObject):List<ReelPlan.BoardScene>{
        val text=com.jarvis.assistant.util.GeminiRest.extractText(json).trim()
            .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        require(text.isNotEmpty()){"Gemini returned an empty storyboard"}
        return ReelPlan.storyboard(text)
    }
    suspend fun board(topic:String,language:String):List<ReelPlan.BoardScene>{
        val prompt="Create a five-shot original short video outline in "+language+
            ". Return only a JSON object with scenes array. Each scene must have caption (2 to 9 words in "+language+
            "), search (1 to 3 simple English visual keywords, ASCII letters and spaces only), camera (push, pull or pan). "+
            "Begin with a hook. Vary shots. No external URLs or commands. Topic: "+topic.take(300)
        val parts=org.json.JSONArray().put(JSONObject().put("text",prompt))
        val payload=JSONObject().put("contents",org.json.JSONArray().put(JSONObject().put("role","user").put("parts",parts)))
            .put("generationConfig",JSONObject().put("responseMimeType","application/json"))
        val reply=com.jarvis.assistant.util.GeminiRest.generate(JarvisApp.instance.preferences.apiKey,payload,35000L,false)
        val json=reply.json ?: error("Storyboard unavailable • "+(reply.error ?: "Check Gemini"))
        return readBoard(json)
    }

    data class Narration(val pcm:ByteArray,val text:String)
    suspend fun narrate(topic:String,seconds:Int,language:String="Telugu"):Narration {
        if(seconds<=40) return speech(topic,seconds,language)
        val chunks=(seconds+39)/40
        val joined=ByteArrayOutputStream()
        val lines=mutableListOf<String>()
        for(i in 1..chunks){
            val part=speech(topic+" • part "+i+" of "+chunks+". Continue this script without repeating: "+lines.lastOrNull().orEmpty().takeLast(160),seconds/chunks,language)
            joined.write(part.pcm)
            lines.add(part.text)
        }
        return Narration(joined.toByteArray(),lines.joinToString(" "))
    }
    private suspend fun speech(topic:String,seconds:Int,language:String):Narration=withTimeout(55000L) {
        val result=CompletableDeferred<Narration>()
        val prefs=JarvisApp.instance.preferences
        require(prefs.apiKey.isNotBlank()) { "Configure Gemini for narration" }
        val pcm=ByteArrayOutputStream()
        val text=StringBuilder()
        lateinit var ws:GeminiLiveWebSocket
        ws=GeminiLiveWebSocket(prefs.apiKey.trim(),prefs.aiModel,"Despina",
            "Speak a short original $language reel voice-over. Start with a hook only in the first part, give one clear idea, finish with an invitation to save only in the last part. Only narrate the script. No introductions, directions, tool calls or unsupported factual claims. Keep within $seconds seconds.",
            object:GeminiLiveWebSocket.Listener {
                override fun onConnectionStateChanged(status:String) {
                    if(status=="LIVE")ws.sendClientContent("Topic: "+topic.take(400))
                }
                override fun onAudioDataReceived(pcmData:ByteArray){
                    if(pcm.size()<3000000) pcm.write(pcmData)
                }
                override fun onAssistantTextReceived(textChunk:String){text.append(textChunk)}
                override fun onTurnCompleted(){
                    if(pcm.size()>0 && text.isNotBlank()) result.complete(Narration(pcm.toByteArray(),text.toString().trim()))
                    else result.completeExceptionally(IOException("Missing voice or transcript"))
                }
                override fun onError(message:String,isFatal:Boolean,errorCode:String?){
                    result.completeExceptionally(IOException("Voice unavailable • "+(errorCode ?: "retry")))
                }
                override fun onInterrupted()=Unit
                override fun onUserTextReceived(textChunk:String)=Unit
                override fun onToolCall(callId:String,name:String,args:JSONObject)=Unit
            }).apply { discussionOnly=true }
        try { ws.connect(this);result.await() } finally { ws.disconnect() }
    }

    fun subtitles(shots:List<Shot>,n:Narration):List<Shot> {
        val length=n.pcm.size/48L
        require(length in 1L..shots.sumOf { it.ms }) { "Voice too long • add clips or shorten narration" }
        val levels=ReelPlan.levels(n.pcm)
        require((levels.maxOrNull() ?: 0)>60) { "Voice is silent • retry narration" }
        val words=ReelPlan.words(n.text,0L,length,levels)
        var from=0L
        return shots.map { shot ->
            val boundary=from+shot.ms
            val caption=words.filter { it.start in from until boundary }.joinToString(" "){ it.text }
            from=boundary
            shot.copy(caption=caption)
        }
    }
    fun splitWords(times:List<Long>,text:String,total:Long):List<String>{
        val words=text.trim().split(Regex("\\s+"))
        require(total in 1L..times.sum()) { "Voice too long • shorten the topic or add another clip" }
        var elapsed=0L
        var from=0
        return times.map { ms ->
            elapsed+=ms
            val to=(elapsed*words.size/total).toInt().coerceAtMost(words.size)
            val value=words.subList(from,to).joinToString(" ")
            from=to
            value
        }
    }

    private fun wave(file:File,ms:Long,pcm:ByteArray?,music:Boolean) {
        val samples=(ms*24).toInt()
        val data=ByteBuffer.allocate(samples*2+44).order(ByteOrder.LITTLE_ENDIAN)
        data.put("RIFF".toByteArray()).putInt(samples*2+36).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(24000).putInt(48000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(samples*2)
        val voice=ByteBuffer.wrap(pcm ?: byteArrayOf()).order(ByteOrder.LITTLE_ENDIAN)
        val tones=doubleArrayOf(261.63,329.63,392.0,493.88,440.0,392.0,329.63,293.66)
        for(i in 0 until samples){
            val v=if(voice.remaining()>=2) voice.short.toInt() else 0
            val t=i/24000.0
            val f=tones[(i/14400)%8]
            val bed=if(music) (1150*sin(PI*2*f*t)*sin(PI*(i%14400)/14400)).toInt() else 0
            data.putShort((v+bed).coerceIn(-32768,32767).toShort())
        }
        file.writeBytes(data.array())
    }

    fun uhdCodec():String? {
        val encoders=runCatching { android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos }
            .getOrNull() ?: return null
        return listOf(MimeTypes.VIDEO_H264,MimeTypes.VIDEO_H265).firstOrNull { mime ->
            encoders.any { codec ->
                codec.isEncoder && codec.supportedTypes.any { it.equals(mime,true) } && runCatching {
                    val caps=codec.getCapabilitiesForType(mime)
                    caps.colorFormats.contains(android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface) &&
                        caps.videoCapabilities?.areSizeAndRateSupported(3840,2160,24.0)==true
                }.getOrDefault(false)
            }
        }
    }

    private fun item(s:Shot,style:ReelStyle):EditedMediaItem {
        val media=if(s.photo) MediaItem.Builder().setUri(s.uri).setMimeType("image/jpeg").setImageDurationMs(s.ms).build()
            else MediaItem.Builder().setUri(s.uri).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setEndPositionMs(s.ms).build()).build()
        val fx=mutableListOf<androidx.media3.common.Effect>(
            Presentation.createForWidthAndHeight(if(style.uhd)2160 else 1080,if(style.uhd)3840 else 1920,Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
        if(s.photo || s.motion!=0) fx.add(MatrixTransformation { us ->
            val t=(us/(s.ms*1000f)).coerceIn(0f,1f)
            val ease=t*t*(3-2*t)
            val scale=when(s.motion){ 2->1.22f-.22f*ease;3->1.25f;4->1f;else->1f+.16f*ease }
            val shift=if(s.motion==3) (s.startX+(s.endX-s.startX)*ease)*.24f else 0f
            Matrix().apply {setScale(scale,scale);postTranslate(shift,0f)}
        })
        if(style.grade!=0 || style.fade) fx.add(RgbMatrix { us,_ ->
            val f=if(style.fade) (minOf(us,s.ms*1000-us)/180000f).coerceIn(0f,1f) else 1f
            val warm=when(style.grade){1->.16f;2->-.16f;else->0f}
            floatArrayOf(f*(1+warm),0f,0f,0f,0f,f,0f,0f,0f,0f,f*(1-warm),0f,0f,0f,0f,1f)
        })
        return EditedMediaItem.Builder(media).apply {
            if(s.photo) setDurationUs(s.ms*1000L).setFrameRate(24)
        }.setRemoveAudio(true).setEffects(Effects(emptyList(),fx)).build()
    }
    suspend fun export(c:Context,shots:List<Shot>,pcm:ByteArray?,music:Boolean,style:ReelStyle=ReelStyle(),progress:(Int)->Unit={}):Uri=withContext(Dispatchers.IO) {
        val codec=if(style.uhd) uhdCodec() ?: error("4K encoder unavailable • select 1080p") else MimeTypes.VIDEO_H264
        require(shots.size in 1..30 && shots.all { it.ms in 1500L..(if(it.photo) 6000L else 30000L) }){"Check scene lengths"}
        val duration=shots.sumOf { it.ms }
        require(duration<=180000L){"Timeline exceeds 180 seconds"}
        require((pcm?.size ?: 0)<=duration*48){"Voice exceeds the timeline"}
        require(shots.all { it.caption.length<=500 }){"Shorten caption to 500 characters per scene"}
        require(shots.all { it.caption.trim().split(Regex("""\s+""")).size*120L<=it.ms }){"Captions too fast • shorten scene text"}
        val dir=File(c.cacheDir,"render-"+java.util.UUID.randomUUID()).apply { mkdirs() }
        val out=File(dir,"final.mp4")
        try {
            val tracks=mutableListOf(EditedMediaItemSequence(shots.map { item(it,style) }))
            if(pcm!=null || music) {
                val audio=File(dir,"mix.wav")
                wave(audio,shots.sumOf { it.ms },pcm,music)
                tracks.add(EditedMediaItemSequence(listOf(EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(audio))).build())))
            }
            val composition=Composition.Builder(tracks).apply {
                if(shots.any { it.caption.isNotBlank() } || style.brand.isNotBlank() || (style.pulse && pcm!=null)){
                    val overlay=OverlayEffect(ImmutableList.of<TextureOverlay>(ReelOverlay(shots,pcm,style)))
                    setEffects(Effects(emptyList(),listOf(overlay)))
                }
            }.build()
            withContext(Dispatchers.Main) {
                val done=CompletableDeferred<Unit>()
                val transformer=Transformer.Builder(c).setVideoMimeType(codec).setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object:Transformer.Listener {
                        override fun onCompleted(composition:Composition,exportResult:ExportResult){done.complete(Unit)}
                        override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException){
                            done.completeExceptionally(exportException)
                        }
                    }).build()
                try {
                    transformer.start(composition,out.absolutePath)
                    val holder=ProgressHolder()
                    withTimeout(360000L+duration*6){
                        while(!done.isCompleted){
                            if(transformer.getProgress(holder)==Transformer.PROGRESS_STATE_AVAILABLE)
                                progress(holder.progress.coerceIn(0,99))
                            delay(350)
                        }
                        done.await()
                    }
                }
                finally { transformer.cancel() }
            }
            check(out.length()>1024){"Invalid MP4"}
            val checkFile=MediaMetadataRetriever()
            try {
                checkFile.setDataSource(out.absolutePath)
                fun meta(key:Int)=checkFile.extractMetadata(key)?.toIntOrNull() ?: 0
                val w=meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                val h=meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                val rotated=meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)%180!=0
                if(style.uhd) check(maxOf(w,h)>=3840 && minOf(w,h)>=2160){"4K unavailable • encoder returned "+w+"×"+h+" • select 1080p"}
                check(if(rotated) w>h else h>w){"Portrait export failed"}
                check(abs(meta(MediaMetadataRetriever.METADATA_KEY_DURATION)-duration)<650L){"Incomplete MP4 • check clips"}
                if(pcm!=null || music) check(checkFile.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)=="yes"){"Audio missing from MP4"}
            }finally { checkFile.release() }
            val name="JARVIS-"+System.currentTimeMillis()+".mp4"
            if(Build.VERSION.SDK_INT<29){
                val copy=File(c.getExternalFilesDir("Movies"),name)
                out.copyTo(copy)
                return@withContext Uri.fromFile(copy)
            }
            val values=ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME,name)
                put(MediaStore.Video.Media.MIME_TYPE,"video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/JARVIS")
                put(MediaStore.Video.Media.IS_PENDING,1)
            }
            val resolver=c.contentResolver
            val uri=requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values))
            try {
                resolver.openOutputStream(uri)!!.use { target-> out.inputStream().use { it.copyTo(target) } }
                values.clear();values.put(MediaStore.Video.Media.IS_PENDING,0)
                check(resolver.update(uri,values,null,null)==1)
                uri
            }catch(e:Exception){resolver.delete(uri,null,null);throw e}
        } finally {dir.deleteRecursively()}
    }
}
