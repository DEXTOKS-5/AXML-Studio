package com.dextoks.axmlstudio;

import android.content.Context;

import org.w3c.dom.Attr;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import java.io.ByteArrayOutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.DocumentBuilderFactory;

/** Compiles readable text XML back to Android binary XML (AXML). */
public final class AxmlEncoder {

    private AxmlEncoder() {}

    private static final String ANDROID_NS = "http://schemas.android.com/apk/res/android";
    private static final String XMLNS_NS = "http://www.w3.org/2000/xmlns/";

    private static final class Pool {
        final List<String> strings = new ArrayList<>();
        final Map<String, Integer> index = new LinkedHashMap<>();
        final List<Integer> resourceIds = new ArrayList<>();

        int add(String s) {
            if (s == null) s = "";
            Integer i = index.get(s);
            if (i != null) return i;
            int idx = strings.size();
            strings.add(s);
            index.put(s, idx);
            return idx;
        }

        void reserve(String name, int resId) {
            if (index.containsKey(name)) return;
            int idx = strings.size();
            strings.add(name);
            index.put(name, idx);
            resourceIds.add(resId);
        }
    }

    private static final class Typed {
        int type;
        int data;
        int rawIdx = -1;
    }

    public static byte[] encode(String xmlText, Context ctx) throws Exception {
        AttrIds.init(ctx);
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        try { dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true); } catch (Exception ignored) {}
        Document doc = dbf.newDocumentBuilder().parse(new InputSource(new StringReader(xmlText)));
        Element root = doc.getDocumentElement();
        if (root == null) throw new IllegalArgumentException("Empty XML document");

        Pool pool = new Pool();
        reserveAndroidAttrs(root, pool);
        LinkedHashMap<String, String> nsMap = new LinkedHashMap<>();
        collectNamespaces(root, nsMap);
        if (usesAndroidNs(root) && !nsMap.containsKey(ANDROID_NS)) {
            nsMap.put(ANDROID_NS, "android");
        }
        for (Map.Entry<String, String> e : nsMap.entrySet()) {
            pool.add(e.getValue());
            pool.add(e.getKey());
        }
        precollect(root, pool);

        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeChunk(body, buildStringPool(pool));
        writeChunk(body, buildResourceMap(pool));
        for (Map.Entry<String, String> e : nsMap.entrySet()) {
            writeChunk(body, nsChunk(0x0100, pool.index.get(e.getValue()), pool.index.get(e.getKey())));
        }
        encodeElement(root, pool, body);
        List<Map.Entry<String, String>> entries = new ArrayList<>(nsMap.entrySet());
        for (int i = entries.size() - 1; i >= 0; i--) {
            Map.Entry<String, String> e = entries.get(i);
            writeChunk(body, nsChunk(0x0101, pool.index.get(e.getValue()), pool.index.get(e.getKey())));
        }

        byte[] bodyBytes = body.toByteArray();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(le16(0x0003));
        out.writeBytes(le16(8));
        out.writeBytes(le32(8 + bodyBytes.length));
        out.writeBytes(bodyBytes);
        return out.toByteArray();
    }

    private static void reserveAndroidAttrs(Element el, Pool pool) {
        NamedNodeMap nm = el.getAttributes();
        for (int i = 0; i < nm.getLength(); i++) {
            Node n = nm.item(i);
            if (!(n instanceof Attr)) continue;
            Attr a = (Attr) n;
            if (isXmlns(a)) continue;
            String ns = a.getNamespaceURI();
            String local = a.getLocalName() != null ? a.getLocalName() : a.getName();
            if (ANDROID_NS.equals(ns)) {
                Integer id = AttrIds.get(local);
                if (id != null) pool.reserve(local, id);
            }
        }
        NodeList kids = el.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node k = kids.item(i);
            if (k instanceof Element) reserveAndroidAttrs((Element) k, pool);
        }
    }

    private static void collectNamespaces(Element el, Map<String, String> nsMap) {
        String ens = el.getNamespaceURI();
        if (ens != null) {
            String p = el.getPrefix();
            if (p == null || p.isEmpty()) p = "ns";
            if (!nsMap.containsKey(ens)) nsMap.put(ens, p);
        }
        NamedNodeMap nm = el.getAttributes();
        for (int i = 0; i < nm.getLength(); i++) {
            Node n = nm.item(i);
            if (!(n instanceof Attr)) continue;
            Attr a = (Attr) n;
            if (isXmlns(a)) continue;
            String ans = a.getNamespaceURI();
            if (ans != null) {
                String p = a.getPrefix();
                if (p == null || p.isEmpty()) p = "ns";
                if (!nsMap.containsKey(ans)) nsMap.put(ans, p);
            }
        }
        NodeList kids = el.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node k = kids.item(i);
            if (k instanceof Element) collectNamespaces((Element) k, nsMap);
        }
    }

    private static boolean usesAndroidNs(Element el) {
        NamedNodeMap nm = el.getAttributes();
        for (int i = 0; i < nm.getLength(); i++) {
            Node n = nm.item(i);
            if (n instanceof Attr && ANDROID_NS.equals(((Attr) n).getNamespaceURI())) return true;
        }
        NodeList kids = el.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node k = kids.item(i);
            if (k instanceof Element && usesAndroidNs((Element) k)) return true;
        }
        return false;
    }

    private static boolean isXmlns(Attr a) {
        if ("xmlns".equals(a.getName()) || a.getName().startsWith("xmlns:")) return true;
        return XMLNS_NS.equals(a.getNamespaceURI());
    }

    private static void precollect(Element el, Pool pool) {
        String name = el.getLocalName() != null ? el.getLocalName() : el.getTagName();
        pool.add(name);
        if (el.getNamespaceURI() != null) pool.add(el.getNamespaceURI());
        NamedNodeMap nm = el.getAttributes();
        for (int i = 0; i < nm.getLength(); i++) {
            Node n = nm.item(i);
            if (!(n instanceof Attr)) continue;
            Attr a = (Attr) n;
            if (isXmlns(a)) continue;
            if (a.getNamespaceURI() != null) pool.add(a.getNamespaceURI());
            String local = a.getLocalName() != null ? a.getLocalName() : a.getName();
            pool.add(local);
            typedOf(a.getValue(), pool);
        }
        NodeList kids = el.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node k = kids.item(i);
            if (k instanceof Element) precollect((Element) k, pool);
        }
    }

    private static Typed typedOf(String v, Pool pool) {
        Typed t = new Typed();
        if (v == null) v = "";
        if (v.startsWith("@")) {
            Integer id = parseRef(v.substring(1));
            if (id != null) { t.type = 0x01; t.data = id; return t; }
        } else if (v.startsWith("?")) {
            Integer id = parseRef(v.substring(1));
            if (id != null) { t.type = 0x02; t.data = id; return t; }
        }
        if ("true".equals(v)) { t.type = 0x12; t.data = -1; return t; }
        if ("false".equals(v)) { t.type = 0x12; t.data = 0; return t; }
        if (v.matches("-?\\d+")) {
            try {
                long l = Long.parseLong(v);
                t.type = 0x10;
                t.data = (int) l;
                return t;
            } catch (Exception ignored) {}
        }
        if (v.matches("0[xX][0-9a-fA-F]{1,8}")) {
            try {
                long l = Long.parseLong(v.substring(2), 16);
                t.type = 0x11;
                t.data = (int) l;
                return t;
            } catch (Exception ignored) {}
        }
        if (v.matches("-?\\d+\\.\\d+")) {
            try {
                t.type = 0x04;
                t.data = Float.floatToIntBits(Float.parseFloat(v));
                return t;
            } catch (Exception ignored) {}
        }
        int sidx = pool.add(v);
        t.type = 0x03;
        t.data = sidx;
        t.rawIdx = sidx;
        return t;
    }

    private static Integer parseRef(String s) {
        try {
            String h;
            if (s.startsWith("0x") || s.startsWith("0X")) h = s.substring(2);
            else h = s;
            if (!h.matches("[0-9a-fA-F]{1,8}")) return null;
            if (h.length() < 6 && !(s.startsWith("0x") || s.startsWith("0X"))) return null;
            return (int) Long.parseLong(h, 16);
        } catch (Exception e) {
            return null;
        }
    }

    private static void encodeElement(Element el, Pool pool, ByteArrayOutputStream out) throws Exception {
        String name = el.getLocalName() != null ? el.getLocalName() : el.getTagName();
        int nameIdx = pool.add(name);
        int nsIdx = el.getNamespaceURI() == null ? -1 : pool.add(el.getNamespaceURI());

        List<byte[]> attrs = new ArrayList<>();
        NamedNodeMap nm = el.getAttributes();
        for (int i = 0; i < nm.getLength(); i++) {
            Node n = nm.item(i);
            if (!(n instanceof Attr)) continue;
            Attr a = (Attr) n;
            if (isXmlns(a)) continue;
            String ans = a.getNamespaceURI();
            String local = a.getLocalName() != null ? a.getLocalName() : a.getName();
            int aNsIdx = ans == null ? -1 : pool.add(ans);
            int aNameIdx = pool.add(local);
            Typed tv = typedOf(a.getValue(), pool);
            ByteArrayOutputStream ab = new ByteArrayOutputStream(20);
            ab.writeBytes(le32(aNsIdx));
            ab.writeBytes(le32(aNameIdx));
            ab.writeBytes(le32(tv.rawIdx));
            ab.writeBytes(le16(8));
            ab.write(0);
            ab.write(tv.type);
            ab.writeBytes(le32(tv.data));
            attrs.add(ab.toByteArray());
        }

        int count = attrs.size();
        int total = 16 + 20 + 20 * count;
        ByteArrayOutputStream ch = new ByteArrayOutputStream(total);
        ch.writeBytes(le16(0x0102));
        ch.writeBytes(le16(16));
        ch.writeBytes(le32(total));
        ch.writeBytes(le32(1));
        ch.writeBytes(le32(-1));
        ch.writeBytes(le32(nsIdx));
        ch.writeBytes(le32(nameIdx));
        ch.writeBytes(le16(20));
        ch.writeBytes(le16(20));
        ch.writeBytes(le16(count));
        ch.writeBytes(le16(0));
        ch.writeBytes(le16(0));
        ch.writeBytes(le16(0));
        for (byte[] a : attrs) ch.writeBytes(a);
        out.writeBytes(ch.toByteArray());

        NodeList kids = el.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node k = kids.item(i);
            if (k instanceof Element) encodeElement((Element) k, pool, out);
        }

        ByteArrayOutputStream ee = new ByteArrayOutputStream(24);
        ee.writeBytes(le16(0x0103));
        ee.writeBytes(le16(16));
        ee.writeBytes(le32(24));
        ee.writeBytes(le32(1));
        ee.writeBytes(le32(-1));
        ee.writeBytes(le32(nsIdx));
        ee.writeBytes(le32(nameIdx));
        out.write(ee.toByteArray());
    }

    private static byte[] buildStringPool(Pool pool) throws Exception {
        int count = pool.strings.size();
        int stringsStart = 28 + 4 * count;
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        int[] offsets = new int[count];
        for (int i = 0; i < count; i++) {
            offsets[i] = data.size();
            String s = pool.strings.get(i);
            byte[] b = s.getBytes(StandardCharsets.UTF_8);
            writeLen8(data, s.length());
            writeLen8(data, b.length);
            data.writeBytes(b);
            data.write(0);
        }
        while (data.size() % 4 != 0) data.write(0);
        int size = 28 + 4 * count + data.size();
        ByteArrayOutputStream ch = new ByteArrayOutputStream(size);
        ch.writeBytes(le16(0x0001));
        ch.writeBytes(le16(28));
        ch.writeBytes(le32(size));
        ch.writeBytes(le32(count));
        ch.writeBytes(le32(0));
        ch.writeBytes(le32(0x100));
        ch.writeBytes(le32(stringsStart));
        ch.writeBytes(le32(0));
        for (int o : offsets) ch.writeBytes(le32(o));
        ch.writeBytes(data.toByteArray());
        return ch.toByteArray();
    }

    private static void writeLen8(ByteArrayOutputStream out, int len) {
        if (len > 0x7FFF) len = 0x7FFF;
        if (len > 0x7F) {
            out.write(((len >> 8) & 0x7F) | 0x80);
            out.write(len & 0xFF);
        } else {
            out.write(len);
        }
    }

    private static byte[] buildResourceMap(Pool pool) {
        int n = pool.resourceIds.size();
        ByteArrayOutputStream ch = new ByteArrayOutputStream(8 + 4 * n);
        ch.writeBytes(le16(0x0180));
        ch.writeBytes(le16(8));
        ch.writeBytes(le32(8 + 4 * n));
        for (int id : pool.resourceIds) ch.writeBytes(le32(id));
        return ch.toByteArray();
    }

    private static byte[] nsChunk(int type, int prefixIdx, int uriIdx) {
        ByteArrayOutputStream ch = new ByteArrayOutputStream(24);
        ch.writeBytes(le16(type));
        ch.writeBytes(le16(16));
        ch.writeBytes(le32(24));
        ch.writeBytes(le32(1));
        ch.writeBytes(le32(-1));
        ch.writeBytes(le32(prefixIdx));
        ch.writeBytes(le32(uriIdx));
        return ch.toByteArray();
    }

    private static void writeChunk(ByteArrayOutputStream out, byte[] chunk) throws Exception {
        out.writeBytes(chunk);
    }

    private static byte[] le16(int v) {
        return new byte[]{(byte) (v & 0xFF), (byte) ((v >> 8) & 0xFF)};
    }

    private static byte[] le32(int v) {
        return new byte[]{(byte) (v & 0xFF), (byte) ((v >> 8) & 0xFF), (byte) ((v >> 16) & 0xFF), (byte) ((v >> 24) & 0xFF)};
    }
}
