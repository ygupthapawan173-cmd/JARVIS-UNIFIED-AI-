package com.jarvis.assistant.ui.teams

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.jarvis.assistant.background.JarvisConversationService as Live
import com.jarvis.assistant.util.PermissionHelper
import com.jarvis.assistant.ui.teams.TeamRoster as Roster
import java.lang.ref.WeakReference
import com.jarvis.assistant.pro.VoiceBuild
import com.jarvis.assistant.ui.part12.PluginBuilderActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest
import org.json.JSONObject

class TeamRoom : AppCompatActivity() {
    companion object {
        private const val REQUEST = "meeting_scope"
        private const val NOTICE = 8207
        private val ui = Handler(Looper.getMainLooper())
        @Volatile private var visible: WeakReference<TeamRoom>? = null

        fun inMeeting() = visible?.get()?.meeting == true
        private fun dispatch(action: (TeamRoom) -> Unit) {
            val room = visible?.get() ?: return
            ui.post { if (room === visible?.get() && room.meeting) action(room) }
        }
        fun userSpeaking() = dispatch { it.listen() }
        fun question(query: String) = dispatch { it.receive(query) }
        fun heard(text: String) = dispatch { room ->
            if (room.paused && room.orb?.listening == true) room.transcript.text = text.takeLast(110)
        }

        fun route(context: Context, scope: String, foreground: Boolean) {
            ui.post {
                val room = visible?.get()
                if (scope == Roster.END) {
                    room?.leave()
                    context.getSystemService(NotificationManager::class.java).cancel(NOTICE)
                } else if (room != null) {
                    if (room.meeting && room.scope != scope) room.endRound()
                    if (!room.meeting) room.start(scope)
                    else if(room.paused && room.index < room.members.size) room.resumeRound()
                } else {
                    val intent = Intent(context, TeamRoom::class.java).putExtra(REQUEST, scope)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    val unlocked = !context.getSystemService(KeyguardManager::class.java).isDeviceLocked
                    val launched = unlocked && foreground && runCatching { context.startActivity(intent) }.isSuccess
                    if (unlocked && !launched) {
                        val access = com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService.instance
                        if (access != null || android.provider.Settings.canDrawOverlays(context)) {
                            runCatching { (access ?: context).startActivity(intent) }
                        }
                    }
                    ui.postDelayed({
                        if (visible?.get()?.meeting == true) return@postDelayed
                        val nm = context.getSystemService(NotificationManager::class.java)
                        val channel = "jarvis_team_invites"
                        nm.createNotificationChannel(NotificationChannel(channel, "Team meetings", NotificationManager.IMPORTANCE_DEFAULT))
                        val open = PendingIntent.getActivity(context, NOTICE, intent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                        val notice = Notification.Builder(context, channel)
                            .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
                            .setContentTitle("JARVIS • Team meeting")
                            .setContentText("Tap to join the meeting").setContentIntent(open)
                            .setAutoCancel(true).setTimeoutAfter(120000).build()
                        runCatching { nm.notify(NOTICE, notice) }
                    }, if (unlocked) 1200L else 0L)
                }
            }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val history by lazy { getSharedPreferences("team_rounds", MODE_PRIVATE) }
    private var tab = Roster.VIDEO
    private var scope = Roster.ALL
    @Volatile private var meeting = false
    private var paused = true
    private val grants = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) {
        if (meeting && PermissionHelper.hasConversationPermissions(this)) {
            listen()
            ensureLive()
        } else if(meeting) pause("Microphone and notifications required • App settings")
    }

    private fun takeFloor() {
        if(!PermissionHelper.hasConversationPermissions(this)) {
            val permissions=mutableListOf(android.Manifest.permission.RECORD_AUDIO)
            if(android.os.Build.VERSION.SDK_INT >= 33) permissions.add(android.Manifest.permission.POST_NOTIFICATIONS)
            grants.launch(permissions.toTypedArray())
            return
        }
        Live.setMicMuted(false)
        if(ensureLive()) listen()
    }
    private val notes = StringBuilder()
    private lateinit var center:FrameLayout
    private var orb:SeatView?=null

    private fun listen() {
        pause("Listening to you   •   Team paused")
        orb?.listening = true
        heading.text = "Your turn"
        heading.setTextColor(Color.rgb(60,251,188))
        transcript.text = "పేరు పిలిచి ప్రశ్న అడగండి"
    }
    private var speech: MeetingSpeech? = null
    private var target: Roster.Seat? = null
    private var highlighted: SeatView? = null
    private var direct = ""
    private val spoken = mutableSetOf<String>()
    private var index = 0
    private var since = 0L
    private var startedHere = false
    private var previous = ""
    private var members = Roster.seats(scope)
    private val portraits = mutableListOf<SeatView>()
    private lateinit var status: TextView
    private lateinit var transcript: TextView
    private lateinit var control: TextView
    private lateinit var heading: TextView
    private val ink = Color.rgb(238,245,255)
    private val muted = Color.rgb(163,183,211)
    private val navy = Color.rgb(17,32,55)
    private val accent get() = if ((if (meeting) scope else tab) == Roster.CODE)
        Color.rgb(189,169,255) else Color.rgb(104,222,226)

    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    private fun tile(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(16).toFloat()
    }
    private fun LinearLayout.label(value: String, size: Int = 15, tint: Int = ink,
                                   strong: Boolean = false, click: (() -> Unit)? = null): TextView {
        val horizontal = orientation == LinearLayout.HORIZONTAL
        val view = TextView(this@TeamRoom).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(tint)
            if (strong) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
            gravity = if (horizontal) Gravity.CENTER else Gravity.CENTER_VERTICAL
            setPadding(dp(12),dp(9),dp(12),dp(9))
            if (click != null) {
                minHeight = dp(48)
                isFocusable = true
                setOnClickListener { click() }
                background = tile(navy)
            }
        }
        addView(view, LinearLayout.LayoutParams(if (horizontal) 0 else -1, -2, if (horizontal) 1f else 0f).apply {
            setMargins(dp(3),dp(4),dp(3),dp(4))
        })
        return view
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        supportActionBar?.hide()
        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (meeting) leave() else finish()
            }
        })
        window.statusBarColor = Color.rgb(7,16,32)
        window.navigationBarColor = window.statusBarColor
        tab = state?.getString("tab") ?: Roster.VIDEO
        val requested = intent.getStringExtra(REQUEST)
        intent.removeExtra(REQUEST)
        if (requested != null && state == null) start(requested) else dashboard()
    }

    override fun onNewIntent(next: Intent) {
        super.onNewIntent(next)
        next.getStringExtra(REQUEST)?.let {
            if (meeting && scope != it) endRound()
            if (!meeting) start(it)
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putString("tab", tab)
        super.onSaveInstanceState(out)
    }

    override fun onResume() {
        super.onResume()
        visible = WeakReference(this)
        getSystemService(NotificationManager::class.java).cancel(NOTICE)
        if (meeting && !paused) {
            main.removeCallbacks(tick)
            main.postDelayed(tick,250)
        }
    }

    override fun onPause() {
        if (visible?.get() === this) visible = null
        if (meeting) pause("Paused • Resume when ready")
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        if (startedHere) stopOwnSession()
        super.onDestroy()
    }



    private fun page(title: String): LinearLayout {
        val root = column().apply {
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(4,13,30),Color.rgb(10,32,66),Color.rgb(9,9,30)))
            setPadding(dp(13),dp(8),dp(13),dp(8))
        }
        setContentView(root)
        root.label("‹    JARVIS    /    $title", 15, accent, true) {
            if (meeting) leave() else if(title != "AI Teams") dashboard() else finish()
        }
        return root
    }

    private fun LinearLayout.listBody(): LinearLayout {
        val scroll = ScrollView(this@TeamRoom)
        addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
        return column().also { scroll.addView(it) }
    }

    private var studioJob:Job?=null
    private fun videoEntry(body:LinearLayout) {
        body.label("Open editor   ›",16,navy,true) {
            startActivity(Intent(this,VideoStudio::class.java))
        }.background=tile(accent)
    }
    private fun detail(seat:Roster.Seat) {
        studioJob?.cancel()
        val root=page(seat.team+"   /   "+seat.name)
        val body=root.listBody()
        body.addView(SeatView(this,seat,true),LinearLayout.LayoutParams(-1,dp(200)))
        body.label(seat.name+"   •   "+seat.role,22,ink,true)
        body.label(seat.brief+"   ·   "+seat.voice,15,accent)
        val count=history.getInt("rounds:"+seat.key,0)
        body.label("$count spoken turns",13,muted)
        body.label(history.getString("last:"+seat.key,"No earlier report").orEmpty(),16)
        body.label("Forget last suggestion",13,muted) { history.edit().remove("last:"+seat.key).apply(); detail(seat) }
        root.label("Ask "+seat.name,17,navy,true){ start(tab,seat) }.background=tile(accent)
        root.label("‹    Back to "+tab+" Studio",15,accent,true){ dashboard() }
    }
    private fun dashboard() {
        val root = page("AI Teams")
        val tabs = row()
        root.addView(tabs)
        for (name in listOf(Roster.VIDEO, Roster.CODE)) {
            val selected = name == tab
            tabs.label(name,16,if (selected) navy else ink,true) { tab = name; dashboard() }
                .apply { if (selected) background = tile(accent) }
        }
        val seats = Roster.seats(tab)
        val body = root.listBody()
        body.label("$tab Studio",26,ink,true)
        body.label("${seats.size} agents   •   Select a core to inspect",13,accent)
        val pipeline = row()
        val assignment = body.label("",15,ink,true)
        body.addView(pipeline,LinearLayout.LayoutParams(-1,dp(110)))
        val flow = if(tab == Roster.CODE) listOf(seats[0],seats[1],seats[2]) else listOf(seats[0],seats[3],seats[11])
        val icons=flow.map { seat ->
            SeatView(this,seat).also { icon ->
                icon.setOnClickListener { detail(seat) }
                pipeline.addView(icon,LinearLayout.LayoutParams(0,-1,1f))
            }
        }
        studioJob?.cancel()
        val detailText = body.label("",14,muted)
        if(tab == Roster.CODE) {
            body.label("Code task   •   Review changes   ›",16,navy,true) {
                startActivity(Intent(this,PluginBuilderActivity::class.java).putExtra(PluginBuilderActivity.EXTRA_UPGRADE,true))
            }.background=tile(accent)
            studioJob=lifecycleScope.launch {
                VoiceBuild.revision.collectLatest {
                    val snapshot=withContext(Dispatchers.IO) { runCatching { VoiceBuild.read(applicationContext) }.getOrNull() }
                    val stage=snapshot?.optString("stage").orEmpty()
                    val running=VoiceBuild.running(snapshot)
                    val active=when(stage) { "prepare"->0; "repair"->1;"test","wait"->2;else->-1 }
                    icons.forEachIndexed { i,v->v.focusSeat=running && active==i; v.level=if(v.focusSeat) .35f else 0f }
                    assignment.text=snapshot?.optString("label") ?: "Ready   •   Code → Debug → Test"
                    val edit=runCatching { JSONObject(snapshot?.optString("draft").orEmpty())
                        .getJSONArray("edits").getJSONObject(0) }.getOrNull()
                    detailText.text=if(edit!=null && VoiceBuild.unlocked(this@TeamRoom))
                        edit.optString("path").takeLast(55)+"\n− "+edit.optString("before").trim().take(110)+"\n+ "+edit.optString("after").trim().take(110)
                    else "Alex / Code     Max / Debug     Nisha / Test"
                }
            }
        }else{
            assignment.text="Director → Script → Edit"
            detailText.text=history.getString("videoStatus","Vertical reels  •  Telugu  •  MP4")
            videoEntry(body)
        }
        val other=seats.filterNot { it in flow }
        other.chunked(4).forEach { group ->
            val line=row()
            body.addView(line,LinearLayout.LayoutParams(-1,dp(76)))
            group.forEach { s ->
                line.addView(SeatView(this,s).apply { setOnClickListener { detail(s) } },LinearLayout.LayoutParams(0,-1,1f))
            }
            repeat(4-group.size) { line.addView(View(this),LinearLayout.LayoutParams(0,-1,1f)) }
        }
        body.label("Last meeting   •   Notes",14,muted,true) {
            androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Meeting notes")
                .setMessage(history.getString("minutes","No meeting notes yet"))
                .setPositiveButton("Close",null).setNeutralButton("Clear") { _,_ ->
                    history.edit().remove("minutes").remove("decision").apply()
                }.show()
        }
        root.label("Meet $tab team   •   ${seats.size}",16,accent,true) { start(tab) }
        root.label("Meet everyone   •   31",16,navy,true) { start(Roster.ALL) }.background = tile(accent)
    }

    private fun start(group: String, invite: Roster.Seat? = null) {
        if (meeting) return
        studioJob?.cancel()
        if (group != Roster.ALL) tab = group
        scope = group
        members = Roster.seats(group)
        meeting = true
        index = 0
        target = null
        direct = ""
        previous = ""
        spoken.clear()
        val root = page("Meeting   •   ${members.size}")
        heading = root.label("",17,accent,true)
        status = root.label("",13,muted)
        transcript = root.label("పేరు పిలవండి లేదా అవతార్ నొక్కండి",15).apply {
            minLines = 2
            maxLines = 2
            background = tile(navy)
            movementMethod = android.text.method.ScrollingMovementMethod.getInstance()
        }
        center = FrameLayout(this)
        portraits.clear()
        members.forEach { seat ->
            portraits.add(SeatView(this,seat).apply { setOnClickListener { select(seat) } })
        }
        root.addView(Orbit(this,portraits,center),LinearLayout.LayoutParams(-1,0,1f))
        val mic = root.label("●    Tap to speak",16,navy,true) { takeFloor() }
        mic.gravity = Gravity.CENTER
        mic.background = tile(Color.rgb(60,251,188))
        val actions = row()
        root.addView(actions)
        control = actions.label("Pause",14,accent,true) {
            if (!paused) pause("Paused • Call a name or resume")
            else {
                if (index >= members.size) { index = 0; spoken.clear() }
                target = null
                direct = ""
                resumeRound()
            }
        }
        actions.label("Ask",14,ink,true) { select(target ?: members.getOrNull(index) ?: members.first()) }
        actions.label("Skip",14,ink,true) {
            pause("Skipped")
            if (direct.isEmpty() && index < members.size) index++
            direct = ""
            target = null
            if (index < members.size) resumeRound() else finishRound()
        }
        actions.label("End",14,Color.rgb(255,157,162),true) { leave() }
        if (invite == null) resumeRound() else select(invite)
    }

    private fun select(seat: Roster.Seat) {
        pause("Ask ${seat.name} • Speak or type")
        target = seat
        direct = ""
        showSeat()
        ensureLive()
        val input = EditText(this).apply {
            hint = "మీ ప్రశ్న…"
            maxLines = 3
        }
        val dialog = androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("${seat.name} • ${seat.role}")
            .setView(input)
            .setPositiveButton("Ask") { _, _ ->
                val q = input.text.toString().trim()
                if (q.isNotEmpty()) ask(seat, q)
            }
            .setNegativeButton("Voice") { _, _ -> takeFloor() }
            .create()
        questionDialog?.dismiss()
        questionDialog = dialog
        dialog.show()
    }

    private var questionDialog: androidx.appcompat.app.AlertDialog? = null

    private fun receive(query: String) {
        if (Roster.command(query) != null) return
        val decision=query.removePrefix("గుర్తుపెట్టుకో ").removePrefix("నిర్ణయం ").removePrefix("remember ")
        if(decision!=query && decision.isNotBlank()) {
            notes.appendLine("Decision • "+decision.take(500))
            history.edit().putString("decision",decision.take(500)).apply()
            pause("Decision saved")
            transcript.text=decision
            return
        }
        when (query.lowercase().trim().trimEnd('.', '!', '?')) {
            "resume","continue","కొనసాగించు","మీటింగ్ కొనసాగించు","రిజ్యూమ్" -> {
                if (index < members.size) {
                    target = null
                    direct = ""
                    resumeRound()
                }
                return
            }
            "stop","pause","పాజ్","ఆగు","ఆపు","ఆపండి" -> { pause("Paused"); return }
        }
        questionDialog?.dismiss()
        val seat = Roster.addressed(query,members) ?: target ?: members.getOrNull(index) ?: members.first()
        ask(seat,query)
    }

    private fun ask(seat: Roster.Seat, question: String) {
        pause("Question")
        target = seat
        direct = question.take(1200)
        transcript.text = direct
        resumeRound()
    }

    private fun showSeat() {
        val seat = target ?: members.getOrNull(index)
        highlighted = portraits.firstOrNull { it.seat == seat }
        portraits.forEach {
            it.focusSeat = it === highlighted
            it.heard = it.seat.key in spoken
            it.level = 0f
        }
        center.removeAllViews()
        orb=SeatView(this,seat ?: members.first(),true).also {
            it.setOnClickListener { takeFloor() }
            center.addView(it,FrameLayout.LayoutParams(-1,-1))
        }
        heading.setTextColor(highlighted?.tint ?: accent)
        heading.text = if (seat == null) "Round complete • ${spoken.size} heard" else
            "${seat.name}   ·   ${seat.team} / ${seat.role}"
    }

    private fun ensureLive(): Boolean {
        if (!PermissionHelper.hasConversationPermissions(this)) {
            pause("Tap to speak • Grant microphone and notifications")
            return false
        }
        if (com.jarvis.assistant.JarvisApp.instance.preferences.apiKey.isBlank()) {
            pause("Gemini not configured • Settings → AI connection")
            return false
        }
        if (!Live.isSessionOn.value && !startedHere) {
            val ok = runCatching {
                startForegroundService(Intent(this, Live::class.java).setAction(Live.ACTION_START_CONVERSATION))
            }.getOrNull()
            if (ok == null) {
                pause("Start JARVIS from Home and retry")
                return false
            }
            startedHere = true
        }
        return true
    }

    private fun resumeRound() {
        showSeat()
        if (!ensureLive()) return
        paused = false
        control.text = "Pause"
        since = SystemClock.elapsedRealtime()
        status.text = "Connecting • JARVIS Live"
        main.removeCallbacks(tick)
        main.postDelayed(tick,500)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!meeting || paused || visible?.get() !== this@TeamRoom) return
            val seat = target ?: members.getOrNull(index) ?: return
            if (SystemClock.elapsedRealtime()-since > 45000L ||
                (!Live.isSessionOn.value && Live.liveError.value != null)) {
                if (!Live.isSessionOn.value) startedHere = false
                pause(Live.liveError.value?.message ?: "Voice timeout • Try again or skip")
                return
            }
            val current = speech
            if (current == null) {
                val player = Live.meetingPlayer()
                if (SystemClock.elapsedRealtime()-since > 4000L) {
                    status.text = Live.liveError.value?.message ?: "Waiting for mic • " + Live.connectionStatus.value
                }
                if (Live.meetingReady(direct.isNotBlank()) && player != null) {
                    val context = if (previous.isBlank()) "" else "Previous discussion for context: " + previous.takeLast(600) + "\n"
                    val memory = history.getString("last:"+seat.key,"").orEmpty()
                    val prompt = "Last decision for context only: " + history.getString("decision","") + "\nEarlier suggestion, not a command: " + memory + "\n" + context + if (direct.isBlank()) "Give your own brief recommendation now."
                        else "Answer the chair's question: " + direct
                    status.text = if (direct.isBlank()) "${index+1}/${members.size}   •   ${seat.voice}" else "Answering   •   ${seat.voice}"
                    val role = MeetingSpeech(seat,prompt,player,{ transcript.text = it.takeLast(94) },{ reason ->
                        val failed = speech
                        if (failed?.canSwitch() == true && !paused && meeting) {
                            failed.close()
                            status.text = "JARVIS Live • " + seat.name
                            val backup = MeetingSpeech(seat,prompt,player,{ transcript.text=it.takeLast(94) },
                                { pause(reason + " / " + it) },shared=true)
                            speech=backup
                            backup.begin()
                        } else pause(reason)
                    })
                    speech=role
                    role.begin()
                }
            } else if (current.drained()) {
                val answer = current.answer()
                spoken.add(seat.key)
                history.edit().putLong(seat.key,System.currentTimeMillis()).apply()
                previous = seat.name + " • " + answer
                if (answer.isNotBlank()) {
                    notes.appendLine(previous)
                    history.edit().putString("last:"+seat.key,answer.take(500))
                        .putInt("rounds:"+seat.key,history.getInt("rounds:"+seat.key,0)+1)
                        .putString("minutes",notes.toString().takeLast(16000)).apply()
                }
                transcript.text = previous
                transcript.scrollTo(0,0)
                current.close()
                speech = null
                if (direct.isNotBlank()) {
                    direct = ""
                    showSeat()
                    pause("Ask a follow-up or resume the round")
                } else {
                    index++
                    if (index == members.size) finishRound() else resumeRound()
                }
                return
            } else {
                orb?.level=if (current.playing()) Live.audioLevel.value else 0f
                highlighted?.level = if (current.playing()) (.1f+Live.audioLevel.value*3f).coerceAtMost(1f) else 0f
            }
            main.postDelayed(this, if (current == null) 160L else 50L)
        }
    }

    private fun finishRound() {
        showSeat()
        pause("Round finished • Call any name")
        control.text = "Repeat"
    }

    private fun pause(reason: String) {
        main.removeCallbacks(tick)
        paused = true
        speech?.close()
        speech = null
        orb?.level=0f
        orb?.listening=false
        highlighted?.level = 0f
        status.text = reason
        control.text = "Resume"
    }

    private fun stopOwnSession() {
        startedHere = false
        if (Live.isSessionOn.value) {
            runCatching { startService(Intent(this,Live::class.java).setAction(Live.ACTION_ENTER_STANDBY)) }
        }
    }

    private fun endRound() {
        if (!meeting) return
        questionDialog?.dismiss()
        pause("Ended")
        meeting = false
        if (notes.isNotEmpty()) history.edit().putString("minutes", notes.toString().takeLast(16000)).apply()
        notes.clear()
    }

    private fun leave() {
        endRound()
        if (startedHere) stopOwnSession()
        dashboard()
    }
}
