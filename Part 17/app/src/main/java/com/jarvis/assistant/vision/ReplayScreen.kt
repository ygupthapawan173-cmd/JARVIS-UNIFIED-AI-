package com.jarvis.assistant.vision

import android.view.accessibility.AccessibilityNodeInfo
import com.jarvis.assistant.automation.accessibility.privateField
import com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService

/** Local accessibility observations only. No images or model calls. */
internal object ReplayScreen {
    private val SENSITIVE_UI_RE = Regex(
        "(?i)\\b(pay|payment|checkout|place order|buy now|confirm purchase|send money|transfer|upi|pin|password|otp|delete|uninstall|reset|send message|submit)\\b"
    )

    private val protected = Regex("""(?i)(?:\b(?:otp|pin|password|passcode|cvv|one.time code|verification code|private key|api key|seed phrase)\b|ఓటీపీ|పాస్‌వర్డ్|పాస్‌వర్డు|పాస్ వర్డ్|రహస్య సంకేతం)""")
    private val riskyUi = Regex("""(?i)(?:\b(?:send|allow|grant|approve|authorize|confirm|install|pay|remove|share|publish|post|order|purchase|subscribe|dismiss|accept|agree|continue|consent|save|erase)\b|చెల్లి|తొలగి|కొనండి|పంపు|పంపండి|అనుమతి|ఆమోదిం|నిర్ధారిం|కొనసాగిం|సేవ్)""")
    internal fun risky(s: String) = protected.containsMatchIn(s) || riskyUi.containsMatchIn(s) || SENSITIVE_UI_RE.containsMatchIn(s)
    internal fun restrictedPackage(s: String) = s.isBlank() ||
        Regex("""(?i)(bank|upi|phonepe|paytm|wallet|gpay|paisa|authenticator|keyguard|password|permissioncontroller|packageinstaller|systemui)""").containsMatchIn(s)

    internal data class Screen(val pkg: String, val window: Int, val elements: List<UiElementInfo>)

    internal fun capture(svc: JarvisAccessibilityService, grounding: UiGroundingEngine): Screen? {
        val root = svc.getAppRootNode() ?: return null
        try {
            val pkg = root.packageName?.toString().orEmpty()
            if (restrictedPackage(pkg)) return null
            var count = 0
            fun privateTree(node: AccessibilityNodeInfo, depth: Int): Boolean {
                if (++count > 750 || depth > 48 || node.privateField()) return true
                for (i in 0 until node.childCount) {
                    val child = node.getChild(i) ?: continue
                    try {
                        if (privateTree(child, depth + 1)) return true
                    } finally {
                        runCatching { child.recycle() }
                    }
                }
                return false
            }
            if (privateTree(root, 0)) return null
            val elements = grounding.scanScreen(root)
            if (elements.isEmpty() || elements.any { protected.containsMatchIn(it.primaryLabel) }) return null
            return Screen(pkg, root.windowId, elements)
        } finally {
            runCatching { root.recycle() }
        }
    }

}
