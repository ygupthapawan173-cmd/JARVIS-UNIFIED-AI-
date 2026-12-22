package com.jarvis.assistant.ui.teams

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/** Explicit opt-in only. This client does not share Gemini credentials or cookies. */
internal object WanStudio {
    const val IMAGE="https://black-forest-labs-flux-1-schnell.hf.space"
    const val WAN="https://zerogpu-aoti-wan2-2-fp8da-aoti-faster.hf.space"
    const val PAIR="https://r3gm-wan2-2-fp8da-aoti-preview2.hf.space"
    private val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(300,TimeUnit.SECONDS)
        .readTimeout(100,TimeUnit.SECONDS).connectTimeout(15,TimeUnit.SECONDS).build()

    internal fun resultUrl(base:String,data:JSONArray):String{
        val first=data.getJSONObject(0)
        val file=first.optJSONObject("video") ?: first
        val url=file.optString("url").takeIf{it.startsWith("https://")}?.toHttpUrl()
            ?: (base+"/gradio_api/file="+file.getString("path")).toHttpUrl()
        require(base in listOf(IMAGE,WAN,PAIR) && url.host==base.toHttpUrl().host &&
            url.port==443 && url.username.isEmpty() && url.password.isEmpty() &&
            (url.encodedPath.startsWith("/gradio_api/file=") || url.encodedPath.startsWith("/file="))){"Unexpected model result"}
        return url.toString()
    }

    private suspend fun <T> request(req:Request,action:(ResponseBody)->T):T=coroutineScope {
        val call=http.newCall(req)
        val cancel=launch(Dispatchers.IO,start=CoroutineStart.UNDISPATCHED){
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            call.execute().use { res->
                when(res.code){
                    401,403,429->error("Free GPU access unavailable or quota reached. Try later.")
                    502,503,504->error("Model offline • try later")
                }
                check(res.isSuccessful){"Model HTTP "+res.code}
                action(requireNotNull(res.body))
            }
        } finally {cancel.cancel()}
    }
    private suspend fun upload(base:String,file:File):JSONObject{
        require(file.length() in 1..16000000L){"Choose a smaller image"}
        val body=MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("files","frame.jpg",file.asRequestBody("image/jpeg".toMediaType())).build()
        val path=request(Request.Builder().url(base+"/gradio_api/upload").post(body).build()){JSONArray(it.string()).getString(0)}
        return JSONObject().put("path",path).put("meta",JSONObject().put("_type","gradio.FileData"))
    }
    private suspend fun runModel(base:String,args:JSONArray,destination:File,status:(String)->Unit){
        val url=base+"/gradio_api/call/"+if(base==IMAGE)"infer" else "generate_video"
        val body=JSONObject().put("data",args).toString().toRequestBody("application/json".toMediaType())
        val id=request(Request.Builder().url(url).post(body).build()){JSONObject(it.string()).getString("event_id")}
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        status(if(base==IMAGE) "FLUX • Request accepted, waiting for image" else "Wan • Request accepted, waiting for video")
        val result=request(Request.Builder().url(url+"/"+id).build()){stream->
            var event=""
            var output:String?=null
            val src=stream.source()
            while(output==null){
                val line=src.readUtf8Line() ?: error("Model queue disconnected")
                if(line.startsWith("event:")) event=line.substringAfter(':').trim()
                if(line.startsWith("data:")) when(event){
                    "complete"->output=resultUrl(base,JSONArray(line.substringAfter(':').trim()))
                    "error"->error("Model returned an error. No video was saved.")
                }
            }
            requireNotNull(output)
        }
        status(if(base==IMAGE) "Downloading generated image…" else "Downloading generated video…")
        request(Request.Builder().url(result).build()){stream->
            val max=if(base==IMAGE)16000000L else 90000000L
            destination.outputStream().use { out->
                val buf=ByteArray(32768)
                val src=stream.byteStream()
                var total=0L
                while(true){
                    val n=src.read(buf)
                    if(n<0)break
                    total+=n
                    require(total<=max){"Model file too large"}
                    out.write(buf,0,n)
                }
                require(total>1024){"Empty result"}
            }
        }
    }

    suspend fun generate(c:Context,prompt:String,frames:List<File>,status:(String)->Unit):Shot=withContext(Dispatchers.IO){
        require(prompt.length in 1..800 && frames.size<=2)
        val dir=File(c.cacheDir,"reelSources").apply{mkdirs()}
        val scratch=File.createTempFile("start",".jpg",dir)
        val clip=File.createTempFile("wan",".mp4",dir)
        val base=if(frames.size==2)PAIR else WAN
        try {
            if(frames.isEmpty()){
                status("1 / 2 • FLUX portrait")
                runModel(IMAGE,JSONArray(listOf(prompt,42,true,576,1024,4)),scratch,status)
                val size=android.graphics.BitmapFactory.Options().apply{inJustDecodeBounds=true}
                android.graphics.BitmapFactory.decodeFile(scratch.path,size)
                require(size.outWidth in 1..2048 && size.outHeight in 1..2048){"Invalid image size"}
                val bmp=requireNotNull(android.graphics.BitmapFactory.decodeFile(scratch.path)){"No generated image"}
                try { scratch.outputStream().use {check(bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG,94,it))} }
                finally{bmp.recycle()}
            }
            ensureActive()
            status("Uploading selected frames…")
            val input=JSONArray().put(upload(base,frames.firstOrNull() ?: scratch))
            if(frames.size==2)input.put(upload(base,frames.last()))
            input.put(prompt).put(6).put("blurry, distorted, text, watermark").put(3.5).put(1).put(1).put(42).put(true)
            if(frames.size==2) input.put(6).put("UniPCMultistep").put(3.0).put(16).put("2xNomosUni_compact_otf_medium").put(1.0).put(true).put(true).put(true)
            status("Wan 2.2 • Waiting for GPU and video…")
            runModel(base,input,clip,status)
            val uri=Uri.fromFile(clip)
            Shot(uri,"",base,ReelEngine.length(c,uri))
        } catch(e:Exception){clip.delete();throw e}
        finally {scratch.delete()}
    }
}