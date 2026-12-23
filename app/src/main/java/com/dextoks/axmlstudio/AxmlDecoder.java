package com.dextoks.axmlstudio;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Decodes Android binary XML (AXML) to readable text XML. Streaming, no DOM tree. */
public final class AxmlDecoder {

    private AxmlDecoder() {}

    public static boolean isAxml(byte[] d) {
        return d != null && d.length >= 8
                && (d[0] & 0xFF) == 0x03 && (d[1] & 0xFF) == 0x00
                && (d[2] & 0xFF) == 0x08 && (d[3] & 0xFF) == 0x00;
    }

    private static int u8(byte[] d, int p) { return d[p] & 0xFF; }
    private static int u16(byte[] d, int p) { return (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8); }
    private static int u32(byte[] d, int p) {
        return (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8) | ((d[p + 2] & 0xFF) << 16) | ((d[p + 3] & 0xFF) << 24);
    }

    public static String decode(byte[] data) throws Exception {
        return decode(data, null);
    }

    public static String decode(byte[] data, ArscNames arsc) throws Exception {
        if (!isAxml(data)) throw new IllegalArgumentException("Not a binary AXML file");
        String[] strings = new String[0];
        Map<String, String> uriToPrefix = new HashMap<>();
        uriToPrefix.put("http://schemas.android.com/apk/res/android", "android");
        Deque<String> stack = new ArrayDeque<>();
        StringBuilder sb = new StringBuilder(Math.max(1024, data.length * 2));
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        int depth = 0;
        boolean pending = false;
        boolean sawRoot = false;

        int pos = 8;
        int total = u32(data, 4);
        if (total <= 0 || total > data.length) total = data.length;
        while (pos + 8 <= total) {
            int type = u16(data, pos);
            int size = u32(data, pos + 4);
            if (size <= 0 || pos + size > data.length) break;
            switch (type) {
                case 0x0001:
                    strings = parseStringPool(data, pos);
                    break;
                case 0x0100: {
                    String pf = idx(strings, u32(data, pos + 16));
                    String ur = idx(strings, u32(data, pos + 20));
                    if (pf != null && ur != null) uriToPrefix.put(ur, pf);
                    break;
                }
                case 0x0102: {
                    if (pending) {
                        sb.append(">\n");
                        pending = false;
                        depth++;
                    }
                    int ns = u32(data, pos + 16);
                    int nameIdx = u32(data, pos + 20);
                    int attrStart = u16(data, pos + 24);
                    int attrSize = u16(data, pos + 26);
                    int attrCount = u16(data, pos + 28);
                    String name = idx(strings, nameIdx);
                    if (name == null) name = "node";
                    String nsUri = idx(strings, ns);
                    String qname = qualify(nsUri, name, uriToPrefix);

                    indent(sb, depth);
                    sb.append('<').append(qname);
                    if (!sawRoot) {
                        sawRoot = true;
                        List<Map.Entry<String, String>> nsList = new ArrayList<>(uriToPrefix.entrySet());
                        nsList.sort(Comparator.comparing(Map.Entry::getValue));
                        for (Map.Entry<String, String> e : nsList) {
                            sb.append("\n");
                            indent(sb, depth + 1);
                            sb.append("xmlns:").append(e.getValue()).append("=\"")
                              .append(escape(e.getKey())).append('"');
                        }
                    }
                    int ap = pos + 16 + attrStart;
                    for (int i = 0; i < attrCount; i++) {
                        int a = ap + i * attrSize;
                        if (a + 20 > data.length) break;
                        String ans = idx(strings, u32(data, a));
                        String aname = idx(strings, u32(data, a + 4));
                        int rawIdx = u32(data, a + 8);
                        int dataType = u8(data, a + 15);
                        int val = u32(data, a + 16);
                        if (aname == null) continue;
                        sb.append("\n");
                        indent(sb, depth + 1);
                        sb.append(qualify(ans, aname, uriToPrefix)).append("=\"")
                          .append(escape(formatValue(strings, rawIdx, dataType, val, arsc))).append('"');
                    }
                    pending = true;
                    stack.push(qname);
                    break;
                }
                case 0x0103: {
                    if (pending) {
                        sb.append(" />\n");
                        pending = false;
                        if (!stack.isEmpty()) stack.pop();
                    } else {
                        if (depth > 0) depth--;
                        String qn = !stack.isEmpty() ? stack.pop() : "node";
                        indent(sb, depth);
                        sb.append("</").append(qn).append(">\n");
                    }
                    break;
                }
                case 0x0104: {
                    if (pending) {
                        sb.append(">\n");
                        pending = false;
                        depth++;
                    }
                    String txt = idx(strings, u32(data, pos + 16));
                    if (txt != null && !txt.isEmpty()) {
                        indent(sb, depth);
                        sb.append(escape(txt)).append('\n');
                    }
                    break;
                }
                default:
                    break;
            }
            pos += size;
        }
        if (pending) sb.append(" />\n");
        return sb.toString();
    }

    private static String qualify(String nsUri, String name, Map<String, String> uriToPrefix) {
        if (nsUri == null) return name;
        String pf = uriToPrefix.get(nsUri);
        if (pf == null) return name;
        return pf + ":" + name;
    }

    private static void indent(StringBuilder sb, int depth) {
        for (int i = 0; i < depth; i++) sb.append("  ");
    }

    private static String[] parseStringPool(byte[] d, int p) {
        int headerSize = u16(d, p + 2);
        int count = u32(d, p + 8);
        int flags = u32(d, p + 16);
        int stringsStart = u32(d, p + 20);
        boolean utf8 = (flags & 0x100) != 0;
        String[] out = new String[Math.max(0, count)];
        int offsBase = p + headerSize;
        int base = p + stringsStart;
        for (int i = 0; i < count; i++) {
            int off;
            try {
                off = base + u32(d, offsBase + i * 4);
            } catch (Exception e) {
                out[i] = "";
                continue;
            }
            if (off < 0 || off >= d.length) { out[i] = ""; continue; }
            if (utf8) {
                int[] c1 = readLen8(d, off);
                int q = c1[1];
                int[] c2 = readLen8(d, q);
                q = c2[1];
                int blen = c2[0];
                if (q + blen > d.length) blen = Math.max(0, d.length - q);
                out[i] = new String(d, q, blen, StandardCharsets.UTF_8);
            } else {
                int q = off;
                int len = u16(d, q);
                q += 2;
                if ((len & 0x8000) != 0) {
                    len = ((len & 0x7FFF) << 16) | u16(d, q);
                    q += 2;
                }
                int blen = len * 2;
                if (q + blen > d.length) blen = Math.max(0, d.length - q);
                out[i] = new String(d, q, blen, StandardCharsets.UTF_16LE);
            }
        }
        return out;
    }

    private static int[] readLen8(byte[] d, int p) {
        int b = d[p] & 0xFF;
        if ((b & 0x80) != 0) {
            return new int[]{((b & 0x7F) << 8) | (d[p + 1] & 0xFF), p + 2};
        }
        return new int[]{b, p + 1};
    }

    private static String formatValue(String[] s, int rawIdx, int type, int data, ArscNames arsc) {
        if (rawIdx >= 0) {
            String v = idx(s, rawIdx);
            if (v != null) return v;
        }
        switch (type) {
            case 0x01: {
                String nm = arsc != null ? arsc.nameForId(data) : null;
                return nm != null ? "@" + nm : String.format("@0x%08x", data);
            }
            case 0x02: {
                String nm = arsc != null ? arsc.nameForId(data) : null;
                return nm != null ? "?" + nm : String.format("?0x%08x", data);
            }
            case 0x03: {
                String v = idx(s, data);
                return v != null ? v : "";
            }
            case 0x04: return String.valueOf(Float.intBitsToFloat(data));
            case 0x10: return String.valueOf(data);
            case 0x11: return String.format("0x%x", data);
            case 0x12: return data != 0 ? "true" : "false";
            default: return String.format("0x%08x", data);
        }
    }

    private static String idx(String[] s, int i) {
        return (i < 0 || i >= s.length) ? null : s[i];
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                default: b.append(c);
            }
        }
        return b.toString();
    }
}
