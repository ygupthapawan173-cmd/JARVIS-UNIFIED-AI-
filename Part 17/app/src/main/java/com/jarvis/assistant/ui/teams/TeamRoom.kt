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

        fun finishedTurn(query: String, reply: String) {
            val room = visible?.get() ?: return
            ui.post {
                if (room === visible?.get()) room.complete(query, reply)
            }
        }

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
    private var meeting = false
    private var paused = true
    private var waiting = false
    private var index = 0
    private var since = 0L
    private var startedHere = false
    private var previous = ""
    private var members = Roster.seats(scope)
    private val labels = mutableListOf<TextView>()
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
        seats.forEachIndexed { i, seat ->
            val stamp = history.getLong(seat.key,0L)
            val last = if (stamp > 0L) "   •   " + android.text.format.DateUtils.getRelativeTimeSpanString(stamp) else ""
            body.label("%02d".format(i+1) + "    " + seat.role + "\n" + seat.brief + last, 15)
                .background = tile(navy)
        }
        root.label("Meet $tab team   •   ${seats.size}",16,accent,true) { start(tab) }
        root.label("Meet everyone   •   31",16,navy,true) { start(Roster.ALL) }.background = tile(accent)
    }

    private fun start(group: String) {
        if (meeting) return
        scope = group
        members = Roster.seats(group)
        meeting = true
        index = 0
        previous = ""
        val root = page("Meeting Room")
        heading = root.label("",19,accent,true)
        status = root.label("",14,muted)
        transcript = root.label("",16).apply {
            minLines = 2
            maxLines = 4
            background = tile(navy)
            isVerticalScrollBarEnabled = true
            movementMethod = android.text.method.ScrollingMovementMethod.getInstance()
        }
        val actions = row()
        root.addView(actions)
        control = actions.label("Pause",15,accent,true) {
            if (paused) {
                if (index == members.size) index = 0
                resumeRound()
            } else pause("Paused • Ask JARVIS a question or resume")
        }
        actions.label("End",15,Color.rgb(255,157,162),true) { leave() }
        val body = root.listBody()
        labels.clear()
        members.forEach { seat ->
            labels.add(body.label(seat.key,15,muted))
        }
        resumeRound()
    }
 
    private fun showSeat() {
        val seat = members.getOrNull(index)
        heading.text = if (seat == null) "Round complete  •  ${members.size}" else
            "${index+1}/${members.size}   ${seat.key}"
        labels.forEachIndexed { i, label ->
            label.text = (if (i < index) "✓   " else if (i == index) "›   " else "     ") + members[i].key
            label.setTextColor(if (i == index) accent else if (i < index) ink else muted)
            label.background = if (i == index) tile(navy) else null
        }
    }

    private fun resumeRound() {
        showSeat()
        if (!PermissionHelper.hasAllRequiredPermissions(this)) {
            pause("Enable microphone and notifications in Settings")
            return
        }
        if (!Live.isSessionOn.value && !startedHere) {
            val ok = runCatching {
                startForegroundService(Intent(this, Live::class.java).setAction(Live.ACTION_START_CONVERSATION))
            }.getOrNull()
            if (ok == null) {
                pause("Start JARVIS from Home and retry")
                return
            }
            startedHere = true
        }
        paused = false
        control.text = "Pause"
        queueNext()
    }

    private fun queueNext() {
        since = SystemClock.elapsedRealtime()
        showSeat()
        status.text = "Connecting to JARVIS Live…"
        main.removeCallbacks(tick)
        main.postDelayed(tick, 650)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!meeting || paused || visible?.get() !== this@TeamRoom) return
            val error = Live.liveError.value
            if (error != null && !Live.isSessionOn.value) {
                startedHere = false
                pause(error.message)
                return
            }
            if (SystemClock.elapsedRealtime() - since > 45000L) {
                pause("No reply • Check Live connection and retry")
                if (!Live.isSessionOn.value) startedHere = false
                return
            }
            if (waiting) {
                val text = Live.liveAssistantResponse.value
                if (text.isNotBlank()) transcript.text = text
                if (Live.liveUserTranscript.value.isNotBlank()) {
                    waiting = false
                    pause("Your turn • Resume after the discussion")
                    return
                }
            } else if (Live.tryMeetingTurn(members[index])) {
                waiting = true
                since = SystemClock.elapsedRealtime()
                status.text = "JARVIS Live   •   Telugu roundtable"
                transcript.text = previous.ifBlank { members[index].brief }
            }
            main.postDelayed(this,250)
        }
    }

    private fun complete(query: String, reply: String) {
        if (!meeting || paused || !waiting) return
        waiting = false
        if (query.isNotBlank() || reply.isBlank()) {
            pause(if (query.isNotBlank()) "Your turn • Resume when ready" else "No transcript • Retry")
            return
        }
        val seat = members[index]
        history.edit().putLong(seat.key,System.currentTimeMillis()).apply()
        previous = seat.role + "  ·  " + reply
        transcript.text = previous
        index++
        if (index == members.size) {
            showSeat()
            pause("All roles heard • Ask JARVIS or end the meeting")
            control.text = "Repeat"
        } else queueNext()
    }

    private fun pause(reason: String) {
        main.removeCallbacks(tick)
        paused = true
        if (waiting) Live.interruptPlayback()
        waiting = false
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
        pause("Ended")
        meeting = false
        if (startedHere) stopOwnSession()
        dashboard()
    }
}
