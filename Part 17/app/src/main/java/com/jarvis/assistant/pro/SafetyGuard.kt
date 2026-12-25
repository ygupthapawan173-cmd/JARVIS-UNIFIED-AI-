package com.jarvis.assistant.pro

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import com.jarvis.assistant.call.CallAssistantStore
import com.jarvis.assistant.security.SecurityGate
import org.json.JSONObject

/**
 * Safety Guard:
 *  - Driving Mode flag (syncs with CallAssistant "Driving" status when desired)
 *  - Emergency SOS payload builder (live/last-known Maps link + battery %) & SMS draft opener
 */
object SafetyGuard {
    private const val PREFS = "jarvis_safety"

    private fun p(c: Context) = c.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isDrivingMode(c: Context): Boolean = p(c).getBoolean("driving", false)

    fun setDrivingMode(c: Context, enabled: Boolean) {
        p(c).edit().putBoolean("driving", enabled).apply()
        if (enabled) {
            CallAssistantStore.setSelected(c, "Driving")
        } else if (CallAssistantStore.selected(c) == "Driving") {
            CallAssistantStore.setSelected(c, CallAssistantStore.NOTHING)
        }
    }

    fun trustedContact(c: Context): String = p(c).getString("sos_contact", "").orEmpty()

    fun setTrustedContact(c: Context, phone: String) {
        p(c).edit().putString("sos_contact", phone.trim()).apply()
    }

    fun batteryPercent(c: Context): Int {
        val b = try { c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) } catch (_: Exception) { null }
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        return if (level >= 0 && scale > 0) (level * 100 / scale) else -1
    }

    fun lastLocationLink(c: Context): String? {
        val fine = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        var best: Location? = null
        for (prov in providers) {
            val loc = try { lm.getLastKnownLocation(prov) } catch (_: SecurityException) { null } catch (_: Exception) { null }
            if (loc != null && (best == null || loc.time > best.time)) best = loc
        }
        return best?.let { "https://maps.google.com/?q=${it.latitude},${it.longitude}" }
    }

    fun buildSosMessage(c: Context, note: String = ""): String {
        val bat = batteryPercent(c)
        val loc = lastLocationLink(c)
        val parts = mutableListOf("SOS! I need help.")
        if (note.isNotBlank()) parts.add(note.trim().take(120))
        if (bat >= 0) parts.add("Battery: $bat%.")
        if (loc != null) parts.add("Location: $loc") else parts.add("Location unavailable.")
        return parts.joinToString(" ")
    }

    suspend fun triggerSos(c: Context, targetPhone: String, note: String, result: JSONObject) {
        val dest = targetPhone.trim().ifBlank { trustedContact(c) }
        val message = buildSosMessage(c, note)
        val allowed = SecurityGate.approve(c, "Prepare Emergency SOS SMS", "To: ${dest.ifBlank { "choose contact" }}\n$message", true)
        if (!allowed) {
            result.put("success", false)
            result.put("message", "SOS canceled by user.")
            return
        }
        if (dest.isNotBlank()) setTrustedContact(c, dest)
        val uri = if (dest.isNotBlank()) Uri.parse("smsto:" + Uri.encode(dest)) else Uri.parse("smsto:")
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            putExtra("sms_body", message)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val opened = try { c.startActivity(intent); true } catch (_: Exception) { false }
        result.put("success", opened)
        result.put("sos_message", message)
        result.put("message", if (opened) "SOS SMS drafted. Tap Send to alert your contact." else message)
    }
}
