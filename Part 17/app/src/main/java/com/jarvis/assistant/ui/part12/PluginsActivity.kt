package com.jarvis.assistant.ui.part12

import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.pro.JvaPlugins
import com.jarvis.assistant.pro.PluginHealth
import com.jarvis.assistant.pro.PluginImportLimits
import com.jarvis.assistant.pro.PhoneLink
import com.jarvis.assistant.util.ThemeManager
import kotlinx.coroutines.launch
import org.json.JSONObject
import android.widget.LinearLayout

/** Settings > Plugins: only .jva files. Games, high-level coding modes and tools plug in automatically. */
class PluginsActivity : AppCompatActivity() {

    private lateinit var col: LinearLayout
    private lateinit var status: TextView

    private val pick = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris: List<Uri> ->
        var ok = 0
        val errors = ArrayList<String>()
        for (u in uris) {
            val name = (u.lastPathSegment.orEmpty()).substringAfterLast('/')
            val text = try {
                contentResolver.openInputStream(u)?.use { PluginImportLimits.readUtf8(it) }
            } catch (e: IllegalArgumentException) {
                errors.add("$name: " + (e.message ?: "invalid file"))
                continue
            } catch (_: Exception) { null }
            if (text == null) { errors.add("$name: cannot read"); continue }
            val conv = com.jarvis.assistant.pro.PluginImporter.convert(name, text)
            if (conv.jva == null) { errors.add("$name: " + conv.message); continue }
            val err = JvaPlugins.install(this, conv.jva)
            if (err == null) { ok++; if (conv.message != "jva") errors.add("$name: plugged in as " + conv.message) } else errors.add("$name: $err")
        }
        status.text = "$ok plugin(s) plugged in." + if (errors.isNotEmpty()) "\n" + errors.joinToString("\n") else ""
        render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        col = UiKit.page(this, "Plugins")
        status = UiKit.label(this, "", 12f, muted = true)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (::col.isInitialized) render()
    }

    private fun render() {
        col.removeAllViews()
        col.addView(UiKit.label(this,
            "Manage installed plugins and inspect their tool registrations. Live voice refreshes when idle.", 12f, muted = true))
        col.addView(UiKit.button(this, "Plugin Store (one-tap install)") { startActivity(android.content.Intent(this, PluginStoreActivity::class.java)) })
        col.addView(UiKit.button(this, "Build app or skill with AI") { startActivity(android.content.Intent(this, PluginBuilderActivity::class.java)) })
        col.addView(UiKit.button(this, "Import plugin file(s)") { pick.launch("*/*") })
        col.addView(UiKit.button(this, "Sync with PC (both ways)") {
            status.text = "Syncing ..."
            lifecycleScope.launch { status.text = try { JvaPlugins.syncWithPc(this@PluginsActivity) } catch (e: Exception) { "Sync failed: " + e.message }; render() }
        })
        col.addView(status)
        val items = JvaPlugins.list(this)
        val registered = com.jarvis.assistant.pro.PluginManager.list(this).map { it.name }.toSet()
        val health = items.associate { p ->
            val allowed = com.jarvis.assistant.pro.QuantProAccess.allowsPlugin(this, p.id)
            p.id to PluginHealth.inspect(p.toolNames, registered, JvaPlugins.isEnabled(this, p.id), allowed)
        }
        if (items.isEmpty()) col.addView(UiKit.label(this, "No plugins yet.", 13f, muted = true))
        else col.addView(UiKit.label(this, "Installed: ${items.size} · Enabled: ${health.values.count { it.enabled }} · " +
            "Missing registrations: ${health.values.count { it.missingCount > 0 }}", 12f, muted = true))
        for (p in items) {
            val card = UiKit.card(this)
            card.addView(UiKit.label(this, p.name + "  ·  " + p.category, 16f, bold = true))
            if (p.description.isNotBlank()) card.addView(UiKit.label(this, p.description, 12f, muted = true))
            val parts = ArrayList<String>()
            if (p.instructions.isNotBlank()) parts.add("adds instructions")
            if (p.toolNames.isNotEmpty()) parts.add(p.toolNames.size.toString() + " voice tool(s)")
            if (p.hasHtml) parts.add("playable")
            if (p.hasPython) parts.add("PC script")
            card.addView(UiKit.label(this, parts.joinToString(" · "), 11f, muted = true))
            val report = health.getValue(p.id)
            val version = p.version.take(50).ifBlank { "not declared" }
            val activation = when {
                !report.allowed -> "Unavailable"
                report.enabled -> "Enabled"
                else -> "Disabled"
            }
            card.addView(UiKit.label(this, "Version: $version · $activation · " +
                "Tools: ${report.registeredCount}/${report.toolCount} registered", 11f, muted = true))
            if (report.missingCount > 0 && report.allowed) {
                card.addView(UiKit.repairToolsButton(this, p.id, p.name) { render() })
            }
            val enabled = report.enabled
            card.addView(UiKit.pluginSwitch(this, p.id, p.name) { render() })
            val row = LinearLayout(this)
            if (enabled && p.hasHtml) row.addView(UiKit.chip(this, "Play", true) {
                startActivity(android.content.Intent(this, JvaRunActivity::class.java).putExtra(JvaRunActivity.EXTRA_ID, p.id))
            })
            if (enabled && p.hasPython) row.addView(UiKit.chip(this, "Run on PC", false) { runOnPc(p.id) })
            row.addView(UiKit.chip(this, "Remove", false) {
                if (!JvaPlugins.remove(this, p.id)) status.text = "Could not remove plugin."
                render()
            })
            val local = runCatching { JvaPlugins.rawText(this, p.id) }.getOrNull()
            if (local != null && JvaPlugins.validateLocalRevision(local) == null) {
                card.addView(UiKit.button(this, "Improve / repair") {
                    startActivity(android.content.Intent(this, PluginBuilderActivity::class.java)
                        .putExtra(PluginBuilderActivity.EXTRA_REVISION_ID, p.id))
                })
                if (JvaPlugins.hasLocalRollback(this, p.id)) card.addView(UiKit.button(this, "Restore previous revision") {
                    androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Restore previous local version?")
                        .setPositiveButton("Restore") { _, _ ->
                            status.text = JvaPlugins.rollbackLocal(this, p.id) ?: "Previous local revision restored."
                            render()
                        }.setNegativeButton("Cancel", null).show()
                })
            }
            if (local != null && JvaPlugins.validateExistingToolPackage(local) == null) {
                card.addView(UiKit.button(this, "Improve / repair tool plugin") {
                    startActivity(android.content.Intent(this, PluginBuilderActivity::class.java)
                        .putExtra(PluginBuilderActivity.EXTRA_REVISION_ID, p.id))
                })
                if (JvaPlugins.hasToolRollback(this, p.id)) card.addView(UiKit.button(this, "Restore previous tool revision") {
                    androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Restore previous tool revision?")
                        .setMessage("Restore the previous reviewed plugin and its registered tools.")
                        .setPositiveButton("Restore") { _, _ ->
                            lifecycleScope.launch {
                                val err = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                    JvaPlugins.rollbackToolRevision(this@PluginsActivity, p.id)
                                }
                                status.text = err ?: "Previous tool revision restored."
                                render()
                            }
                        }.setNegativeButton("Cancel", null).show()
                })
            }
            card.addView(row)
            col.addView(card)
        }
    }

    private fun runOnPc(id: String) {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("Run this plugin on your PC?")
            .setMessage("It will start a script on the paired PC. Only continue if you trust this plugin.")
            .setPositiveButton("Allow") { _, _ ->
                lifecycleScope.launch {
                    if (!JvaPlugins.isEnabled(this@PluginsActivity, id) || JvaPlugins.rawText(this@PluginsActivity, id) == null) return@launch
                    val r = PhoneLink.call(this@PluginsActivity, "/plugins/run", JSONObject().put("id", id), 30L)
                    Toast.makeText(this@PluginsActivity, if (r.ok) "Started on the PC" else r.text, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
