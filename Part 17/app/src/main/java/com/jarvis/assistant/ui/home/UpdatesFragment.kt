package com.jarvis.assistant.ui.home

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.jarvis.assistant.updates.SecureApkUpdater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import android.util.TypedValue
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.assistant.databinding.FragmentUpdatesBinding

class UpdatesFragment : Fragment() {

    private var _binding: FragmentUpdatesBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentUpdatesBinding.inflate(inflater, container, false)
        renderFeatureUpdates()
        return binding.root
    }

    private data class FeatureNotice(val feature: String, val title: String, val details: String)

    private fun renderFeatureUpdates() {
        val ctx = requireContext()
        val installed = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        val features = listOf(
            FeatureNotice("Installed version", "THOR " + installed,
                "Downloads are checked against the release checksum and your installed app’s signing certificate before Android opens the installer."),
            FeatureNotice("Screen Vision-Action Co-Pilot", "Live UI Grounding & Interactive Control (/screen)",
                "Inspects live screen & accessibility tree to execute multi-step UI tasks safely with SecurityGate checks on sensitive actions."),
            FeatureNotice("Self-Coding & Living Knowledge Graph", "/synthesize <tool> & /graph Knowledge Engine",
                "Self-drafts, validates, and auto-rolls back custom .jva skills/tools; plus auto-deduplicated entity-relation long-term memory."),
            FeatureNotice("Hybrid Brain, Goal Engine & War Room", "Smart Routing (/goal, /warroom) & Encrypted Vault",
                "Automatic failover across Cloud + Ollama/LAN, 4-Agent War Room, Deep Think Anti-Hallucination, and AES-256-GCM .jarvisbak Vault backups.")
        )
        val list = binding.updatesList
        list.removeAllViews()
        list.addView(android.widget.Button(requireContext()).apply {
            text = "View THOR AI releases"
            isAllCaps = false
            setOnClickListener {
                try {
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://github.com/ygupthapawan173-cmd/JARVIS-UNIFIED-AI-/releases")))
                } catch (_: android.content.ActivityNotFoundException) {
                    android.widget.Toast.makeText(requireContext(), "No browser available", android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        })
        list.addView(android.widget.Button(requireContext()).apply {
            val button = this
            var transfer: kotlinx.coroutines.Job? = null
            text = "Check & download signed update"
            isAllCaps = false
            setOnClickListener {
                val current = transfer
                if (current != null && !current.isCompleted) {
                    button.text = "Cancelling…"
                    button.isEnabled = false
                    current.cancel()
                    return@setOnClickListener
                }
                if (!ctx.packageManager.canRequestPackageInstalls()) {
                    try {
                        startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:" + ctx.packageName)))
                        android.widget.Toast.makeText(ctx, "Allow installs, return, and tap Check update again.", android.widget.Toast.LENGTH_LONG).show()
                    } catch (_: android.content.ActivityNotFoundException) {
                        android.widget.Toast.makeText(ctx, "Android install settings unavailable", android.widget.Toast.LENGTH_LONG).show()
                    }
                    return@setOnClickListener
                }
                text = "Checking release · Cancel"
                transfer = viewLifecycleOwner.lifecycleScope.launch {
                    val job = coroutineContext[kotlinx.coroutines.Job]
                    try {
                        val apk = SecureApkUpdater.downloadLatest(ctx.applicationContext) { percent ->
                            button.post {
                                if (transfer === job && job?.isActive == true && _binding != null) {
                                    button.text = if (percent == 100) "Verifying APK · Cancel"
                                        else "Downloading $percent% · Cancel"
                                }
                            }
                        }
                        if (apk == null) {
                            android.widget.Toast.makeText(ctx, "No newer signed release", android.widget.Toast.LENGTH_LONG).show()
                        } else if (isResumed && !isHidden) {
                            SecureApkUpdater.openInstaller(ctx, apk)
                        } else {
                            android.widget.Toast.makeText(ctx, "Update ready. Tap Check update to install.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        android.widget.Toast.makeText(ctx, e.message ?: "Update failed", android.widget.Toast.LENGTH_LONG).show()
                    } finally {
                        isEnabled = true
                        text = "Check & download signed update"
                    }
                }
            }
        })
        features.forEach { feature ->
            val card = LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                background = androidx.core.content.ContextCompat.getDrawable(requireContext(), com.jarvis.assistant.R.drawable.bg_jarvis_card)
                setPadding(dp(18), dp(18), dp(18), dp(18))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(14)
                }
            }
            card.addView(TextView(requireContext()).apply {
                text = feature.feature.uppercase()
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(themeColor(com.jarvis.assistant.R.attr.themeAccent))
            })
            card.addView(TextView(requireContext()).apply {
                text = feature.title
                textSize = 15f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(themeColor(com.jarvis.assistant.R.attr.themeTextPrimary))
                setPadding(0, dp(8), 0, dp(5))
            })
            card.addView(TextView(requireContext()).apply {
                text = feature.details
                textSize = 13f
                setTextColor(themeColor(com.jarvis.assistant.R.attr.themeTextMuted))
                setLineSpacing(dp(2).toFloat(), 1f)
            })
            list.addView(card)
        }
    }

    private fun themeColor(attribute: Int): Int {
        val value = TypedValue()
        requireContext().theme.resolveAttribute(attribute, value, true)
        return value.data
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(binding.root)
    }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(binding.root)
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && _binding != null) {
            binding.root.visibility = View.VISIBLE
            com.jarvis.assistant.util.ThemeManager.applyDynamicBackground(binding.root)
        } else if (hidden && _binding != null) {
            binding.root.visibility = View.GONE
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
