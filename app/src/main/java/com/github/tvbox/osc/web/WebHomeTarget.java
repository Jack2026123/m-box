package com.github.tvbox.osc.web;

import com.github.tvbox.osc.bean.SourceBean;
import com.github.tvbox.osc.util.HawkConfig;
import com.github.tvbox.osc.util.KV;

import java.net.URI;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;

/**
 * 1.37 WebHome 移植（B 只搬核心）：源 → WebHome 加载目标。
 * 原鱼壳版支持 SITE / GLOBAL（manifest/v2 主题）两种模式；B 砍掉 v2 manifest，只留 SITE + 内置 eclipse。
 * GLOBAL 模式直接用 eclipse.html（不再走 theme.json + manifest 加载器，那套是 v2 的）。
 */
public final class WebHomeTarget {

    public static final String ECLIPSE_URL = "file:///android_asset/webhome/theme.json";
    public static final String ECLIPSE_HOME_URL = "file:///android_asset/webhome/eclipse.html";
    public static final String ECLIPSE_DETAIL_URL = "file:///android_asset/webhome/eclipse-detail.html";

    public enum Mode {
        SITE,
        GLOBAL
    }

    private final Mode mode;
    private final String url;

    private WebHomeTarget(Mode mode, String url) {
        this.mode = mode;
        this.url = url;
    }

    /** 1.37：Site → SourceBean；Setting → KV（HawkConfig.WEBHOME_*）。 */
    public static WebHomeTarget resolve(SourceBean site) {
        return resolve(site == null ? null : site.getHomePageUrl(),
                KV.get(HawkConfig.WEBHOME_GLOBAL_THEME, false),
                KV.get(HawkConfig.WEBHOME_GLOBAL_THEME_URL, ""),
                KV.get(HawkConfig.WEBHOME_GLOBAL_THEME_TRUSTED_URL, ""));
    }

    static WebHomeTarget resolve(String siteHomePage, boolean globalEnabled, String globalUrl) {
        return resolve(siteHomePage, globalEnabled, globalUrl, globalUrl);
    }

    static WebHomeTarget resolve(String siteHomePage, boolean globalEnabled, String globalUrl, String trustedRemoteUrl) {
        String siteUrl = trim(siteHomePage);
        if (!siteUrl.isEmpty()) return new WebHomeTarget(Mode.SITE, siteUrl);
        if (!globalEnabled) return null;
        // B：没有 manifest 加载器，theme.json（manifest）解析不了；全局主题直接用 eclipse.html。
        String themeUrl = trim(globalUrl);
        if (themeUrl.isEmpty() || ECLIPSE_URL.equals(themeUrl)) themeUrl = ECLIPSE_HOME_URL;
        if (isManifestUrl(themeUrl)) return new WebHomeTarget(Mode.GLOBAL, ECLIPSE_HOME_URL);
        if (!isSafeThemeUrl(themeUrl)) return null;
        if (isRemoteUrl(themeUrl) && !themeUrl.equals(trim(trustedRemoteUrl))) return null;
        return new WebHomeTarget(Mode.GLOBAL, themeUrl);
    }

    public static boolean canLoad(SourceBean site) {
        return resolve(site) != null;
    }

    public Mode getMode() {
        return mode;
    }

    public String getUrl() {
        return url;
    }

    public boolean isGlobal() {
        return mode == Mode.GLOBAL;
    }

    /** B：不支持 manifest，恒为 false。 */
    public boolean isManifest() {
        return false;
    }

    /** B：v2 已砍，恒为 false。 */
    public boolean isV2() {
        return false;
    }

    public Set<String> getPermissions() {
        return Collections.emptySet();
    }

    public boolean isRemoteGlobal() {
        return isGlobal() && isRemoteUrl(url);
    }

    public boolean injectsSiteExtensions() {
        return mode == Mode.SITE;
    }

    public String identity(String sourceKey) {
        if (mode == Mode.SITE) return "site:" + url;
        return "global:" + trim(sourceKey);
    }

    public String getOriginRule() {
        if (!isRemoteGlobal()) return "";
        try {
            URI uri = URI.create(url);
            int port = effectivePort(uri);
            String host = uri.getHost().toLowerCase(Locale.ROOT);
            if (host.indexOf(':') >= 0 && !host.startsWith("[")) host = "[" + host + "]";
            return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + host
                    + (port == 443 ? "" : ":" + port);
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    public boolean allowsMainFrameUrl(String value) {
        if (!isRemoteGlobal()) return true;
        try {
            URI expected = URI.create(url);
            URI actual = URI.create(trim(value));
            return sameOrigin(expected, actual);
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static boolean sameOrigin(URI first, URI second) {
        return first.getScheme() != null && second.getScheme() != null
                && first.getHost() != null && second.getHost() != null
                && first.getScheme().equalsIgnoreCase(second.getScheme())
                && first.getHost().equalsIgnoreCase(second.getHost())
                && effectivePort(first) == effectivePort(second);
    }

    private static int effectivePort(URI uri) {
        if (uri.getPort() >= 0) return uri.getPort();
        return "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    public static boolean isSafeThemeUrl(String value) {
        String url = trim(value);
        String lower = url.toLowerCase(Locale.ROOT);
        String assetPrefix = "file:///android_asset/";
        if (lower.startsWith(assetPrefix)) return isSafeThemeAsset(url);
        try {
            URI uri = URI.create(url);
            String scheme = uri.getScheme();
            if (!"https".equalsIgnoreCase(scheme) || !trim(uri.getHost()).equals(uri.getHost())) return false;
            if (uri.getUserInfo() != null || uri.getPort() == 0 || uri.getPort() > 65535 || isBlockedHost(uri.getHost())) return false;
            return !trim(uri.getHost()).isEmpty();
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static boolean isManifestUrl(String value) {
        try {
            String path = URI.create(trim(value)).getPath();
            return path != null && path.toLowerCase(Locale.ROOT).endsWith(".json");
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    static boolean isSafeThemeAsset(String value) {
        return !canonicalThemeAsset(value).isEmpty();
    }

    static String canonicalThemeAsset(String value) {
        try {
            URI uri = URI.create(trim(value));
            if (!"file".equalsIgnoreCase(uri.getScheme()) || uri.getRawAuthority() != null
                    || uri.getQuery() != null || uri.getFragment() != null) return "";
            return switch (uri.getPath() == null ? "" : uri.getPath()) {
                case "/android_asset/webhome/theme.json" -> ECLIPSE_URL;
                case "/android_asset/webhome/eclipse.html" -> ECLIPSE_HOME_URL;
                case "/android_asset/webhome/eclipse-detail.html" -> ECLIPSE_DETAIL_URL;
                default -> "";
            };
        } catch (IllegalArgumentException ignored) {
            return "";
        }
    }

    private static boolean isBlockedHost(String host) {
        String normalized = normalizeHost(host);
        String lower = normalized.toLowerCase(Locale.ROOT);
        if (lower.isEmpty()) return true;
        if ("localhost".equals(lower) || lower.endsWith(".localhost") || lower.endsWith(".local")
                || "local".equals(lower) || "ip6-localhost".equals(lower) || "ip6-loopback".equals(lower)) return true;
        if (!isIpLiteral(normalized)) return isAmbiguousNumericAddress(normalized);
        try {
            for (InetAddress address : InetAddress.getAllByName(stripIpv6Brackets(normalized))) {
                if (isBlockedAddress(address)) return true;
            }
        } catch (UnknownHostException ignored) {
            return true;
        }
        return false;
    }

    static boolean isBlockedAddress(InetAddress address) {
        return address == null || address.isAnyLocalAddress() || address.isLoopbackAddress()
                || address.isLinkLocalAddress() || address.isSiteLocalAddress() || address.isMulticastAddress()
                || isUniqueLocal(address) || isReservedIpv4(address);
    }

    private static String normalizeHost(String host) {
        String value = host == null ? "" : host;
        while (value.endsWith(".")) value = value.substring(0, value.length() - 1);
        return value;
    }

    private static boolean isIpLiteral(String host) {
        String value = stripIpv6Brackets(host);
        if (value.indexOf(':') >= 0) return true;
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) return false;
        for (String part : parts) {
            if (part.isEmpty() || part.length() > 3) return false;
            if (part.length() > 1 && part.charAt(0) == '0') return false;
            int number = 0;
            for (int i = 0; i < part.length(); i++) {
                char c = part.charAt(i);
                if (c < '0' || c > '9') return false;
                number = number * 10 + c - '0';
            }
            if (number > 255) return false;
        }
        return true;
    }

    private static boolean isAmbiguousNumericAddress(String host) {
        String value = stripIpv6Brackets(host);
        String component = "(?:0[xX][0-9a-fA-F]+|[0-9]+)";
        return value.matches(component + "(?:\\." + component + "){0,3}");
    }

    private static String stripIpv6Brackets(String host) {
        if (host != null && host.length() > 1 && host.charAt(0) == '[' && host.charAt(host.length() - 1) == ']') {
            return host.substring(1, host.length() - 1);
        }
        return host;
    }

    private static boolean isReservedIpv4(InetAddress address) {
        byte[] bytes = address.getAddress();
        if (bytes.length != 4) return false;
        int first = bytes[0] & 0xff;
        int second = bytes[1] & 0xff;
        return first == 0 || (first == 100 && second >= 64 && second <= 127)
                || (first == 192 && second == 0) || (first == 192 && second == 2)
                || (first == 198 && (second == 18 || second == 19))
                || (first == 198 && second == 51) || (first == 203 && second == 0)
                || first >= 224;
    }

    private static boolean isUniqueLocal(InetAddress address) {
        byte[] bytes = address.getAddress();
        return bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc;
    }

    private static String trim(String value) {
        return value == null ? "" : value.trim();
    }

    private static boolean isRemoteUrl(String value) {
        return value != null && value.regionMatches(true, 0, "https://", 0, 8);
    }
}
