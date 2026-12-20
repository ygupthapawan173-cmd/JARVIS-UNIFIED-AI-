package com.jarvis.assistant.ui.part12

import android.net.Uri
import android.content.Intent
import android.view.Gravity
import android.widget.PopupMenu
import android.widget.ScrollView
import androidx.appcompat.app.AlertDialog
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

    private var create = false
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
        create = false
        render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        super.onCreate(savedInstanceState)
        create = savedInstanceState?.getBoolean("create") ?: false
        col = PluginUi.page(this, "Plugins")
        status = PluginUi.feedback(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("create", create)
        super.onSaveInstanceState(outState)
    }

    private fun builder(id: String? = null, native: Boolean = false) {
        startActivity(Intent(this, PluginBuilderActivity::class.java).apply {
            if (id != null) putExtra(PluginBuilderActivity.EXTRA_REVISION_ID, id)
            putExtra(PluginBuilderActivity.EXTRA_UPGRADE, native)
        })
    }

    override fun onResume() {
        super.onResume()
        if (::col.isInitialized) render()
    }

    private fun render() {
        col.removeAllViews()
        val nav = LinearLayout(this)
        fun tab(title: String, selected: Boolean, weight: Float = 1f, click: () -> Unit) {
            val view = UiKit.label(this, title, 14f, selected).apply {
                gravity = Gravity.CENTER
                minHeight = UiKit.dp(this@PluginsActivity, 48)
                isSelected = selected
                if (selected) background = PluginUi.surface(this@PluginsActivity, 24)
                setOnClickListener { click() }
            }
            nav.addView(view, LinearLayout.LayoutParams(0, -2, weight))
        }
        tab("Store", false) { startActivity(Intent(this, PluginStoreActivity::class.java)) }
        tab("Installed", !create, 1.25f) { create = false; render() }
        tab("Create", create) { create = true; render() }
        val options = UiKit.label(this, "⋮", 24f).apply {
            gravity = Gravity.CENTER
            contentDescription = "Advanced"
            setOnClickListener { anchor ->
                PopupMenu(this@PluginsActivity, anchor).apply {
                    menu.add(0, 1, 0, "Import files")
                    menu.add(0, 2, 1, "Sync with PC")
                    menu.add(0, 3, 2, "Diagnostics")
                    setOnMenuItemClickListener {
                        when (it.itemId) {
                            1 -> pick.launch("*/*")
                            2 -> sync()
                            3 -> diagnostics()
                        }
                        true
                    }
                    show()
                }
            }
        }
        val touch = UiKit.dp(this, 48)
        nav.addView(options, touch, touch)
        col.addView(nav)
        col.addView(status)
        if (create) {
            col.addView(PluginUi.button(this, "Create plugin", true) { builder() })
            col.addView(PluginUi.button(this, "Improve plugin") {
                val choices = JvaPlugins.list(this).filter { p ->
                    val raw = runCatching { JvaPlugins.rawText(this, p.id) }.getOrNull()
                    raw != null && (JvaPlugins.validateLocalRevision(raw) == null ||
                        JvaPlugins.validateExistingToolPackage(raw) == null)
                }
                if (choices.isEmpty()) status.text = "No editable plugins installed."
                else AlertDialog.Builder(this).setTitle("Choose plugin")
                    .setItems(choices.map { it.name }.toTypedArray()) { _, i -> builder(choices[i].id) }.show()
            })
            col.addView(PluginUi.button(this, "Upgrade JARVIS") { builder(native = true) })
            return
        }
        val items = JvaPlugins.list(this)
        val registered = com.jarvis.assistant.pro.PluginManager.list(this).map { it.name }.toSet()
        val health = items.associate { p ->
            val allowed = com.jarvis.assistant.pro.QuantProAccess.allowsPlugin(this, p.id)
            p.id to PluginHealth.inspect(p.toolNames, registered, JvaPlugins.isEnabled(this, p.id), allowed)
        }
        if (items.isEmpty()) col.addView(UiKit.label(this, "No plugins yet.", 13f, muted = true))
        for (p in items) {
            val report = health.getValue(p.id)
            val line = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = UiKit.dp(this@PluginsActivity, 68)
            }
            val mark = UiKit.label(this, p.name.removePrefix("JARVIS ").take(1).uppercase(), 17f, true).apply {
                gravity = Gravity.CENTER
                background = PluginUi.surface(this@PluginsActivity, 20)
                importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val size = UiKit.dp(this, 40)
            line.addView(mark, size, size)
            val title = UiKit.label(this, p.name, 15f, true).apply {
                val inset = UiKit.dp(this@PluginsActivity, 12)
                setPadding(inset, inset, inset, inset)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            line.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            if (report.allowed) line.addView(UiKit.pluginSwitch(this, p.id, p.name) { render() }.apply {
                text = ""
                minWidth = touch
            }) else line.addView(UiKit.label(this, "Pro", 13f))
            line.setOnClickListener {
                val card = PluginUi.column(this)
                val pad = UiKit.dp(this, 20)
                card.setPadding(pad, pad / 2, pad, pad)
                val sheet = AlertDialog.Builder(this).setTitle(p.name)
                    .setView(ScrollView(this).apply { addView(card) })
                    .setNegativeButton("Close", null).create()
                if (p.description.isNotBlank()) card.addView(UiKit.label(this, p.description))
                if (p.version.isNotBlank()) card.addView(UiKit.label(this, "Version " + p.version, 13f, muted = true))
                if (report.missingCount > 0 && report.allowed) {
                    card.addView(UiKit.repairToolsButton(this, p.id, p.name) { sheet.dismiss(); render() })
                }
                if (report.enabled && report.allowed && p.hasHtml) card.addView(PluginUi.button(this, "Open") {
                    sheet.dismiss()
                    startActivity(Intent(this, JvaRunActivity::class.java).putExtra(JvaRunActivity.EXTRA_ID, p.id))
                })
                if (report.enabled && report.allowed && p.hasPython) card.addView(PluginUi.button(this, "Run on PC") {
                    sheet.dismiss()
                    runOnPc(p.id)
                })
                val local = runCatching { JvaPlugins.rawText(this, p.id) }.getOrNull()
                if (local != null && JvaPlugins.validateLocalRevision(local) == null) {
                    card.addView(PluginUi.button(this, "Improve") {
                        sheet.dismiss()
                        builder(p.id)
                    })
                    if (JvaPlugins.hasLocalRollback(this, p.id)) card.addView(PluginUi.button(this, "Restore previous revision") {
                        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Restore previous local version?")
                            .setPositiveButton("Restore") { _, _ ->
                                status.text = JvaPlugins.rollbackLocal(this, p.id) ?: "Previous local revision restored."
                                sheet.dismiss()
                                render()
                            }.setNegativeButton("Cancel", null).show()
                    })
                }
                if (local != null && JvaPlugins.validateExistingToolPackage(local) == null) {
                    card.addView(PluginUi.button(this, "Improve") {
                        sheet.dismiss()
                        builder(p.id)
                    })
                    if (JvaPlugins.hasToolRollback(this, p.id)) card.addView(PluginUi.button(this, "Restore previous tool revision") {
                        androidx.appcompat.app.AlertDialog.Builder(this).setTitle("Restore previous tool revision?")
                            .setMessage("Restore the previous reviewed plugin and its registered tools.")
                            .setPositiveButton("Restore") { _, _ ->
                                lifecycleScope.launch {
                                    val err = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        JvaPlugins.rollbackToolRevision(this@PluginsActivity, p.id)
                                    }
                                    status.text = err ?: "Previous tool revision restored."
                                    sheet.dismiss()
                                    render()
                                }
                            }.setNegativeButton("Cancel", null).show()
                    })
                }
                card.addView(PluginUi.button(this, "Uninstall") {
                    AlertDialog.Builder(this).setTitle("Uninstall " + p.name + "?")
                        .setNegativeButton("Cancel", null).setPositiveButton("Uninstall") { _, _ ->
                            sheet.dismiss()
                            if (!JvaPlugins.remove(this, p.id)) status.text = "Could not remove plugin."
                            render()
                        }.show()
                })
                sheet.show()
            }
            col.addView(line)
        }
    }

    private fun sync() {
        status.text = "Syncing…"
        lifecycleScope.launch {
            status.text = try { JvaPlugins.syncWithPc(this@PluginsActivity) }
            catch (e: Exception) { "Sync failed: " + e.message }
            render()
        }
    }

    private fun diagnostics() {
        val tools = com.jarvis.assistant.pro.PluginManager.list(this).map { it.name }.toSet()
        val report = JvaPlugins.list(this).joinToString("\n\n") { p ->
            val registered = p.toolNames.count { it in tools }
            p.name + " · " + p.category + "\nRegistered tools: " + registered + "/" + p.toolNames.size
        }
        AlertDialog.Builder(this).setTitle("Diagnostics").setMessage(report.ifBlank { "No plugins" })
            .setPositiveButton("Close", null).show()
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
