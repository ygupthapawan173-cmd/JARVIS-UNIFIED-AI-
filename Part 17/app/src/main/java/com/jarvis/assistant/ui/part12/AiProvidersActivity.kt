package com.jarvis.assistant.ui.part12

import android.os.Bundle
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.ai.AiClient
import com.jarvis.assistant.ai.AiProvider
import com.jarvis.assistant.ai.AiSettings
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch

class AiProvidersActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        val col = UiKit.page(this, "Google & Chat")
        val connections = UiKit.card(this)
        val provider = AiProvider.GEMINI
        val model = UiKit.input(this, provider.defaultModel, AiSettings.model(this, provider))
        connections.addView(UiKit.label(this,"Gemini chat model",14f))
        connections.addView(model)
        connections.addView(UiKit.button(this,"Save chat model") {
            AiSettings.setModel(this,provider,model.text.toString().trim())
            Toast.makeText(this,"Chat model saved",Toast.LENGTH_SHORT).show()
        })
        connections.addView(UiKit.label(this,"Connections",16f,bold = true))
        fun option(title: String, enabled: Boolean, change: (Boolean) -> Unit) {
            connections.addView(androidx.appcompat.widget.SwitchCompat(this).apply {
                text = title
                isChecked = enabled
                setOnCheckedChangeListener { _, state -> change(state) }
            })
        }
        option("Economy mode · send 4 recent turns for normal text chat", AiSettings.economyEnabled(this)) {
            AiSettings.setEconomyEnabled(this,it)
        }
        val status = UiKit.label(this, "", 13f, muted = true)
        connections.addView(UiKit.button(this, "Check connections") {
            status.text = "Checking…"
            lifecycleScope.launch {
                status.text = try { com.jarvis.assistant.ai.ConnectorHealth.check(this@AiProvidersActivity) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { "Connection details unavailable." }
            }
        })
        connections.addView(status)
        connections.addView(UiKit.button(this, "Connect Google") {
            startActivity(android.content.Intent(this, com.jarvis.assistant.google.GoogleConnectActivity::class.java))
        })
        col.addView(connections)
    }
}
