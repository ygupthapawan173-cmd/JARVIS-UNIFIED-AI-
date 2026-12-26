package com.jarvis.assistant.call

import android.content.Context

/** Keeps the home-screen widget in step with the "Now I am ..." choice. */
object StatusSync {
    fun onChanged(context: Context) {
        val app = context.applicationContext
        try { StatusWidgetProvider.refreshAll(app) } catch (e: Exception) { }
    }
}
