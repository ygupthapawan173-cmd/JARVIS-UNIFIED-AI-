package com.jarvis.assistant.ui.part12

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged

internal object BuilderRoute {
    fun isUpgrade(revisionId: String?, pluginRequest: String?, upgrade: Boolean, voice: Boolean, features: Boolean) =
        revisionId == null && pluginRequest.isNullOrBlank() && (upgrade || voice || features)
}

/** Shared only by the installed list and the builder. */
internal object PluginUi {
    private fun tint(c: Context, alpha: Int) =
        (UiKit.primary(c) and 0x00ffffff) or (alpha shl 24)

    fun surface(c: Context, alpha: Int = 15) = GradientDrawable().apply {
        setColor(tint(c, alpha))
        cornerRadius = UiKit.dp(c, 16).toFloat()
    }

    fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    fun button(c: Context, title: String, primary: Boolean = false, click: () -> Unit) =
        Button(c).apply {
            text = title
            isAllCaps = false
            textSize = 15f
            gravity = if (primary) Gravity.CENTER else Gravity.START or Gravity.CENTER_VERTICAL
            minHeight = UiKit.dp(c, 48)
            background = surface(c).apply { if (primary) setColor(UiKit.primary(c)) }
            setTextColor(if (!primary) UiKit.primary(c) else if (Color.luminance(UiKit.primary(c)) > .45) Color.BLACK else Color.WHITE)
            val pad = UiKit.dp(c, 14)
            setPadding(pad, pad / 2, pad, pad / 2)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = UiKit.dp(c, 6) }
            setOnClickListener { click() }
        }

    fun fold(parent: LinearLayout, title: String, body: LinearLayout = column(parent.context)): LinearLayout {
        val c = parent.context
        body.visibility = View.GONE
        val toggle = button(c, title) {}
        fun update() {
            val open = body.visibility == View.VISIBLE
            toggle.text = (if (open) "⌄   " else "›   ") + title
            toggle.contentDescription = title + if (open) ", expanded" else ", collapsed"
        }
        toggle.setOnClickListener {
            body.visibility = if (body.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            update()
        }
        update()
        parent.addView(toggle)
        parent.addView(body)
        return body
    }

    fun feedback(c: Context): TextView = UiKit.label(c, "", 14f).apply {
        visibility = View.GONE
        doAfterTextChanged { visibility = if (it.isNullOrBlank()) View.GONE else View.VISIBLE }
    }

    fun page(activity: Activity, title: String): LinearLayout {
        val c = UiKit.page(activity, title)
        c.setPadding(UiKit.dp(activity, 18), UiKit.dp(activity, 6), UiKit.dp(activity, 18), UiKit.dp(activity, 42))
        return c
    }
}
