package com.jarvis.assistant.automation.accessibility;

import java.util.regex.Pattern;

/** Pure checks used before reading fields, reusing coordinates or reporting movement. */
public final class PhoneUiPolicy {
    private PhoneUiPolicy() {}
    private static final Pattern PRIVATE = Pattern.compile(
        "(?i)(?:password|passcode|passwd|one[ _-]?time[ _-]?(?:password|code)|verification[ _-]?code|security[ _-]?code|otp(?:input|field|code)|pin(?:input|field|code)|(?:^|[^a-z])(?:otp|pin|mpin|cvv|cvc|totp)(?:$|[^a-z])|ఓటీపీ|పాస్‌వర్డ్|పాస్ వర్డ్|పిన్ నంబర్)");
    public static boolean secret(String metadata) {
        return metadata != null && PRIVATE.matcher(metadata).find();
    }
    public static boolean moved(String direction, int dx, int dy) {
        if (dx == Integer.MIN_VALUE || dy == Integer.MIN_VALUE) return false;
        switch (direction) {
            case "up": return dy < 0;
            case "down": return dy > 0;
            case "left": return dx < 0;
            case "right": return dx > 0;
            default: return false;
        }
    }
    public static boolean sameWindow(String oldPkg, int oldId, String pkg, int id) {
        return oldId >= 0 && oldId == id && oldPkg != null && !oldPkg.isEmpty() && oldPkg.equals(pkg);
    }
}
