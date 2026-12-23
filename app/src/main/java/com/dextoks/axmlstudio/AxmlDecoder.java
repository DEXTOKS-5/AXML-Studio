package com.dextoks.axmlstudio;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Decodes Android binary XML (AXML) to readable text XML. */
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

    private static class Node {
        String name;
        String ns;
        final List<Attr> attrs = new ArrayList<>();
        final List<Node> children = new ArrayList<>();
    }

    private static class Attr {
        String ns;
        String name;
        String value;
    }

    public static String decode(byte[] data) throws Exception {
        if (!isAxml(data)) throw new IllegalArgumentException("Not a binary AXML file");
        String[] strings = new String[0];
        Map<String, String> uriToPrefix = new HashMap<>();
        uriToPrefix.put("http://schemas.android.com/apk/res/android", "android");
        Deque<Node> stack = new ArrayDeque<>();
        Node root = null;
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
                    int ns = u32(data, pos + 16);
                    int nameIdx = u32(data, pos + 20);
                    int attrStart = u16(data, pos + 24);
                    int attrSize = u16(data, pos + 26);
                    int attrCount = u16(data, pos + 28);
                    Node node = new Node();
                    node.name = idx(strings, nameIdx);
                    node.ns = idx(strings, ns);
                    int ap = pos + 16 + attrStart;
                    for (int i = 0; i < attrCount; i++) {
                        int a = ap + i * attrSize;
                        if (a + 20 > data.length) break;
                        Attr at = new Attr();
                        at.ns = idx(strings, u32(data, a));
                        at.name = idx(strings, u32(data, a + 4));
                        int rawIdx = u32(data, a + 8);
                        int dataType = u8(data, a + 15);
                        int val = u32(data, a + 16);
                        at.value = formatValue(strings, rawIdx, dataType, val);
                        if (at.name != null) node.attrs.add(at);
                    }
                    if (stack.isEmpty()) root = node;
                    else stack.peek().children.add(node);
                    stack.push(node);
                    break;
                }
                case 0x0103:
                    if (!stack.isEmpty()) stack.pop();
                    break;
                default:
                    break;
            }
            pos += size;
        }
        if (root == null) throw new IllegalArgumentException("No XML root element found");
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n");
        writeNode(root, uriToPrefix, sb, 0);
        return sb.toString();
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

    private static String formatValue(String[] s, int rawIdx, int type, int data) {
        if (rawIdx >= 0) {
            String v = idx(s, rawIdx);
            if (v != null) return v;
        }
        switch (type) {
            case 0x01: return String.format("@0x%08x", data);
            case 0x02: return String.format("?0x%08x", data);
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

    private static void writeNode(Node n, Map<String, String> uriToPrefix, StringBuilder sb, int depth) {
        for (int i = 0; i < depth; i++) sb.append("  ");
        sb.append('<');
        String tag = n.name == null ? "node" : n.name;
        if (n.ns != null) {
            String pf = uriToPrefix.get(n.ns);
            if (pf != null) sb.append(pf).append(':');
        }
        sb.append(tag);
        if (depth == 0) {
            java.util.List<java.util.Map.Entry<String, String>> nsList = new java.util.ArrayList<>(uriToPrefix.entrySet());
            nsList.sort(java.util.Comparator.comparing(java.util.Map.Entry::getValue));
            for (java.util.Map.Entry<String, String> e : nsList) {
                sb.append("\n  xmlns:").append(e.getValue()).append("=\"").append(escape(e.getKey())).append("\"");
            }
        }
        for (Attr a : n.attrs) {
            sb.append('\n');
            for (int i = 0; i < depth + 1; i++) sb.append("  ");
            if (a.ns != null) {
                String pf = uriToPrefix.get(a.ns);
                sb.append(pf != null ? pf : "ns").append(':');
            }
            sb.append(a.name == null ? "attr" : a.name)
              .append("=\"")
              .append(escape(a.value))
              .append('"');
        }
        if (n.children.isEmpty()) {
            sb.append(" />\n");
        } else {
            sb.append(">\n");
            for (Node c : n.children) writeNode(c, uriToPrefix, sb, depth + 1);
            for (int i = 0; i < depth; i++) sb.append("  ");
            sb.append("</").append(tag).append(">\n");
        }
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
