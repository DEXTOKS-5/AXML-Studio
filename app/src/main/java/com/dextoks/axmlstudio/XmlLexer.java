package com.dextoks.axmlstudio;

import java.util.ArrayList;
import java.util.List;

/** Lightweight state-machine XML lexer used as the basis of syntax highlighting. */
public final class XmlLexer {

    public static final int TAG = 0;
    public static final int ATTR_NAME = 1;
    public static final int ATTR_VALUE = 2;
    public static final int STRING = 3;
    public static final int NUMBER = 4;
    public static final int COMMENT = 5;
    public static final int TEXT = 6;
    public static final int ENTITY = 7;

    public static final class Token {
        public final int type;
        public final int start;
        public final int end;

        Token(int type, int start, int end) {
            this.type = type;
            this.start = start;
            this.end = end;
        }
    }

    private XmlLexer() {}

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == ':' || c == '-' || c == '.';
    }

    private static void add(List<Token> out, int type, int start, int end) {
        if (end > start) out.add(new Token(type, start, end));
    }

    public static List<Token> tokenize(CharSequence s) {
        List<Token> out = new ArrayList<>();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '<') {
                if (startsWith(s, i, "<!--")) {
                    int e = indexOf(s, "-->", i + 4);
                    e = (e < 0) ? n : e + 3;
                    add(out, COMMENT, i, e);
                    i = e;
                    continue;
                }
                if (startsWith(s, i, "<![CDATA[")) {
                    int e = indexOf(s, "]]>", i + 9);
                    e = (e < 0) ? n : e + 3;
                    add(out, COMMENT, i, e);
                    i = e;
                    continue;
                }
                if (startsWith(s, i, "<?")) {
                    int e = indexOf(s, "?>", i + 2);
                    e = (e < 0) ? n : e + 2;
                    add(out, TAG, i, e);
                    i = e;
                    continue;
                }
                if (startsWith(s, i, "<!")) {
                    int e = indexOf(s, ">", i + 2);
                    e = (e < 0) ? n : e + 1;
                    add(out, TAG, i, e);
                    i = e;
                    continue;
                }

                // start of a normal tag
                int j = i + 1;
                if (j < n && s.charAt(j) == '/') j++;
                int nameStart = j;
                while (j < n && isNameChar(s.charAt(j))) j++;
                add(out, TAG, i, Math.max(i + 1, nameStart));
                if (j > nameStart) add(out, TAG, nameStart, j);
                i = j;

                while (i < n) {
                    char ch = s.charAt(i);
                    if (ch == '>') {
                        add(out, TAG, i, i + 1);
                        i++;
                        break;
                    }
                    if (ch == '/') {
                        add(out, TAG, i, i + 1);
                        i++;
                        if (i < n && s.charAt(i) == '>') {
                            add(out, TAG, i, i + 1);
                            i++;
                        }
                        break;
                    }
                    if (Character.isWhitespace(ch)) {
                        i++;
                        continue;
                    }
                    if (isNameChar(ch)) {
                        int st = i;
                        while (i < n && isNameChar(s.charAt(i))) i++;
                        add(out, ATTR_NAME, st, i);
                        int k = i;
                        while (k < n && Character.isWhitespace(s.charAt(k))) k++;
                        if (k < n && s.charAt(k) == '=') {
                            i = k + 1;
                            while (i < n && Character.isWhitespace(s.charAt(i))) i++;
                            if (i < n && (s.charAt(i) == '"' || s.charAt(i) == '\'')) {
                                char q = s.charAt(i);
                                int vs = i;
                                i++;
                                while (i < n && s.charAt(i) != q) i++;
                                if (i < n) i++;
                                add(out, ATTR_VALUE, vs, i);
                            } else {
                                int vs = i;
                                while (i < n && !Character.isWhitespace(s.charAt(i))
                                        && s.charAt(i) != '>' && s.charAt(i) != '/') i++;
                                add(out, ATTR_VALUE, vs, i);
                            }
                        }
                    } else {
                        add(out, TAG, i, i + 1);
                        i++;
                    }
                }
                continue;
            }
            if (c == '&') {
                int e = indexOf(s, ";", i + 1);
                if (e > i && e - i < 12) {
                    add(out, ENTITY, i, e + 1);
                    i = e + 1;
                    continue;
                }
            }
            if (Character.isDigit(c) || (c == '-' && i + 1 < n && Character.isDigit(s.charAt(i + 1)))) {
                int st = i;
                i++;
                while (i < n && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) i++;
                add(out, NUMBER, st, i);
                continue;
            }
            int st = i;
            while (i < n && s.charAt(i) != '<' && s.charAt(i) != '&'
                    && !Character.isDigit(s.charAt(i))) i++;
            if (i > st) add(out, TEXT, st, i);
            else i++;
        }
        return out;
    }

    private static boolean startsWith(CharSequence s, int off, String p) {
        int n = s.length();
        if (off + p.length() > n) return false;
        for (int i = 0; i < p.length(); i++) {
            if (s.charAt(off + i) != p.charAt(i)) return false;
        }
        return true;
    }

    private static int indexOf(CharSequence s, String sub, int from) {
        int n = s.length();
        int m = sub.length();
        for (int i = from; i + m <= n; i++) {
            boolean ok = true;
            for (int j = 0; j < m; j++) {
                if (s.charAt(i + j) != sub.charAt(j)) { ok = false; break; }
            }
            if (ok) return i;
        }
        return -1;
    }
}
