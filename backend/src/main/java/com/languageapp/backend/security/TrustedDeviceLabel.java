package com.languageapp.backend.security;

import java.util.Locale;

/** Derives a display label from the browser header. It is never used for authentication. */
final class TrustedDeviceLabel {
    private TrustedDeviceLabel() {}

    static String fromUserAgent(String userAgent) {
        if (userAgent == null || userAgent.length() > 1024) return null;
        String agent = userAgent.toLowerCase(Locale.ROOT);
        String system = system(agent);
        String browser = browser(agent);
        return system == null ? browser : browser == null ? system : system + " – " + browser;
    }

    private static String system(String agent) {
        if (agent.contains("android")) return "Android";
        if (agent.contains("iphone") || agent.contains("ipad") || agent.contains("ipod")) return "iOS/iPadOS";
        if (agent.contains("windows")) return "Windows";
        if (agent.contains("cros ")) return "ChromeOS";
        if (agent.contains("macintosh") || agent.contains("mac os x")) return "macOS";
        if (agent.contains("linux")) return "Linux";
        return null;
    }

    private static String browser(String agent) {
        if (agent.contains("edg/") || agent.contains("edga/") || agent.contains("edgios/") || agent.contains("edge/")) return "Edge";
        if (agent.contains("opr/") || agent.contains("opios/") || agent.contains("opera/")) return "Opera";
        if (agent.contains("samsungbrowser/")) return "Samsung Internet";
        if (agent.contains("firefox/") || agent.contains("fxios/")) return "Firefox";
        if (agent.contains("chromium/")) return "Chromium";
        if (agent.contains("chrome/") || agent.contains("crios/")) return "Chrome";
        if (agent.contains("safari/")) return "Safari";
        return null;
    }
}
