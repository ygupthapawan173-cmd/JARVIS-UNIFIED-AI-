package com.jarvis.assistant.ui.teams

import android.app.AlertDialog
import android.content.Intent
import android.graphics.*
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.view.*
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import java.io.File

class VideoStudio:AppCompatActivity() {
    companion object {
        @Volatile private var active:java.lang.ref.WeakReference<VideoStudio>?=null
        fun voice(context:android.content.Context,query:String):Boolean {
            val raw=ReelPlan.clean(query)
            if(ReelPlan.opensStudio(raw) || ReelPlan.needsTopic(raw)) {
                val current=active?.get()
                if(current!=null){
                    if(ReelPlan.needsTopic(raw)) current.runOnUiThread {
                        if(!current.busy) current.make(30)
                    }
                    return true
                }
                com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(context,
                    Intent(context,VideoStudio::class.java).putExtra("askTopic",ReelPlan.needsTopic(raw)))
                return true
            }
            ReelPlan.parse(raw)?.let { order ->
                val current=active?.get()
                if(current!=null) current.runOnUiThread {
                    if(!current.busy && current.scenes.isEmpty()) {
                        current.topic.setText(order.topic)
                        current.startVoice(order.seconds)
                    } else Toast.makeText(current,"Finish the current reel first",Toast.LENGTH_SHORT).show()
                } else {
                    com.jarvis.assistant.util.ActivityLauncherHelper.startActivitySafely(context,
                        Intent(context,VideoStudio::class.java).putExtra("topic",order.topic).putExtra("seconds",order.seconds))
                }
                return true
            }
            val studio=active?.get() ?: return false
            val match=Regex("^(?:replace scene |change scene )?([1-9]|[12][0-9]|30|ఒకటో|రెండో|మూడో|మూడవ|నాలుగో|ఐదో|ఆరో|ఏడో|ఎనిమిదో)(?: సీన్ (?:మార్చు|మార్చండి)(?: వాయిస్ అలాగే ఉంచు)?)?$").matchEntire(raw)
            val scene=match?.groupValues?.get(1)
            if(scene!=null && (raw.contains("scene")||raw.contains("సీన్"))) {
                val n=scene.toIntOrNull() ?: if(scene=="మూడవ")3 else listOf("ఒకటో","రెండో","మూడో","నాలుగో","ఐదో","ఆరో","ఏడో","ఎనిమిదో").indexOf(scene)+1
                studio.runOnUiThread {
                    if(!studio.busy && n-1 in studio.scenes.indices) {
                        studio.saveCaption();studio.show(n-1);studio.find(true)
                    }
                }
                return true
            }
            return false
        }
    }
    override fun onResume(){super.onResume();active=java.lang.ref.WeakReference(this)}
    private var language="Telugu"
    private var mode=0
    private lateinit var studioTitle:TextView
    private lateinit var primaryAction:TextView
    private lateinit var elapsed:TextView
    private lateinit var scroller:ScrollView
    private var rendering=false
    private lateinit var progress:ProgressBar
    private lateinit var waveform:ReelWave
    private lateinit var modePanels:List<View>
    private lateinit var modeButtons:List<TextView>
    private val accents=listOf(0xFFFFCA62.toInt(),0xFF4AEFDC.toInt(),0xFFC495FF.toInt())
    private val modes=listOf("Auto Director","Scene Studio","AI Studio")
    private val scenes=mutableListOf<Shot>()
    private val prefs by lazy { getSharedPreferences("team_rounds",MODE_PRIVATE) }
    private var voice:ByteArray?=null
    private var selected=0
    private var busy=false
    private var undo:Pair<Int,Shot>?=null
    private lateinit var still:ImageView
    private lateinit var preview:VideoView
    private lateinit var strip:LinearLayout
    private lateinit var state:TextView
    private lateinit var topic:EditText
    private lateinit var caption:EditText
    private lateinit var music:CheckBox
    private var style=ReelStyle()
    private var replace=false
    private var output:Uri?=null
    private val recording=registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if(uri!=null && !busy && scenes.isNotEmpty()){
            val script=input("Paste the spoken words for timed captions").apply { maxLines=7 }
            AlertDialog.Builder(this).setTitle("Your recording • optional transcript").setView(script)
                .setPositiveButton("Use audio"){_,_->
                    saveCaption()
                    runTask("Reading recording…"){
                        val pcm=ReelVoice.read(this,uri,scenes.sumOf { it.ms })
                        val text=script.text.toString().trim()
                        require(text.length<=4000){"Transcript too long"}
                        if(text.isNotEmpty()){
                            val next=ReelEngine.subtitles(scenes,ReelEngine.Narration(pcm,text))
                            scenes.clear();scenes.addAll(next)
                        } else require((ReelPlan.levels(pcm).maxOrNull() ?: 0)>60){"Recording is silent"}
                        voice=pcm;undo=null;show(0)
                        state.text="Recording ready • Export MP4"
                    }
                }.setNegativeButton("Cancel",null).show()
        }
    }
    private val picker=registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris->
        if (uris.isNotEmpty()) runTask("Checking clips") {
            val added=withContext(Dispatchers.IO){
                uris.take(if(replace) 1 else (30-scenes.size)).map { runCatching {contentResolver.takePersistableUriPermission(it,Intent.FLAG_GRANT_READ_URI_PERMISSION)};Shot(it,"","Device",ReelEngine.length(this@VideoStudio,it)) }
            }
            insert(added)
        }
    }
    private fun dp(n:Int)=(resources.displayMetrics.density*n).toInt()
    private fun column()=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL}
    private fun LinearLayout.label(t:String,size:Int,action:(()->Unit)?=null):TextView {
        val v=TextView(this@VideoStudio).apply{
            text=t; textSize=size.toFloat()
            setTextColor(if(action==null) Color.WHITE else Color.rgb(124,230,255))
            gravity=Gravity.CENTER; setPadding(dp(8),dp(11),dp(8),dp(11))
            if(action!=null) {
                minHeight=dp(48)
                background=android.graphics.drawable.GradientDrawable().apply { setColor(Color.rgb(24,45,80));cornerRadius=dp(16).toFloat() }
                setOnClickListener { if(!busy) action() }
            }
        }
        val horizontal=orientation==LinearLayout.HORIZONTAL
        addView(v,LinearLayout.LayoutParams(if(horizontal)0 else -1,-2,if(horizontal)1f else 0f).apply{setMargins(5,5,5,5)})
        return v
    }
    private fun input(h:String)=EditText(this).apply { hint=h;setTextColor(Color.WHITE);setHintTextColor(Color.LTGRAY);maxLines=3 }
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        val root=column().apply{ setPadding(dp(13),dp(14),dp(13),dp(14)); setBackgroundColor(Color.rgb(5,17,38)) }
        scroller=ScrollView(this);scroller.addView(root);setContentView(scroller)
        root.label("‹    J A R V I S      /      VIDEO",14){finish()}
        studioTitle=root.label("Auto Director",25)
        val tabs=LinearLayout(this);root.addView(tabs)
        modeButtons=listOf("Director","Scenes","AI Studio").mapIndexed { i,title -> tabs.label(title,14){switchMode(i)} }
        topic=input("Topic   ·   e.g. waterfalls")
        root.addView(topic)
        val director=column()
        val quick=LinearLayout(this);director.addView(quick)
        quick.label("Create Telugu reel • Stock",15) {
            chooseLength()
        }
        quick.label("Style",15){chooseStyle()}
        director.label("AI shot • Wan 2.2 · 3.5s · Experimental",15){wanShot()}
        val scenePanel=column()
        val source=LinearLayout(this);scenePanel.addView(source)
        source.label("Find open clips",14){ find(false) }
        source.label("+  Device",14){ replace=false;picker.launch(arrayOf("video/*")) }
        state=root.label("Ready • Enter a topic to start",14)
        elapsed=root.label("",13).apply{visibility=View.GONE;setTextColor(Color.CYAN)}
        progress=ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal)
        root.addView(progress,LinearLayout.LayoutParams(-1,dp(6)))
        progress.visibility=View.GONE
        val stage=FrameLayout(this)
        stage.background=android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(0xFF1A2541.toInt(),0xFF070B16.toInt())).apply{cornerRadius=dp(22).toFloat()}
        stage.addView(SeatView(this,TeamRoster.video[0],true).apply {setOnClickListener {if(!busy) chooseLength()}},
            FrameLayout.LayoutParams(dp(156),dp(156),Gravity.CENTER))
        root.addView(stage,LinearLayout.LayoutParams(-1,dp(300)))
        preview=VideoView(this)
        stage.addView(preview,FrameLayout.LayoutParams(dp(169),-1,Gravity.CENTER))
        still=ImageView(this).apply { visibility=View.GONE;scaleType=ImageView.ScaleType.CENTER_CROP }
        stage.addView(still,FrameLayout.LayoutParams(dp(169),-1,Gravity.CENTER))
        val agents=column()
        stage.addView(agents,FrameLayout.LayoutParams(dp(62),-1,Gravity.END))
        listOf(0,3,11).forEach { i->
            val seat=TeamRoster.video[i]
            agents.addView(SeatView(this,seat).apply {
                setOnClickListener { if(!busy) when(i) { 0->find(false);3->narrate();else->editScene() } }
            },LinearLayout.LayoutParams(-1,0,1f))
        }
        preview.setOnClickListener { if(preview.isPlaying)preview.pause() else preview.start() }
        preview.setOnErrorListener { _,_,_-> state.text="Preview unsupported • Replace this clip";true }
        waveform=ReelWave(this)
        root.addView(waveform,LinearLayout.LayoutParams(-1,dp(46)))
        val timeline=HorizontalScrollView(this);strip=LinearLayout(this);timeline.addView(strip)
        root.addView(timeline,LinearLayout.LayoutParams(-1,dp(76)))
        caption=input("Scene caption • తెలుగు")
        scenePanel.addView(caption)
        val tools=LinearLayout(this);scenePanel.addView(tools)
        tools.label("Replace",14){editScene()}
        tools.label("Undo",14){undo?.let { (i,old)->scenes[i]=old;undo=null;show(i) }}
        tools.label("Telugu VO",14){narrate()}
        val edits=LinearLayout(this);scenePanel.addView(edits)
        edits.label("Move left",13){move(-1)}
        edits.label("Move right",13){move(1)}
        edits.label("Beat sync",13){beatSync()}
        val ai=column()
        ai.label("Photo motion  •  Gemini narration",14)
        val keyframes=LinearLayout(this);ai.addView(keyframes)
        keyframes.label("+ Photo",14){photoPicker.launch(arrayOf("image/*"))}
        keyframes.label("Camera path",14){camera()}
        keyframes.label("Light",14){grade()}
        ai.label("Gemini • Generate storyboard",16){generateBoard()}
        ai.label("Check Gemini connection",14){
            runTask("Testing Gemini with a sample sunrise topic…"){
                val plan=ReelEngine.board("Sunrise over a lake",language)
                state.text="Gemini connected • "+plan.size+" scenes • "+plan.first().line
            }
        }
        ai.label("Wan 2.2   •   Generate shot   ·   Experimental",15){wanShot()}
        ai.label("Text → illustrated reel",16){promptReel()}
        ai.label("Regenerate scene",14){if(scenes.isNotEmpty()){saveCaption();find(true)} else state.text="Choose a scene first"}
        modePanels=listOf(director,scenePanel,ai)
        modePanels.forEach{root.addView(it)}
        switchMode(0)
        val config=LinearLayout(this);root.addView(config)
        config.label("Language",14){
            AlertDialog.Builder(this).setTitle("Narration").setItems(arrayOf("Telugu","English")){_,i->
                language=if(i==0)"Telugu" else "English"
                state.text="Narration • "+language
                tools.getChildAt(2).let{(it as TextView).text=language+" VO"}
                (quick.getChildAt(0) as TextView).text="Create "+language+" reel • Stock"
            }.show()
        }
        config.label("Format",14){format()}
        config.label("Grade",14){grade()}
        music=CheckBox(this).apply {text="Background music";setTextColor(Color.WHITE);isChecked=true}
        val sound=LinearLayout(this);root.addView(sound)
        sound.addView(music,LinearLayout.LayoutParams(0,-2,1f))
        sound.label("My voice",14){
            if(scenes.isEmpty()) state.text="Add clips before audio"
            else recording.launch(arrayOf("audio/*"))
        }
        primaryAction=root.label("Create video",18){export()}.apply {setTextColor(Color.rgb(4,23,30));background=android.graphics.drawable.GradientDrawable().apply {cornerRadius=dp(18).toFloat();setColor(accents[1])}}
        watchExport()
        val more=LinearLayout(this);root.addView(more)
        more.label("Batch   •   Up to 6 reels",14){batch()}
        more.label("New reel",14){
            AlertDialog.Builder(this).setMessage("Clear the current timeline? Saved videos stay in Movies.")
                .setPositiveButton("Clear"){_,_->
                    preview.stopPlayback()
                    still.visibility=View.GONE;still.setImageDrawable(null)
                    primaryAction.text="Create video";scenes.clear();waveform.update(null,scenes,0,accents[mode]);strip.removeAllViews();selected=0;voice=null;output=null;undo=null;replace=false
                    caption.setText("");topic.setText("");state.text="Ready for a new reel"
                }.setNegativeButton("Cancel",null).show()
        }
        root.label("Sources & credits",14){
            AlertDialog.Builder(this).setTitle("Source pages").setMessage(scenes.joinToString("\n\n"){it.source}).setPositiveButton("OK",null).show()
        }
        val request=intent.getStringExtra("topic")
        if(!request.isNullOrBlank() && savedInstanceState==null){
            topic.setText(request)
            val seconds=intent.getIntExtra("seconds",0)
            startVoice(if(seconds in 3..180) seconds else 30)
        } else if(savedInstanceState==null && intent.getBooleanExtra("askTopic",false)) make(30)
    }
    private fun switchMode(i:Int){
        if(::caption.isInitialized) saveCaption()
        mode=i
        studioTitle.text=modes[i];studioTitle.setTextColor(accents[i])
        modePanels.forEachIndexed { index,panel ->
            panel.visibility=if(index==i) View.VISIBLE else View.GONE
            modeButtons[index].setTextColor(if(index==i) accents[i] else Color.LTGRAY)
            modeButtons[index].isSelected=index==i
            modeButtons[index].background=android.graphics.drawable.GradientDrawable().apply{
                cornerRadius=dp(16).toFloat()
                setColor(if(index==i) (accents[i] and 0xffffff) or 0x27000000 else 0xff131e30.toInt())
                if(index==i) setStroke(dp(1),accents[i])
            }
            val primary=panel as LinearLayout
            if(index==2 && primary.childCount>=3) (primary.getChildAt(2) as? TextView)?.setTextColor(accents[i])
        }
        waveform.update(voice,scenes,selected,accents[i])
    }
    private fun chooseLength(){
        val lengths=listOf(15,30,45,60,90,120,180)
        AlertDialog.Builder(this).setTitle("Stock footage • Reel duration").setItems(lengths.map{"$it seconds"}.toTypedArray()){_,i->make(lengths[i],true)}.show()
    }
    private fun move(delta:Int){
        saveCaption()
        val to=selected+delta
        if(to !in scenes.indices || selected !in scenes.indices) return
        val a=scenes[selected];val b=scenes[to]
        if(a.ms!=b.ms && voice!=null){state.text="Voice locked • move equal lengths or replace";return}
        scenes[selected]=if(voice==null)b else b.copy(caption=a.caption)
        scenes[to]=if(voice==null)a else a.copy(caption=b.caption)
        undo=null;show(to)
    }
    private fun beatSync(){
        if(voice!=null){state.text="Voice locked • sync before narration";return}
        if(scenes.isEmpty())return
        saveCaption()
        scenes.indices.forEach { i->val shot=scenes[i]
            if(shot.ms>=1800L) scenes[i]=shot.copy(ms=shot.ms/600*600)
        }
        undo=null;music.isChecked=true;show(selected);state.text="100 BPM • cuts snapped to 600 ms"
    }
    private fun format(){
        val codec=ReelEngine.uhdCodec()
        val choices=if(codec!=null) arrayOf("1080p • cut","1080p • fade","4K • cut","4K • fade","Test 4K • 3s")
            else arrayOf("1080p • cut","1080p • fade")
        AlertDialog.Builder(this).setTitle(if(codec==null)"1080p • No 4K encoder" else "9:16 • 4K "+codec.substringAfter('/')).setItems(choices){_,i->
            if(i==4){
                runTask("Checking 4K encoder…"){
                    val shots=ReelEngine.cards(this,3).map { it.copy(ms=3000L,caption="JARVIS 4K") }
                    try{
                        val uri=ReelEngine.export(this,shots,null,true,ReelStyle(uhd=true))
                        if(uri.scheme=="content") contentResolver.delete(uri,null,null)
                        else uri.path?.let{File(it).delete()}
                        state.text="4K verified • 2160 × 3840"
                    }finally{ shots.forEach { it.uri.path?.let{p->File(p).delete()} } }
                }
                return@setItems
            }
            style=style.copy(uhd=i>=2,fade=i%2==1)
            state.text=choices[i]
        }.show()
    }
    private fun grade(){
        val choices=arrayOf("Original","Warm amber","Cool blue")
        AlertDialog.Builder(this).setTitle("Colour grade").setItems(choices){_,i->
            style=style.copy(grade=i);state.text="On export • "+choices[i]
        }.show()
    }
    private fun camera(){
        if(selected !in scenes.indices){state.text="Add a photo or select a clip";return}
        saveCaption()
        val choices=arrayOf("Push in","Pull out","Pan left → right","Pan right → left","Still")
        AlertDialog.Builder(this).setTitle("Camera • scene "+(selected+1)).setItems(choices){_,i->
            val s=scenes[selected];undo=selected to s
            scenes[selected]=s.copy(motion=listOf(1,2,3,3,4)[i],startX=if(i==2)1f else -1f,endX=if(i==2)-1f else 1f)
            state.text="On export • "+choices[i]
        }.show()
    }
    private val photoPicker=registerForActivityResult(ActivityResultContracts.OpenDocument()){ uri ->
        if(uri!=null && !busy) runTask("Preparing photo…"){
            require(scenes.size<30){"30 scene limit"}
            val file=withContext(Dispatchers.IO){
                val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
                contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it,null,bounds) }
                val opts=BitmapFactory.Options().apply{
                    inSampleSize=1
                    while(maxOf(bounds.outWidth,bounds.outHeight)/inSampleSize>2560) inSampleSize*=2
                }
                val bmp=requireNotNull(contentResolver.openInputStream(uri)!!.use{BitmapFactory.decodeStream(it,null,opts)}){"Unreadable photo"}
                val dir=File(cacheDir,"reelSources").apply{mkdirs()}
                val f=File.createTempFile("user",".jpg",dir)
                try { f.outputStream().use{check(bmp.compress(Bitmap.CompressFormat.JPEG,94,it))} } finally {bmp.recycle()}
                f
            }
            replace=false;insert(listOf(Shot(Uri.fromFile(file),"","Device photo",6000,true)))
        }
    }
    private fun wanShot(){
        if(scenes.size>=30){state.text="30 scene limit";return}
        val frame=scenes.getOrNull(selected)?.takeIf{it.photo}
        val last=scenes.getOrNull(selected+1)?.takeIf{it.photo}
        val names=mutableListOf("Text → portrait → video")
        if(frame!=null) names.add("Animate photo "+(selected+1))
        if(frame!=null && last!=null) names.add("Between photos "+(selected+1)+" and "+(selected+2))
        state.text="Not started • Confirm to send to Wan"
        fun confirm(index:Int){
                val files=listOfNotNull(frame,last).take(index).map{ File(requireNotNull(it.uri.path)) }
                val field=input("Describe the scene and camera motion").apply{
                    setText(topic.text);setBackgroundColor(Color.rgb(5,17,38))
                }
                val target=when(index){
                    0->"Your prompt goes to FLUX.1 Schnell and Wan. The generated image goes to Wan."
                    1->"Your prompt and photo "+(selected+1)+" go to zerogpu-aoti / Wan."
                    else->"Your prompt and both selected photos go to r3gm / Wan."
                }
                AlertDialog.Builder(this).setTitle("Wan 2.2 • 3.5s • "+names[index])
                    .setMessage(target+" These are third-party Hugging Face Spaces. Avoid private content. Free GPU access is limited and may fail.")
                    .setView(field).setNegativeButton("Cancel"){_,_->state.text="Cancelled • Nothing sent"}
                    .setOnCancelListener{state.text="Cancelled • Nothing sent"}
                    .setPositiveButton("Send & generate"){_,_->
                        val prompt=field.text.toString().trim()
                        topic.setText(prompt)
                        val standalone=scenes.isEmpty()
                        runTask("Connecting to Hugging Face…",offerStock=standalone){
                            require(prompt.length in 1..800){"Enter 1–800 characters"}
                            val shot=withTimeout(660000L){
                                WanStudio.generate(applicationContext,prompt,files){msg->runOnUiThread{if(busy) state.text=msg}}
                            }
                            replace=false
                            insert(listOf(shot))
                            switchMode(1)
                            if(standalone){
                                render(music.isChecked)
                                state.text="Saved • Wan video • Movies/JARVIS"
                            } else state.text="Wan shot added • Review and Export MP4"
                        }
                    }.show()
        }
        if(names.size==1) confirm(0)
        else AlertDialog.Builder(this).setTitle("Wan 2.2 • 3.5 second shot")
            .setItems(names.toTypedArray()){_,index->confirm(index)}
            .setNegativeButton("Cancel"){_,_->state.text="Cancelled • Nothing sent"}.show()
    }
    private fun generateBoard(){
        val subject=topic.text.toString().trim()
        if(subject.isBlank()){topic.error="Enter a topic";return}
        if(scenes.isNotEmpty()){state.text="Start a New reel first";return}
        runTask("Gemini • Storyboard…"){
            val plan=ReelEngine.board(subject,language)
            val media=mutableListOf<Shot>()
            for((i,entry) in plan.withIndex()){
                state.text="Scene "+(i+1)+" / "+plan.size+" • "+entry.search
                val clip=withTimeout(30000L){
                    ReelEngine.collect(this@VideoStudio,entry.search,1,media.map{it.source}.toSet(),videoOnly=true){}.first()
                }
                media.add(clip.copy(caption=entry.line,motion=entry.move,startX=-1f,endX=1f))
            }
            replace=false
            insert(media)
            switchMode(1)
            state.text="Gemini • "+media.size+" stock clips • Review before export"
        }
    }
    private fun promptReel(){
        if(scenes.isNotEmpty()){state.text="Use New reel to start a separate script";return}
        val field=input("One scene per line • up to 30").apply {
            setText(topic.text);maxLines=10;setBackgroundColor(Color.rgb(5,17,38))
        }
        AlertDialog.Builder(this).setTitle("Illustrated text • 6s per line").setView(field)
            .setPositiveButton("Render"){_,_->
                val lines=field.text.lines().map{it.trim()}.filter{it.isNotBlank()}
                runTask("Drawing scenes…"){
                    require(lines.size in 1..30){"Enter 1–30 lines"}
                    val shots=ReelEngine.cards(this,lines.size*6).mapIndexed{i,s->s.copy(caption=lines[i])}
                    replace=false;insert(shots);render(music.isChecked)
                }
            }.setNegativeButton("Cancel",null).show()
    }
    private fun watchExport(){
        val work=androidx.work.WorkManager.getInstance(this)
        val prefs=getSharedPreferences("reel_jobs",MODE_PRIVATE)
        lifecycleScope.launch {
            var watched=""
            while(isActive){
                val id=prefs.getString("last","").orEmpty()
                if(id.isNotBlank() && id!=watched){
                    watched=id
                    work.getWorkInfoByIdLiveData(java.util.UUID.fromString(id)).observe(this@VideoStudio){ info->
                        if(id!=watched || info==null || (busy && !rendering) || (!busy && topic.text.isNotBlank())) return@observe
                        if(info.state.isFinished){
                            progress.visibility=View.GONE
                            if(!busy && scenes.isEmpty() && topic.text.isNullOrBlank()){
                                val saved=info.outputData.getString("uri")
                                state.text=if(saved!=null) "Last export • Saved" else info.outputData.getString("reason") ?: "Export stopped"
                                if(saved!=null) output=Uri.parse(saved)
                            }
                        }else{
                            val pct=info.progress.getInt("percent",-1)
                            progress.visibility=View.VISIBLE;progress.isIndeterminate=pct<0
                            if(pct>=0) progress.progress=pct
                            state.text=when{
                                info.runAttemptCount>0 && info.state==androidx.work.WorkInfo.State.ENQUEUED->"Retry pending"
                                pct>=0->"Rendering • "+pct+"%"
                                else->"Preparing export…"
                            }
                        }
                    }
                }
                delay(750)
            }
        }
    }
    private fun chooseStyle(){
        val panel=column().apply { setPadding(dp(20),dp(12),dp(20),dp(8));setBackgroundColor(Color.rgb(5,17,38)) }
        val brand=input("Optional @handle or end card").apply { setText(style.brand);isSingleLine=true }
        panel.addView(brand)
        val pulse=CheckBox(this).apply { text="Voice animation";setTextColor(Color.WHITE);isChecked=style.pulse }
        panel.addView(pulse)
        val accents=listOf(0xFF5DFFDF.toInt(),0xFFFFD262.toInt(),0xFFFF92D8.toInt())
        val choice=RadioGroup(this)
        listOf("Mint","Gold","Rose").forEachIndexed { i,name ->
            choice.addView(RadioButton(this).apply { id=View.generateViewId();text=name;setTextColor(accents[i]);isChecked=style.accent==accents[i] })
        }
        panel.addView(choice)
        AlertDialog.Builder(this).setTitle("Captions & end card").setView(panel)
            .setPositiveButton("Apply"){_,_->
                val index=choice.indexOfChild(choice.findViewById<View>(choice.checkedRadioButtonId))
                style=style.copy(accent=accents.getOrElse(index){ accents.first() },pulse=pulse.isChecked,brand=brand.text.toString().trim().take(60))
            }.setNegativeButton("Cancel",null).show()
    }
    private fun startVoice(seconds:Int){
        val prompt=topic.text.toString()
        if(Regex("""(?i)\b(wan|ai|text.to.video)\b|ఏఐ|ఏ ఐ""").containsMatchIn(prompt)){
            wanShot()
        } else make(seconds,true)
    }
    private fun make(seconds:Int,stockChosen:Boolean=false){
        val q=topic.text.toString().trim()
        if(q.isBlank()){
            state.text="Not started • Enter a topic"
            val field=input("ఉదా. హనుమంతుడు").apply { setTextColor(Color.WHITE);setBackgroundColor(Color.rgb(5,17,38)) }
            val dialog=AlertDialog.Builder(this).setTitle("ఏ అంశంపై వీడియో కావాలి?")
                .setView(field).setPositiveButton("Create • "+seconds+"s",null)
                .setNegativeButton("Cancel",null).show()
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if(field.text.isNullOrBlank()) field.error="టాపిక్ ఇవ్వండి"
                else {topic.setText(field.text.toString().trim());dialog.dismiss();make(seconds,stockChosen)}
            }
            return
        }
        if(!stockChosen && scenes.isEmpty() && ReelPlan.cinematic(q)){
            state.text="Not started • Choose AI or stock footage"
            AlertDialog.Builder(this).setTitle("Choose video source")
                .setMessage("AI creates a new short shot if a free GPU is available. Stock edits existing footage and may differ from your description.")
                .setPositiveButton("AI shot • 3.5s"){_,_->wanShot()}
                .setNegativeButton("Stock • ${seconds}s"){_,_->make(seconds,true)}
                .setNeutralButton("Cancel",null).show()
            return
        }
        val bed=music.isChecked
        runTask("Finding clips…"){
            saveCaption()
            require(voice==null && scenes.all {it.caption.isBlank()}){"Already edited • Export MP4 or start a new reel"}
            if(scenes.isEmpty()){
                val clips=withTimeout(120000L) {
                    ReelEngine.collect(this@VideoStudio,q,30,prefs.getStringSet("used",emptySet()).orEmpty(),
                        seconds*1000L,videoOnly=true){ msg->runOnUiThread { if(busy) state.text=msg } }
                }
                replace=false
                insert(clips)
                val available=clips.sumOf { it.ms }
                if(available<seconds*1000L){
                    switchMode(1)
                    state.text="Only ${available/1000f}s of footage • Add clips or Export MP4 for a shorter cut"
                    val shortSeconds=(available/1000L).toInt()
                    if(shortSeconds>=2 && !isFinishing && !isDestroyed){
                        AlertDialog.Builder(this@VideoStudio).setTitle("Shorter reel?")
                            .setMessage("Found ${shortSeconds}s of footage for your ${seconds}s request.")
                            .setPositiveButton("Create ${shortSeconds}s"){_,_->make(shortSeconds,true)}
                            .setNegativeButton("Edit clips",null).show()
                    }
                    return@runTask
                }
            }
            val duration=minOf(seconds*1000L,scenes.sumOf {it.ms})
            require(duration>=seconds*1000L){"Add footage or choose a shorter duration • Export MP4 saves the current timeline"}
            val durations=ReelPlan.cuts(scenes.map {it.ms},duration)
            val cut=durations.mapIndexed { i,ms->scenes[i].copy(ms=ms) }
            state.text="Writing hook & $language voice…"
            var draft=""
            val ready=try {
                val n=ReelEngine.narrate(q,maxOf(1,(duration/1200).toInt()),language)
                val timed=ReelEngine.subtitles(cut,n)
                voice=n.pcm
                timed
            } catch(e:Exception) {
                currentCoroutineContext().ensureActive()
                draft="No voice • "
                voice=null
                val hanuman=listOf("హనుమ","ఆంజనేయ","hanuman").any { q.contains(it,true) }
                val lines=if(hanuman && language=="Telugu") listOf("హనుమంతుడి బలం ఎక్కడుంది?", "సముద్రం దాటిన ధైర్యంలో",
                    "సీతమ్మకు అందించిన ఓదార్పులో", "సంజీవని కోసం కొండను మోసిన సేవలో",
                    "ఆ బలానికి మూలం రామభక్తి", "సేవలో వినయం", "సంకటంలో ధైర్యం", "జై హనుమాన్") else listOf(q.take(60))
                if((!hanuman || language!="Telugu") && cut.all {it.source=="JARVIS • Illustrated text"})
                    error("No stock media or voice • Add clips or My voice, then Export MP4")
                cut.mapIndexed { i,shot -> shot.copy(caption=lines.getOrNull(i).orEmpty()) }
            }
            scenes.clear();scenes.addAll(ready);undo=null
            show(0)
            render(bed)
            val kind=if(cut.all { it.source=="JARVIS • Illustrated text" }) "Illustrated text • " else if(cut.any { it.photo }) "Photo motion • " else ""
            state.text="Saved • "+draft+kind+(duration/1000)+"s • Movies/JARVIS"
        }
    }
    private suspend fun render(bed:Boolean) {
        state.text="Rendering & checking MP4…"
        preview.stopPlayback()
        rendering=true
        try { output=ReelWorker.submit(applicationContext,scenes.toList(),voice,bed,style) }
        finally { rendering=false }
        record(scenes)
        state.text="Saved • Tap to replay"
        still.visibility=View.GONE
        preview.setOnPreparedListener { it.start() }
        preview.setVideoURI(output)
    }
    private fun runTask(label:String,offerStock:Boolean=false,block:suspend ()->Unit) {
        if(busy)return
        lifecycleScope.launch {
            busy=true
            val start=android.os.SystemClock.elapsedRealtime()
            elapsed.visibility=View.VISIBLE
            val clock=launch {
                while(isActive){
                    elapsed.text="Working • "+((android.os.SystemClock.elapsedRealtime()-start)/1000)+"s"
                    delay(1000)
                }
            }
            currentFocus?.clearFocus()
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(topic.windowToken,0)
            scroller.post { scroller.smoothScrollTo(0,0) }
            progress.visibility=View.VISIBLE;progress.isIndeterminate=true
            state.text=label
            caption.isEnabled=false;topic.isEnabled=false;music.isEnabled=false
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            try{block()}
            catch(e:Exception){
                if(e is CancellationException && e !is TimeoutCancellationException) throw e
                currentCoroutineContext().ensureActive()
                val failedAt=state.text.toString()
                val reason=if(e is TimeoutCancellationException) "Timed out" else e.message ?: e.javaClass.simpleName
                state.text="Stopped • "+failedAt.take(48)+" • "+reason.take(150)
                if(!isFinishing && !isDestroyed){
                    val dialog=AlertDialog.Builder(this@VideoStudio)
                        .setTitle("Video Studio").setMessage(state.text).setPositiveButton("OK",null)
                    if(offerStock && scenes.isEmpty() && topic.text.isNotBlank())
                        dialog.setNeutralButton("Try 15s stock"){_,_->make(15,true)}
                    dialog.show()
                }
            }
            finally{clock.cancel();elapsed.visibility=View.GONE;busy=false;progress.visibility=View.GONE;caption.isEnabled=true;topic.isEnabled=true;music.isEnabled=true
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)}
        }
    }
    private fun saveCaption(){
        if(selected in scenes.indices)scenes[selected]=scenes[selected].copy(caption=caption.text.toString())
    }
    private fun show(i:Int){
        primaryAction.text="Export MP4"
        selected=i
        val s=scenes[i]
        waveform.update(voice,scenes,i,accents[mode])
        state.text="Scene ${i+1}/${scenes.size}   •   ${scenes.sumOf { it.ms }/1000}s   •   Tap to play"
        caption.setText(s.caption)
        preview.stopPlayback()
        still.visibility=if(s.photo) View.VISIBLE else View.GONE
        if(s.photo){
            still.setImageURI(s.uri)
            state.text="Photo • "+(i+1)+" / "+scenes.size+" • Motion on export"
        }else{
            preview.setOnPreparedListener { it.seekTo(100) }
            preview.setVideoURI(s.uri)
        }
        strip.removeAllViews()
        scenes.forEachIndexed { n,item->
            val frame=ImageView(this).apply {
                setBackgroundColor(if(n==i) Color.CYAN else Color.DKGRAY); setPadding(5,5,5,5)
                scaleType=ImageView.ScaleType.CENTER_CROP
                contentDescription="Scene ${n+1}"
                setOnClickListener { if(!busy) {saveCaption();show(n)} }
            }
            val cell=FrameLayout(this)
            cell.addView(frame,FrameLayout.LayoutParams(-1,-1))
            cell.addView(TextView(this).apply{
                text=" "+(n+1)+"  ·  "+(item.ms/1000f)+"s "
                textSize=11f;setTextColor(Color.WHITE);setBackgroundColor(0xbb07111c.toInt())
            },FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.START))
            strip.addView(cell,LinearLayout.LayoutParams(dp(84),dp(70)))
            lifecycleScope.launch {
                val bmp=withContext(Dispatchers.IO) {
                    if(item.photo) return@withContext BitmapFactory.decodeFile(item.uri.path,BitmapFactory.Options().apply {inSampleSize=4})
                    val m=MediaMetadataRetriever()
                    try { m.setDataSource(this@VideoStudio,item.uri)
                        if(android.os.Build.VERSION.SDK_INT>=27)m.getScaledFrameAtTime(100000,2,200,160) else m.getFrameAtTime()
                    }catch(_:Exception){null}finally{m.release()}
                }
                frame.setImageBitmap(bmp)
            }
        }
    }

    private fun insert(items:List<Shot>){
        saveCaption()
        if(replace && selected in scenes.indices && items.isNotEmpty()){
            val old=scenes[selected]
            require(items.first().ms>=old.ms){"Replacement is too short"}
            undo=selected to old
            scenes[selected]=items.first().copy(ms=old.ms,caption=old.caption)
            show(selected)
        }else{
            require(items.isNotEmpty()){"30 scene limit"}
            val start=scenes.size
            scenes.addAll(items);show(start)
        }
    }
    private fun find(swap:Boolean){
        replace=swap
        val q=topic.text.toString().trim()
        runTask("Searching Commons…"){
            require(q.isNotEmpty()){"Enter a topic first"}
            val used=prefs.getStringSet("used", emptySet()).orEmpty()+scenes.map { it.source }
            insert(ReelEngine.collect(this,q,if(swap)1 else minOf(5,30-scenes.size),used){ text->runOnUiThread{state.text=text} })
        }
    }
    private fun editScene(){
        if(scenes.isEmpty())return
        AlertDialog.Builder(this).setTitle("Scene ${selected+1} • keep voice and captions")
            .setItems(arrayOf("Replace from Commons","Replace from device","Compare original","Show current")){_,which->
                when(which){
                    0->find(true)
                    1->{replace=true;picker.launch(arrayOf("video/*"))}
                    2->undo?.takeIf { it.first==selected }?.let {
                        still.visibility=if(it.second.photo) View.VISIBLE else View.GONE
                        if(it.second.photo) still.setImageURI(it.second.uri) else {preview.setVideoURI(it.second.uri);preview.start()}
                    }
                    3->show(selected)
                }
            }.show()
    }
    private fun narrate(){
        val q=topic.text.toString().trim()
        runTask("Generating $language narration…"){
            require(q.isNotBlank() && scenes.isNotEmpty()){"Add topic and clips first"}
            val n=ReelEngine.narrate(q,(scenes.sumOf {it.ms}/1200).toInt(),language)
            val next=ReelEngine.subtitles(scenes,n)
            scenes.clear();scenes.addAll(next);undo=null;voice=n.pcm;show(0)
        }
    }
    private fun export(){
        if(scenes.isEmpty()){
            if(mode==2) wanShot() else make(30)
            return
        }
        saveCaption()
        runTask("Rendering MP4…"){
            render(music.isChecked)
        }
    }
    private fun record(items:List<Shot>){
        val used=prefs.getStringSet("used",emptySet()).orEmpty()+items.map {it.source}
        prefs.edit().putStringSet("used",used).putString("videoStatus","Last export  •  ${items.size} scenes").apply()
    }
    private fun batch(){
        val terms=input("One English topic per line").apply { setText(topic.text);maxLines=6 }
        AlertDialog.Builder(this).setTitle("Reels with $language narration").setView(terms)
            .setPositiveButton("Render"){_,_->
                val topics=terms.text.lines().map{it.trim()}.filter { it.isNotEmpty() }.take(6)
                runTask("Preparing reels"){
                    require(topics.isNotEmpty()){"Add a topic"}
                    var done=0
                    for(q in topics) {
                        try{
                            state.text="Reel ${done+1} • $q"
                            val items=ReelEngine.collect(this,q,5,prefs.getStringSet("used",emptySet()).orEmpty(),videoOnly=true){}
                            val n=ReelEngine.narrate(q,(items.sumOf{it.ms}/1200).toInt(),language)
                            ReelWorker.submit(applicationContext,ReelEngine.subtitles(items,n),n.pcm,music.isChecked,style)
                            record(items);done++
                        }catch(e:CancellationException){throw e}catch(e:Exception){state.text="Saved $done • "+e.message?.take(80);return@runTask}
                    }
                    state.text="Saved $done reels"
                }
            }.setNegativeButton("Cancel",null).show()
    }
    override fun onPause(){active=null;preview.pause();super.onPause()}
    override fun onDestroy(){preview.stopPlayback();super.onDestroy()}
}
