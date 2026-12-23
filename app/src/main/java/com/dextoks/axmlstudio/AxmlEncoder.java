package com.dextoks.axmlstudio;

import android.content.Context;

import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.DefaultHandler;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.SAXParserFactory;

/** Compiles text XML to Android binary XML (AXML). Streaming SAX encoder — large files supported. */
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
        ByteArrayOutputStream bos = new ByteArrayOutputStream(Math.max(1024, xmlText.length()));
        encodeToStream(xmlText, ctx, bos, null);
        return bos.toByteArray();
    }

    public static void encodeToStream(String xmlText, Context ctx, OutputStream out) throws Exception {
        encodeToStream(xmlText, ctx, out, null);
    }

    /** Streams compiled AXML to out. Uses a temp file for element chunks so huge XML works. */
    public static void encodeToStream(String xmlText, Context ctx, OutputStream out, ArscNames arsc) throws Exception {
        AttrIds.init(ctx);
        final Pool pool = new Pool();

        File cacheDir = (ctx != null && ctx.getCacheDir() != null)
                ? ctx.getCacheDir() : new File(System.getProperty("java.io.tmpdir", "."));
        File tmp = File.createTempFile("axml_enc", ".tmp", cacheDir);
        try {
            SAXParserFactory spf = SAXParserFactory.newInstance();
            spf.setNamespaceAware(true);

            // Pass 1: collect android attributes actually used, then reserve only those
            final LinkedHashSet<String> usedAttrs = new LinkedHashSet<>();
            XMLReader reader1 = spf.newSAXParser().getXMLReader();
            reader1.setContentHandler(new DefaultHandler() {
                @Override
                public void startElement(String uri, String localName, String qName, Attributes attrs) {
                    for (int i = 0; i < attrs.getLength(); i++) {
                        if (ANDROID_NS.equals(attrs.getURI(i))) {
                            String ln = attrs.getLocalName(i);
                            if (ln == null || ln.isEmpty()) ln = attrs.getQName(i);
                            if (ln != null && !ln.isEmpty()) usedAttrs.add(ln);
                        }
                    }
                }
            });
            reader1.parse(new InputSource(new StringReader(xmlText)));
            for (String attrName : usedAttrs) {
                Integer id = AttrIds.get(attrName);
                if (id != null) pool.reserve(attrName, id);
            }

            // Pass 2: stream element chunks to temp file
            XMLReader reader = spf.newSAXParser().getXMLReader();
            final List<String[]> nsOrder = new ArrayList<>();
            final Map<String, String> nsSeen = new LinkedHashMap<>();
            try (OutputStream tmpOut = new BufferedOutputStream(new FileOutputStream(tmp), 65536)) {
                reader.setContentHandler(new Handler(pool, tmpOut, nsOrder, nsSeen, arsc));
                reader.parse(new InputSource(new StringReader(xmlText)));
            }

            byte[] stringPool = buildStringPool(pool);
            byte[] resMap = buildResourceMap(pool);

            List<byte[]> nsChunks = new ArrayList<>();
            for (Map.Entry<String, String> e : nsSeen.entrySet()) {
                Integer pIdx = pool.index.get(e.getValue());
                Integer uIdx = pool.index.get(e.getKey());
                if (pIdx == null || uIdx == null) continue;
                nsChunks.add(nsChunk(0x0100, pIdx, uIdx));
            }

            long total = 8L + stringPool.length + resMap.length + (long) nsChunks.size() * 48L + tmp.length();
            if (total > Integer.MAX_VALUE) throw new Exception("Output too large");

            ByteArrayOutputStream head = new ByteArrayOutputStream(8);
            head.writeBytes(le16(0x0003));
            head.writeBytes(le16(8));
            head.writeBytes(le32((int) total));
            out.write(head.toByteArray());
            out.write(stringPool);
            out.write(resMap);
            for (byte[] c : nsChunks) out.write(c);
            try (InputStream in = new FileInputStream(tmp)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            for (int i = nsChunks.size() - 1; i >= 0; i--) {
                String uri = null, prefix = null;
                int count = -1;
                for (Map.Entry<String, String> e : nsSeen.entrySet()) {
                    count++;
                    if (count == i) { uri = e.getKey(); prefix = e.getValue(); break; }
                }
                if (uri == null) continue;
                Integer pIdx = pool.index.get(prefix);
                Integer uIdx = pool.index.get(uri);
                if (pIdx == null || uIdx == null) continue;
                out.write(nsChunk(0x0101, pIdx, uIdx));
            }
            out.flush();
        } finally {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }

    private static final class Handler extends DefaultHandler {
        private final Pool pool;
        private final OutputStream out;
        private final List<String[]> nsOrder;
        private final Map<String, String> nsSeen;
        private final ArscNames arsc;

        Handler(Pool pool, OutputStream out, List<String[]> nsOrder, Map<String, String> nsSeen, ArscNames arsc) {
            this.pool = pool;
            this.out = out;
            this.nsOrder = nsOrder;
            this.nsSeen = nsSeen;
            this.arsc = arsc;
        }

        @Override
        public void startPrefixMapping(String prefix, String uri) {
            if (uri == null || uri.isEmpty()) return;
            String p = (prefix == null || prefix.isEmpty()) ? "ns" : prefix;
            if (!nsSeen.containsKey(uri)) nsSeen.put(uri, p);
            nsOrder.add(new String[]{prefix, uri});
            pool.add(p);
            pool.add(uri);
        }

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attrs) throws SAXException {
            try {
                String name = (localName != null && !localName.isEmpty()) ? localName : qName;
                int nameIdx = pool.add(name);
                int nsIdx = (uri == null || uri.isEmpty()) ? -1 : pool.add(uri);

                List<byte[]> encAttrs = new ArrayList<>();
                for (int i = 0; i < attrs.getLength(); i++) {
                    String aq = attrs.getQName(i);
                    if (aq != null && (aq.equals("xmlns") || aq.startsWith("xmlns:"))) continue;
                    String auri = attrs.getURI(i);
                    if (XMLNS_NS.equals(auri)) continue;
                    String alocal = attrs.getLocalName(i);
                    if (alocal == null || alocal.isEmpty()) alocal = aq;
                    if (alocal == null || alocal.isEmpty()) continue;
                    String aval = attrs.getValue(i);
                    int aNsIdx = (auri == null || auri.isEmpty()) ? -1 : pool.add(auri);
                    int aNameIdx = pool.add(alocal);
                    Typed tv = typedOf(aval, pool, arsc);
                    ByteArrayOutputStream ab = new ByteArrayOutputStream(20);
                    ab.writeBytes(le32(aNsIdx));
                    ab.writeBytes(le32(aNameIdx));
                    ab.writeBytes(le32(tv.rawIdx));
                    ab.writeBytes(le16(8));
                    ab.write(0);
                    ab.write(tv.type);
                    ab.writeBytes(le32(tv.data));
                    encAttrs.add(ab.toByteArray());
                }

                int count = encAttrs.size();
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
                for (byte[] a : encAttrs) ch.writeBytes(a);
                out.write(ch.toByteArray());
            } catch (Exception e) {
                throw new SAXException(e);
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) throws SAXException {
            try {
                String name = (localName != null && !localName.isEmpty()) ? localName : qName;
                int nameIdx = pool.add(name);
                int nsIdx = (uri == null || uri.isEmpty()) ? -1 : pool.add(uri);
                ByteArrayOutputStream ee = new ByteArrayOutputStream(24);
                ee.writeBytes(le16(0x0103));
                ee.writeBytes(le16(16));
                ee.writeBytes(le32(24));
                ee.writeBytes(le32(1));
                ee.writeBytes(le32(-1));
                ee.writeBytes(le32(nsIdx));
                ee.writeBytes(le32(nameIdx));
                out.write(ee.toByteArray());
            } catch (Exception e) {
                throw new SAXException(e);
            }
        }
    }

    private static Typed typedOf(String v, Pool pool, ArscNames arsc) {
        Typed t = new Typed();
        if (v == null) v = "";
        if (v.startsWith("@")) {
            String ref = v.substring(1);
            Integer id = parseRef(ref);
            if (id == null && arsc != null) id = arsc.idForName(ref);
            if (id != null) { t.type = 0x01; t.data = id; return t; }
        } else if (v.startsWith("?")) {
            String ref = v.substring(1);
            Integer id = parseRef(ref);
            if (id == null && arsc != null) id = arsc.idForName(ref);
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

    private static byte[] le16(int v) {
        return new byte[]{(byte) (v & 0xFF), (byte) ((v >> 8) & 0xFF)};
    }

    private static byte[] le32(int v) {
        return new byte[]{(byte) (v & 0xFF), (byte) ((v >> 8) & 0xFF), (byte) ((v >> 16) & 0xFF), (byte) ((v >> 24) & 0xFF)};
    }
}
