package com.dextoks.axmlstudio;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/** Minimal resources.arsc parser: resource id <-> "type/name" (e.g. 0x7f100023 <-> string/app_name). */
public final class ArscNames {

    private final Map<Integer, String> idToName = new HashMap<>();
    private final Map<String, Integer> nameToId = new HashMap<>();

    private ArscNames() {}

    public String nameForId(int id) {
        return idToName.get(id);
    }

    public Integer idForName(String name) {
        return nameToId.get(name);
    }

    public int size() {
        return idToName.size();
    }

    public static ArscNames parse(byte[] d) {
        ArscNames out = new ArscNames();
        if (d == null || d.length < 12) return out;
        if (u16(d, 0) != 0x0002) return out;
        int headerSize = u16(d, 2);
        int size = u32(d, 4);
        if (size <= 0 || size > d.length) size = d.length;
        int pos = headerSize >= 12 ? headerSize : 12;
        while (pos + 8 <= size) {
            int type = u16(d, pos);
            int csize = u32(d, pos + 4);
            if (csize <= 0 || pos + csize > d.length) break;
            if (type == 0x0200) parsePackage(d, pos, csize, out);
            pos += csize;
        }
        return out;
    }

    private static void parsePackage(byte[] d, int p, int csize, ArscNames out) {
        try {
            int headerSize = u16(d, p + 2);
            int pkgId = u32(d, p + 8) & 0xFF;
            int typeStringsOff = u32(d, p + 268);
            int keyStringsOff = u32(d, p + 276);
            String[] types = parsePool(d, p + typeStringsOff);
            String[] keys = parsePool(d, p + keyStringsOff);
            int pos = p + headerSize;
            int end = p + csize;
            while (pos + 8 <= end) {
                int type = u16(d, pos);
                int csz = u32(d, pos + 4);
                if (csz <= 0 || pos + csz > end) break;
                if (type == 0x0201) {
                    int chunkHeaderSize = u16(d, pos + 2);
                    int id = u8(d, pos + 8);
                    int entryCount = u32(d, pos + 12);
                    int entriesStart = u32(d, pos + 16);
                    int offsetsBase = pos + chunkHeaderSize;
                    for (int i = 0; i < entryCount; i++) {
                        int off = u32(d, offsetsBase + i * 4);
                        if (off == 0xFFFFFFFF) continue;
                        int ep = pos + entriesStart + off;
                        if (ep + 8 > d.length) continue;
                        int keyIdx = u32(d, ep + 4);
                        String key = (keyIdx >= 0 && keyIdx < keys.length) ? keys[keyIdx] : null;
                        String typeName = (id >= 1 && id <= types.length) ? types[id - 1] : ("type" + id);
                        if (key == null || key.isEmpty()) continue;
                        int resId = (pkgId << 24) | (id << 16) | i;
                        String full = typeName + "/" + key;
                        out.idToName.put(resId, full);
                        out.nameToId.put(full, resId);
                    }
                }
                pos += csz;
            }
        } catch (Exception ignored) {}
    }

    private static String[] parsePool(byte[] d, int p) {
        try {
            int headerSize = u16(d, p + 2);
            int count = u32(d, p + 8);
            int flags = u32(d, p + 16);
            int stringsStart = u32(d, p + 20);
            boolean utf8 = (flags & 0x100) != 0;
            String[] out = new String[Math.max(0, count)];
            int offsBase = p + headerSize;
            int base = p + stringsStart;
            for (int i = 0; i < count; i++) {
                int off = base + u32(d, offsBase + i * 4);
                if (off < 0 || off >= d.length) { out[i] = ""; continue; }
                if (utf8) {
                    int q = off;
                    int b = d[q] & 0xFF;
                    if ((b & 0x80) != 0) q += 2; else q += 1;
                    b = d[q] & 0xFF;
                    int blen;
                    if ((b & 0x80) != 0) {
                        blen = ((b & 0x7F) << 8) | (d[q + 1] & 0xFF);
                        q += 2;
                    } else {
                        blen = b;
                        q += 1;
                    }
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
        } catch (Exception e) {
            return new String[0];
        }
    }

    private static int u8(byte[] d, int p) { return d[p] & 0xFF; }
    private static int u16(byte[] d, int p) { return (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8); }
    private static int u32(byte[] d, int p) {
        return (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8) | ((d[p + 2] & 0xFF) << 16) | ((d[p + 3] & 0xFF) << 24);
    }
}
