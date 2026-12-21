package com.jarvis.assistant.ui.teams

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.google.gson.Gson
import java.io.File
import kotlinx.coroutines.*

/** WorkManager persists the job ID. Private project details and PCM stay out of its data bundle. */
class ReelWorker(context:Context,params:WorkerParameters):CoroutineWorker(context,params){
    private data class Clip(val uri:String,val text:String,val ms:Long,val still:Boolean,val motion:Int,val from:Float,val to:Float)
    private data class Project(val clips:List<Clip>,val music:Boolean,val style:ReelStyle)
    companion object {
        private fun folder(c:Context,id:String)=File(c.noBackupFilesDir,"renderJobs/"+id)
        internal suspend fun submit(c:Context,shots:List<Shot>,pcm:ByteArray?,music:Boolean,style:ReelStyle):Uri=withContext(Dispatchers.IO){
            val work=OneTimeWorkRequestBuilder<ReelWorker>().build()
            val dir=folder(c,work.id.toString())
            dir.mkdirs()
            val project=Project(shots.map { Clip(it.uri.toString(),it.caption,it.ms,it.photo,it.motion,it.startX,it.endX) },music,style)
            try{
                File(dir,"project").writeText(Gson().toJson(project))
                if(pcm!=null) File(dir,"voice").writeBytes(pcm)
                WorkManager.getInstance(c).enqueue(work).result.get()
            }catch(e:Exception){ dir.deleteRecursively();throw e }
            c.getSharedPreferences("reel_jobs",Context.MODE_PRIVATE).edit().putString("last",work.id.toString()).apply()
            while(true){
                val info=WorkManager.getInstance(c).getWorkInfoById(work.id).get() ?: error("Missing export job")
                if(info.state.isFinished){
                    val uri=info.outputData.getString("uri") ?: error(info.outputData.getString("reason") ?: "Export stopped")
                    return@withContext Uri.parse(uri)
                }
                delay(600)
            }
            @Suppress("UNREACHABLE_CODE")
            error("Stopped")
        }
    }
    private fun foreground(percent:Int):ForegroundInfo{
        val channel="video_export"
        val nm=applicationContext.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(channel,"Video exports",NotificationManager.IMPORTANCE_LOW))
        val n=NotificationCompat.Builder(applicationContext,channel)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("JARVIS • Rendering video")
            .setContentText(if(percent<0) "Preparing scenes" else "$percent%")
            .setProgress(100,percent.coerceAtLeast(0),percent<0)
            .setOngoing(true).setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_delete,"Cancel",WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)).build()
        return ForegroundInfo(id.hashCode() or 1,n,if(Build.VERSION.SDK_INT>=29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
    }
    override suspend fun doWork():Result=withContext(Dispatchers.IO){
        val dir=folder(applicationContext,id.toString())
        try {
            setForeground(foreground(-1))
            val project=Gson().fromJson(File(dir,"project").readText(),Project::class.java)
            val shots=project.clips.map { Shot(Uri.parse(it.uri),it.text,"",it.ms,it.still,it.motion,it.from,it.to) }
            val audio=File(dir,"voice").takeIf {it.exists()}?.readBytes()
            var previous=-1
            val uri=ReelEngine.export(applicationContext,shots,audio,project.music,project.style){ n ->
                if(n!=previous){
                    setProgressAsync(workDataOf("percent" to n))
                    if(previous<0 || n/5!=previous/5) setForegroundAsync(foreground(n))
                    previous=n
                }
            }
            dir.deleteRecursively()
            Result.success(workDataOf("uri" to uri.toString()))
        }catch(e:CancellationException){
            if(e !is TimeoutCancellationException) throw e
            dir.deleteRecursively()
            Result.failure(workDataOf("reason" to "Render timeout"))
        }catch(e:Exception){
            if(runAttemptCount==0 && (e is java.io.IOException || e is androidx.media3.transformer.ExportException)){
                Result.retry()
            }else{
                dir.deleteRecursively()
                Result.failure(workDataOf("reason" to (e.message ?: "Render failed").take(150)))
            }
        }
    }
}