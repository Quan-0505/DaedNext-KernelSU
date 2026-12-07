package io.github.quan0505.daednext;

import java.util.*;
import java.util.regex.*;

/** Conservative routing classification. Interface presence alone never means full VPN. */
final class TunnelRoutes {
    final Set<String> wireguard = new LinkedHashSet<>();
    final Set<String> activeWireguard = new LinkedHashSet<>();
    final Map<String,String> sections = new LinkedHashMap<>();
    String ipv4 = "", ipv6 = "", mode = "unknown";

    TunnelRoutes(String snapshot) {
        String section = "";
        for (String line : snapshot.split("\n")) {
            if (line.matches("\\[[A-Za-z0-9]+\\]")) {
                section = line.substring(1,line.length()-1);
                sections.put(section, "");
            } else if (!section.isEmpty()) sections.put(section, sections.get(section)+line+"\n");
        }
        for (String line : part("links").split("\n")) {
            Matcher name = Pattern.compile("^\\d+: ([^:@ ]+)(?:@[^: ]+)?:").matcher(line);
            if (!name.find() || !Pattern.compile("\\bwireguard\\b").matcher(line).find()) continue;
            wireguard.add(name.group(1));
            if (Pattern.compile("<[^>]*\\bUP\\b[^>]*>").matcher(line).find()) activeWireguard.add(name.group(1));
        }
        ipv4 = device(part("app4")); ipv6 = device(part("app6"));
        if (part("links").trim().isEmpty()) return;
        if (wireguard.isEmpty()) { mode = "none"; return; }
        if (activeWireguard.isEmpty()) { mode = "inactive"; return; }
        if (activeWireguard.contains(ipv4) || activeWireguard.contains(ipv6)) { mode = "public"; return; }
        boolean routed = false, broad = false;
        for (int family : new int[]{4,6}) {
            for (String line : part("routes"+family).split("\n")) {
                if (!activeWireguard.contains(device(line))) continue;
                String table = token(line,"table");
                if (table.isEmpty()) table = "main";
                if (!Pattern.compile("\\b(?:lookup|table) "+Pattern.quote(table)+"(?:\\s|$)").matcher(part("rules"+family)).find()) continue;
                routed = true;
                String prefix = line.trim().split("\\s+")[0];
                if (prefix.equals("default") || prefix.equals("0.0.0.0/0") || prefix.equals("::/0") || prefix.endsWith("/1")) broad = true;
            }
        }
        if (broad) mode = "policy";
        else if (routed && (!ipv4.isEmpty() || !ipv6.isEmpty())) mode = "split";
    }
    String part(String key) { return sections.getOrDefault(key, ""); }
    static String token(String line,String key) {
        Matcher m=Pattern.compile("(?:^|\\s)"+Pattern.quote(key)+" ([^\\s]+)").matcher(line);
        return m.find()?m.group(1):"";
    }
    static String device(String line) { return token(line,"dev"); }
}
