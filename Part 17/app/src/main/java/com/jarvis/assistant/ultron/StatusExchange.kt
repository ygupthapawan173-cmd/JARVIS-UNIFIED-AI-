package com.jarvis.assistant.ultron

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.widget.Toast
import com.jarvis.assistant.call.CallAssistantStore
import org.json.JSONArray
import org.json.JSONObject

/** One user-selected document. No agent credentials, messages, contacts or remote command execution. */
class StatusExchange : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (state != null) return
        val export = intent.getBooleanExtra("export",false)
        val picker = Intent(if (export) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
        if (export) picker.putExtra(Intent.EXTRA_TITLE,"ultron-status.json")
        try { startActivityForResult(picker,if (export) 1 else 2) }
        catch (_: Exception) { finish() }
    }

    override fun onActivityResult(requestCode: Int,resultCode: Int,data: Intent?) {
        super.onActivityResult(requestCode,resultCode,data)
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null || uri.scheme != "content") { finish(); return }
        val c = applicationContext
        Thread {
            val message = try {
                val options = CallAssistantStore.statuses(c)
                if (requestCode == 1) {
                    val payload = JSONObject().put("schema",1).put("statuses",JSONArray(options))
                        .put("selected",CallAssistantStore.selected(c).orEmpty()).toString().toByteArray()
                    require(payload.size <= 8192)
                    requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { it.write(payload) }
                    "Exported status options."
                } else {
                    val bytes = ByteArray(8193)
                    var count = 0
                    requireNotNull(contentResolver.openInputStream(uri)).use {
                        while (count < bytes.size) {
                            val n = it.read(bytes,count,bytes.size-count)
                            if (n < 0) break
                            require(n > 0)
                            count += n
                        }
                    }
                    require(count in 1..8192)
                    val obj = JSONObject(String(bytes,0,count,Charsets.UTF_8))
                    val selected = obj.getString("selected")
                    require(obj.getInt("schema")==1 && (selected.isEmpty() || selected in options))
                    require(com.jarvis.assistant.automation.UiAvailability.ready(c))
                    CallAssistantStore.setSelected(c,selected.takeIf { it.isNotEmpty() })
                    "Imported status: " + selected.ifEmpty { "free" }
                }
            } catch (_: Exception) { "Status exchange failed. Check the document and unlock the phone." }
            runOnUiThread { Toast.makeText(c,message,Toast.LENGTH_LONG).show(); finish() }
        }.start()
    }
}
