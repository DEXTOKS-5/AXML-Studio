package com.dextoks.axmlstudio;

import android.text.Editable;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.widget.EditText;

import java.util.List;

/** Applies XML syntax colors (spans) computed by XmlLexer. */
public final class XmlHighlighter {

    public static final class Palette {
        public int tag;
        public int attrName;
        public int attrValue;
        public int string;
        public int number;
        public int comment;
        public int text;

        public static Palette dark() {
            Palette p = new Palette();
            p.tag = 0xFFFFB86C;       // orange / yellow
            p.attrName = 0xFFC792EA;  // purple
            p.attrValue = 0xFFA5D6A7; // green
            p.string = 0xFF7FE3FF;    // cyan
            p.number = 0xFF79B8FF;    // blue
            p.comment = 0xFF6B7280;   // gray
            p.text = 0xFFE6EDF3;
            return p;
        }

        public static Palette light() {
            Palette p = new Palette();
            p.tag = 0xFFC2410C;
            p.attrName = 0xFF7C3AED;
            p.attrValue = 0xFF047857;
            p.string = 0xFF0369A1;
            p.number = 0xFF1D4ED8;
            p.comment = 0xFF6B7280;
            p.text = 0xFF111827;
            return p;
        }

        public int colorForType(int type) {
            switch (type) {
                case XmlLexer.TAG: return tag;
                case XmlLexer.ATTR_NAME: return attrName;
                case XmlLexer.ATTR_VALUE: return attrValue;
                case XmlLexer.STRING: return string;
                case XmlLexer.NUMBER: return number;
                case XmlLexer.COMMENT: return comment;
                case XmlLexer.ENTITY: return string;
                default: return text;
            }
        }
    }

    public static final class SyntaxSpan extends ForegroundColorSpan {
        public SyntaxSpan(int color) {
            super(color);
        }
    }

    private static final int MAX_HIGHLIGHT_CHARS = 300_000;

    private XmlHighlighter() {}

    public static void apply(EditText editor, Palette palette) {
        Editable e = editor.getText();
        if (e == null) return;
        SyntaxSpan[] old = e.getSpans(0, e.length(), SyntaxSpan.class);
        for (SyntaxSpan s : old) e.removeSpan(s);
        if (e.length() == 0 || e.length() > MAX_HIGHLIGHT_CHARS) return;

        List<XmlLexer.Token> toks = XmlLexer.tokenize(e);
        for (XmlLexer.Token t : toks) {
            int color = palette.colorForType(t.type);
            if (color == palette.text) continue;
            if (t.end > e.length()) continue;
            e.setSpan(new SyntaxSpan(color), t.start, t.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
    }
}
