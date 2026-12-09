package io.github.quan0505.daednext;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Pure-Java classifier for QR scan results (proxy node links or subscription URLs). */
final class ScanPayload {
    static final int KIND_UNKNOWN = 0;
    static final int KIND_NODES = 1;
    static final int KIND_SUBSCRIPTION = 2;

    private static final Set<String> NODE_SCHEMES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "vmess", "vless", "trojan", "ss", "ssr", "anytls", "hysteria", "hysteria2", "hy2",
            "tuic", "juicity", "socks", "socks5", "socks5h", "socks4", "socks4a", "wireguard", "wg",
            "naive", "naive+https", "naive+quic", "shadowtls", "mieru", "snell"
    )));

    final int kind;
    final String raw;
    final List<String> nodeLinks;
    final String subscriptionUrl;
    final String suggestedName;

    private ScanPayload(int kind, String raw, List<String> nodeLinks, String subscriptionUrl, String suggestedName) {
        this.kind = kind;
        this.raw = raw == null ? "" : raw;
        this.nodeLinks = Collections.unmodifiableList(nodeLinks);
        this.subscriptionUrl = subscriptionUrl == null ? "" : subscriptionUrl;
        this.suggestedName = suggestedName == null ? "" : suggestedName;
    }

    static ScanPayload parse(String rawInput) {
        String text = rawInput == null ? "" : rawInput.trim();
        if (text.isEmpty()) return new ScanPayload(KIND_UNKNOWN, "", Collections.emptyList(), "", "");

        // 1. Shadowrocket / v2rayN sub:// Base64 subscription QR
        if (startsWithScheme(text, "sub")) {
            ScanPayload sub = parseSubScheme(text);
            if (sub != null) return sub;
        }

        // 2. Direct lines check (node links vs subscription URL)
        List<String> lines = nonEmptyLines(text);
        List<String> directNodes = extractNodeLinks(lines);
        if (!directNodes.isEmpty()) {
            return new ScanPayload(KIND_NODES, text, directNodes, "", "");
        }

        if (lines.size() == 1) {
            String single = lines.get(0);
            if (isHttpSubscriptionUrl(single)) {
                return new ScanPayload(KIND_SUBSCRIPTION, text, Collections.emptyList(), single, guessSubscriptionName(single, ""));
            }
            // 3. Maybe Base64-encoded node list or URL
            String decoded = tryDecodeBase64Text(single);
            if (decoded != null) {
                List<String> decodedLines = nonEmptyLines(decoded);
                List<String> decodedNodes = extractNodeLinks(decodedLines);
                if (!decodedNodes.isEmpty()) {
                    return new ScanPayload(KIND_NODES, text, decodedNodes, "", "");
                }
                if (decodedLines.size() == 1 && isHttpSubscriptionUrl(decodedLines.get(0))) {
                    String url = decodedLines.get(0);
                    return new ScanPayload(KIND_SUBSCRIPTION, text, Collections.emptyList(), url, guessSubscriptionName(url, ""));
                }
            }
        }

        return new ScanPayload(KIND_UNKNOWN, text, Collections.emptyList(), "", "");
    }

    private static ScanPayload parseSubScheme(String text) {
        String body = text.substring(6); // after "sub://"
        String remarks = "";
        int hash = body.indexOf('#');
        if (hash >= 0) {
            remarks = urlDecode(body.substring(hash + 1));
            body = body.substring(0, hash);
        }
        int query = body.indexOf('?');
        if (query >= 0) {
            String q = body.substring(query + 1);
            body = body.substring(0, query);
            for (String part : q.split("&")) {
                int eq = part.indexOf('=');
                if (eq > 0 && "remarks".equalsIgnoreCase(part.substring(0, eq))) {
                    remarks = urlDecode(part.substring(eq + 1));
                }
            }
        }
        String decoded = tryDecodeBase64Text(body.trim());
        if (decoded == null) return null;
        String url = decoded.trim();
        if (!isHttpSubscriptionUrl(url)) return null;
        return new ScanPayload(KIND_SUBSCRIPTION, text, Collections.emptyList(), url, guessSubscriptionName(url, remarks));
    }

    private static List<String> nonEmptyLines(String text) {
        List<String> result = new ArrayList<>();
        for (String line : text.split("\\r?\\n")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) result.add(trimmed);
        }
        return result;
    }

    private static List<String> extractNodeLinks(List<String> lines) {
        List<String> nodes = new ArrayList<>();
        for (String line : lines) {
            String scheme = schemeOf(line);
            if (scheme != null && NODE_SCHEMES.contains(scheme)) {
                nodes.add(line);
            }
        }
        return nodes;
    }

    static String schemeOf(String line) {
        int idx = line.indexOf("://");
        if (idx <= 0 || idx + 3 >= line.length()) return null;
        String scheme = line.substring(0, idx);
        if (!scheme.matches("[A-Za-z][A-Za-z0-9+.-]*")) return null;
        return scheme.toLowerCase(Locale.ROOT);
    }

    private static boolean startsWithScheme(String text, String expected) {
        return expected.equals(schemeOf(text));
    }

    static boolean isHttpSubscriptionUrl(String text) {
        String scheme = schemeOf(text);
        if (!"http".equals(scheme) && !"https".equals(scheme)) return false;
        try {
            URI uri = new URI(text);
            return uri.getHost() != null && !uri.getHost().isEmpty();
        } catch (Exception ignored) {
            return false;
        }
    }

    static String guessSubscriptionName(String url, String explicitRemarks) {
        if (explicitRemarks != null && !explicitRemarks.trim().isEmpty()) {
            return sanitizeName(explicitRemarks);
        }
        try {
            URI uri = new URI(url);
            if (uri.getRawFragment() != null && !uri.getRawFragment().isEmpty()) {
                String frag = sanitizeName(urlDecode(uri.getRawFragment()));
                if (!frag.isEmpty()) return frag;
            }
            if (uri.getHost() != null && !uri.getHost().isEmpty()) {
                return sanitizeName(uri.getHost());
            }
        } catch (Exception ignored) {}
        return "";
    }

    private static String sanitizeName(String value) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < value.length() && out.length() < 48; i++) {
            char c = value.charAt(i);
            if (!Character.isISOControl(c)) out.append(c);
        }
        return out.toString().trim();
    }

    private static String urlDecode(String value) {
        try {
            return URLDecoder.decode(value, "UTF-8");
        } catch (Exception ignored) {
            return value;
        }
    }

    static String tryDecodeBase64Text(String input) {
        String clean = input.replaceAll("\\s+", "");
        if (clean.length() < 12 || !clean.matches("[A-Za-z0-9+/_=-]+")) return null;
        String std = clean.replace('-', '+').replace('_', '/');
        int pad = std.length() % 4;
        if (pad == 1) return null;
        if (pad > 0) std += "====".substring(pad);
        try {
            byte[] bytes = Base64.getDecoder().decode(std);
            if (bytes.length == 0) return null;
            int printable = 0;
            for (byte b : bytes) {
                int v = b & 0xFF;
                if (v == 9 || v == 10 || v == 13 || v >= 32) printable++;
            }
            if (printable * 10 < bytes.length * 9) return null;
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    String joinedNodes() {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < nodeLinks.size(); i++) {
            if (i > 0) out.append('\n');
            out.append(nodeLinks.get(i));
        }
        return out.toString();
    }
}
