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
        fun userSpeaking() = dispatch { it.pause("Listening…") }
        fun question(query: String) = dispatch { it.receive(query) }

        fun route(context: Context, scope: String, foreground: Boolean) {
            ui.post {
                val room = visible?.get()
                if (scope == Roster.END) {
                    room?.leave()
                    context.getSystemService(NotificationManager::class.java).cancel(NOTICE)
                } else if (room != null) {
                    if (!room.meeting) room.start(scope)
                } else {
                    val intent = Intent(context, TeamRoom::class.java).putExtra(REQUEST, scope)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    if (foreground && !context.getSystemService(KeyguardManager::class.java).isDeviceLocked) {
                        context.startActivity(intent)
                    } else {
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
                    }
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
        if (!meeting) next.getStringExtra(REQUEST)?.let { start(it) }
    }

    override fun onSaveInstanceState(out: Bundle) {
        out.putString("tab", tab)
        super.onSaveInstanceState(out)
    }

    override fun onResume() {
        super.onResume()
        visible = WeakReference(this)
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
            setBackgroundColor(Color.rgb(7,16,32))
            setPadding(dp(13),dp(8),dp(13),dp(8))
        }
        setContentView(root)
        root.label("‹    JARVIS    /    $title", 15, accent, true) {
            if (meeting) leave() else finish()
        }
        return root
    }

    private fun LinearLayout.listBody(): LinearLayout {
        val scroll = ScrollView(this@TeamRoom)
        addView(scroll, LinearLayout.LayoutParams(-1,0,1f))
        return column().also { scroll.addView(it) }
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
        val heard = seats.count { history.contains(it.key) }
        val body = root.listBody()
        body.label("$tab agents", 26, ink, true)
        body.label("${seats.size} roles   •   $heard heard in meetings", 14, accent)
        seats.forEach { seat ->
            val stamp = history.getLong(seat.key,0L)
            val last = if (stamp > 0L) "   •   " + android.text.format.DateUtils.getRelativeTimeSpanString(stamp) else ""
            body.label("${seat.name}   •   ${seat.role}\n${seat.brief}   ·   ${seat.voice}" + last, 15, ink, false) { start(tab, seat) }
                .background = tile(navy)
        }
        root.label("Meet $tab team   •   ${seats.size}",16,accent,true) { start(tab) }
        root.label("Meet everyone   •   31",16,navy,true) { start(Roster.ALL) }.background = tile(accent)
    }

    private fun start(group: String, invite: Roster.Seat? = null) {
        if (meeting) return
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
        val scroll = ScrollView(this).apply { isFillViewport = true }
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val grid = column()
        scroll.addView(grid,FrameLayout.LayoutParams(-1,-2))
        portraits.clear()
        val cols = if (resources.configuration.screenWidthDp >= 560) 8 else if (members.size > 15) 5 else 4
        members.chunked(cols).forEach { seats ->
            val line = row()
            grid.addView(line,LinearLayout.LayoutParams(-1,dp(50),1f))
            line.minimumHeight = dp(50)
            seats.forEach { seat ->
                val view = SeatView(this,seat)
                portraits.add(view)
                view.setOnClickListener { select(seat) }
                line.addView(view,LinearLayout.LayoutParams(0,-1,1f))
            }
            repeat(cols-seats.size) { line.addView(View(this),LinearLayout.LayoutParams(0,-1,1f)) }
        }
        grid.minimumHeight = dp(50) * grid.childCount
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
            .setNegativeButton("Voice") { _, _ -> status.text = "Listening • ${seat.name}" }
            .create()
        questionDialog?.dismiss()
        questionDialog = dialog
        dialog.show()
    }

    private var questionDialog: androidx.appcompat.app.AlertDialog? = null

    private fun receive(query: String) {
        if (Roster.command(query) != null) return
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
        val seat = Roster.addressed(query,members) ?: target ?: members.getOrNull(index)
        if (seat == null) {
            pause("పేరు పిలవండి లేదా అవతార్ నొక్కండి")
            return
        }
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
        heading.setTextColor(highlighted?.tint ?: accent)
        heading.text = if (seat == null) "Round complete • ${spoken.size} heard" else
            "${seat.name}   ·   ${seat.team} / ${seat.role}"
    }

    private fun ensureLive(): Boolean {
        if (!PermissionHelper.hasAllRequiredPermissions(this)) {
            pause("Enable microphone and notifications in Settings")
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
                if (Live.meetingReady() && player != null) {
                    val context = if (previous.isBlank()) "" else "Previous discussion for context: " + previous.takeLast(600) + "\n"
                    val prompt = context + if (direct.isBlank()) "Give your own brief recommendation now."
                        else "Answer the chair's question: " + direct
                    status.text = if (direct.isBlank()) "${index+1}/${members.size}   •   ${seat.voice}" else "Answering   •   ${seat.voice}"
                    speech = MeetingSpeech(seat,prompt,player,{ transcript.text = it.takeLast(94) },
                        { pause(it) }).also { it.begin() }
                }
            } else if (current.drained()) {
                val answer = current.answer()
                spoken.add(seat.key)
                history.edit().putLong(seat.key,System.currentTimeMillis()).apply()
                previous = seat.name + " • " + answer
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

    private fun leave() {
        if (!meeting) return
        questionDialog?.dismiss()
        pause("Ended")
        meeting = false
        if (startedHere) stopOwnSession()
        dashboard()
    }
}
