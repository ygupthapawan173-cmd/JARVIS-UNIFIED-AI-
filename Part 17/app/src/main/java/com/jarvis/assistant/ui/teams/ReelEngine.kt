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

internal data class Shot(val uri:Uri,val caption:String,val source:String,val ms:Long)
internal object ReelEngine {
    private val client=OkHttpClient.Builder().callTimeout(90,TimeUnit.SECONDS).followRedirects(false).build()
    fun length(c:Context,uri:Uri):Long {
        val m=MediaMetadataRetriever()
        return try {
            m.setDataSource(c,uri)
            require(m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)=="yes") { "Video required" }
            val duration=m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            require(duration>=1500) { "Clip too short" }
            minOf(6000L,duration)
        } finally { m.release() }
    }
    private fun request(url:String)=client.newCall(Request.Builder().url(url)
        .header("User-Agent","JarvisReels/1.0 (https://github.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-)").build()).execute()

    private fun searchTerm(topic:String):String {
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

    suspend fun collect(c:Context,topic:String,count:Int,exclude:Set<String>,targetMs:Long=Long.MAX_VALUE,status:(String)->Unit):List<Shot> = withContext(Dispatchers.IO) {
        require(count>0){"Eight scene limit"}
        val q=Uri.encode(searchTerm(topic).take(100)+" filetype:video")
        val url="https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2&generator=search&gsrnamespace=6&gsrlimit=40&gsrsearch="+q+
            "&prop=imageinfo&iiprop=url%7Csize%7Cmime%7Cextmetadata&iiextmetadatafilter=LicenseShortName%7CLicenseUrl%7CAttributionRequired"
        val pages=request(url).use {
            check(it.isSuccessful) { "Commons HTTP ${it.code}" }
            JSONObject(it.body!!.string()).optJSONObject("query")?.optJSONArray("pages")
        } ?: error("No matches. Try an English topic or pick clips.")
        val out=mutableListOf<Shot>()
        val dir=File(c.cacheDir,"reelSources").apply { mkdirs() }
        dir.listFiles()?.filter { System.currentTimeMillis()-it.lastModified()>86400000L }?.forEach { it.delete() }
        for(i in 0 until pages.length()) {
            ensureActive()
            if (out.size>=count || out.sumOf { it.ms }>=targetMs) break
            val info=pages.getJSONObject(i).optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
            val meta=info.optJSONObject("extmetadata") ?: continue
            val license=meta.optJSONObject("LicenseShortName")?.optString("value").orEmpty().lowercase()
            if(license !in setOf("cc0","public domain","cc zero","cc0 1.0")) continue
            if(meta.optJSONObject("AttributionRequired")?.optString("value")=="true") continue
            val remote=info.optString("url")
            if(!remote.startsWith("https://upload.wikimedia.org/wikipedia/commons/") ||
                info.optString("mime") !in setOf("video/webm","video/mp4") ||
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
                            check(body.contentLength() in 1..90000000L)
                            tmp.outputStream().use { body.byteStream().copyTo(it) }
                        }
                        check(tmp.length()==info.optLong("size"))
                        check(tmp.renameTo(file))
                    } finally { tmp.delete() }
                }
                val uri=Uri.fromFile(file)
                out.add(Shot(uri,"",source,length(c,uri)))
            } catch(e:CancellationException){throw e} catch(_:Exception){continue}
        }
        check(out.isNotEmpty()) { "No usable CC0 / public-domain clips. Try a broader topic." }
        out
    }

    data class Narration(val pcm:ByteArray,val text:String)
    suspend fun narrate(topic:String,seconds:Int):Narration=withTimeout(55000L) {
        val result=CompletableDeferred<Narration>()
        val prefs=JarvisApp.instance.preferences
        require(prefs.apiKey.isNotBlank()) { "Configure Gemini for narration" }
        val pcm=ByteArrayOutputStream()
        val text=StringBuilder()
        lateinit var ws:GeminiLiveWebSocket
        ws=GeminiLiveWebSocket(prefs.apiKey.trim(),prefs.aiModel,"Despina",
            "Speak a short original Telugu reel voice-over on the supplied topic. Start with an engaging hook, give one clear idea, finish with a short Telugu invitation to save the reel. Only narrate the script. No introductions, directions, tool calls or unsupported factual claims. Keep within $seconds seconds.",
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

    private fun item(s:Shot):EditedMediaItem {
        val media=MediaItem.Builder().setUri(s.uri).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setEndPositionMs(s.ms).build()).build()
        val fx=mutableListOf<androidx.media3.common.Effect>(
            Presentation.createForWidthAndHeight(1080,1920,Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP))
        return EditedMediaItem.Builder(media).setRemoveAudio(true).setEffects(Effects(emptyList(),fx)).build()
    }
    suspend fun export(c:Context,shots:List<Shot>,pcm:ByteArray?,music:Boolean,style:ReelStyle=ReelStyle()):Uri=withContext(Dispatchers.IO) {
        require(shots.size in 1..8 && shots.all { it.ms in 1500L..6000L }){"Check scene lengths"}
        val duration=shots.sumOf { it.ms }
        require((pcm?.size ?: 0)<=duration*48){"Voice exceeds the timeline"}
        require(shots.all { it.caption.length<=500 }){"Shorten caption to 500 characters per scene"}
        require(shots.all { it.caption.trim().split(Regex("""\s+""")).size*120L<=it.ms }){"Captions too fast • shorten scene text"}
        val dir=File(c.cacheDir,"render-"+java.util.UUID.randomUUID()).apply { mkdirs() }
        val out=File(dir,"final.mp4")
        try {
            val tracks=mutableListOf(EditedMediaItemSequence(shots.map { item(it) }))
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
                val transformer=Transformer.Builder(c).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .addListener(object:Transformer.Listener {
                        override fun onCompleted(composition:Composition,exportResult:ExportResult){done.complete(Unit)}
                        override fun onError(composition:Composition,exportResult:ExportResult,exportException:ExportException){
                            done.completeExceptionally(exportException)
                        }
                    }).build()
                try { transformer.start(composition,out.absolutePath);withTimeout(360000L){ done.await() } }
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
