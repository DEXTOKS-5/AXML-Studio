package com.dextoks.axmlstudio;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** Android framework attribute name -> resource id map (from assets/android_attrs.txt). */
public final class AttrIds {

    private static Map<String, Integer> map;

    private AttrIds() {}

    public static synchronized void init(Context ctx) {
        if (map != null) return;
        Map<String, Integer> m = new HashMap<>();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(ctx.getAssets().open("android_attrs.txt"), "UTF-8"))) {
            String line;
            while ((line = br.readLine()) != null) {
                int e = line.indexOf('=');
                if (e > 0) {
                    try {
                        m.put(line.substring(0, e), Integer.parseInt(line.substring(e + 1)));
                    } catch (Exception ignored) {}
                }
            }
        } catch (Exception ignored) {}
        map = m;
    }

    public static Integer get(String name) {
        return map == null ? null : map.get(name);
    }

    public static Map<String, Integer> all() {
        return map == null ? Collections.<String, Integer>emptyMap() : map;
    }
}
