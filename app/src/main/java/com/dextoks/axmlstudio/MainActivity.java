package com.dextoks.axmlstudio;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Button;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {

    private static final int REQ_OPEN = 1;
    private static final int REQ_SAVE_TEXT = 2;
    private static final int REQ_SAVE_BIN = 3;
    private static final int REQ_REPACK = 4;

    private EditText editor;
    private TextView status;
    private Button btnOpen, btnSaveText, btnCompile, btnCopy, btnRepack;
    private Uri openedApkUri;
    private String openedApkName = "app.apk";

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ArscNames arsc;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Handler hlHandler = new Handler(Looper.getMainLooper());
    private final XmlHighlighter.Palette palette = XmlHighlighter.Palette.dark();
    private Runnable hlRunnable;
    private PopupWindow suggestionPopup;
    private char lastInserted = 0;
    private static final String[] SUGGESTIONS = {
            "manifest", "application", "activity", "service", "receiver", "provider",
            "uses-permission", "uses-feature", "intent-filter", "action", "category",
            "meta-data", "resources", "string", "color", "style", "item",
            "LinearLayout", "RelativeLayout", "FrameLayout", "ScrollView",
            "TextView", "Button", "EditText", "ImageView"
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        AttrIds.init(this);
        // syntax highlighting initialized below after views are bound

        editor = findViewById(R.id.editor);
        editor.setTextColor(0xFFE6EDF3);
        hlRunnable = () -> { try { XmlHighlighter.apply(editor, palette); } catch (Exception ignored) {} };
        editor.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                lastInserted = (count == 1) ? s.charAt(start) : 0;
            }
            @Override public void afterTextChanged(Editable s) {
                scheduleHighlight();
                if (lastInserted == '<') { lastInserted = 0; showSuggestions(); }
            }
        });
        status = findViewById(R.id.status);
        btnOpen = findViewById(R.id.btnOpen);
        btnSaveText = findViewById(R.id.btnSaveText);
        btnCompile = findViewById(R.id.btnCompile);
        btnCopy = findViewById(R.id.btnCopy);
        btnRepack = findViewById(R.id.btnRepack);

        btnOpen.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_OPEN);
        });

        btnSaveText.setOnClickListener(v -> {
            String text = editor.getText().toString();
            if (text.trim().isEmpty()) { setStatus("Editor khaali hai", true); return; }
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/xml");
            i.putExtra(Intent.EXTRA_TITLE, "AndroidManifest.xml");
            startActivityForResult(i, REQ_SAVE_TEXT);
        });

        btnCompile.setOnClickListener(v -> {
            if (editor.getText().toString().trim().isEmpty()) {
                setStatus("Editor khaali hai", true);
                return;
            }
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/octet-stream");
            i.putExtra(Intent.EXTRA_TITLE, "AndroidManifest.xml");
            startActivityForResult(i, REQ_SAVE_BIN);
        });

        btnCopy.setOnClickListener(v -> {
            String text = editor.getText().toString();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("AXML", text));
            setStatus("XML clipboard me copy ho gaya", false);
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        });

        btnRepack.setOnClickListener(v -> {
            if (openedApkUri == null) { setStatus("Pehle koi APK kholo", true); return; }
            if (editor.getText().toString().trim().isEmpty()) { setStatus("Editor khaali hai", true); return; }
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/vnd.android.package-archive");
            String outName = openedApkName.endsWith(".apk")
                    ? openedApkName.substring(0, openedApkName.length() - 4) + "-mod.apk"
                    : openedApkName + "-mod.apk";
            i.putExtra(Intent.EXTRA_TITLE, outName);
            startActivityForResult(i, REQ_REPACK);
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        final String text = editor.getText().toString();

        if (requestCode == REQ_OPEN) {
            setBusy(true, "Loading…", false);
            worker.execute(() -> {
                try {
                    byte[] bytes = readAll(getContentResolver().openInputStream(uri));
                    String label = uri.getLastPathSegment();
                    if (bytes.length >= 2 && bytes[0] == 'P' && bytes[1] == 'K') {
                        byte[] material = extractEntry(bytes, "resources.arsc");
                        arsc = material != null ? ArscNames.parse(material) : null;
                        byte[] manifest = extractEntry(bytes, "AndroidManifest.xml");
                        if (manifest == null) {
                            ui.post(() -> { setBusy(false, "APK me AndroidManifest.xml nahi mila", true); });
                            return;
                        }
                        bytes = manifest;
                        label = "APK: AndroidManifest.xml" + (arsc != null && arsc.size() > 0 ? " [" + arsc.size() + " resources]" : "");
                        openedApkUri = uri;
                        String seg = uri.getLastPathSegment();
                        if (seg != null) {
                            int sl = seg.lastIndexOf('/');
                            if (sl >= 0) seg = seg.substring(sl + 1);
                            openedApkName = seg;
                        }
                    } else {
                        arsc = null;
                        openedApkUri = null;
                    }
                    final String xml;
                    final String msg;
                    if (AxmlDecoder.isAxml(bytes)) {
                        xml = AxmlDecoder.decode(bytes, arsc);
                        msg = "Decoded binary AXML -> XML  (" + label + ", " + xml.length() + " chars)";
                    } else {
                        xml = new String(bytes, StandardCharsets.UTF_8);
                        msg = "Loaded text XML  (" + label + ", " + xml.length() + " chars)";
                    }
                    ui.post(() -> {
                        editor.setText(xml);
                        scheduleHighlight();
                        btnRepack.setVisibility(openedApkUri != null ? Button.VISIBLE : Button.GONE);
                        setBusy(false, msg, false);
                    });
                } catch (Throwable e) {
                    ui.post(() -> setBusy(false, "Open error: " + describe(e), true));
                }
            });
        } else if (requestCode == REQ_SAVE_TEXT) {
            setBusy(true, "Saving XML…", false);
            worker.execute(() -> {
                try {
                    try (OutputStream os = new BufferedOutputStream(getContentResolver().openOutputStream(uri))) {
                        os.write(text.getBytes(StandardCharsets.UTF_8));
                    }
                    ui.post(() -> {
                        setBusy(false, "Text XML saved", false);
                        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
                    });
                } catch (Throwable e) {
                    ui.post(() -> setBusy(false, "Save error: " + describe(e), true));
                }
            });
        } else if (requestCode == REQ_SAVE_BIN) {
            setBusy(true, "Compiling AXML…", false);
            worker.execute(() -> {
                try {
                    try (OutputStream os = new BufferedOutputStream(getContentResolver().openOutputStream(uri))) {
                        AxmlEncoder.encodeToStream(text, this, os, arsc);
                    }
                    ui.post(() -> {
                        setBusy(false, "Compiled AXML saved", false);
                        Toast.makeText(this, "AXML saved", Toast.LENGTH_SHORT).show();
                    });
                } catch (Throwable e) {
                    ui.post(() -> setBusy(false, "Compile error: " + describe(e), true));
                }
            });
        } else if (requestCode == REQ_REPACK) {
            setBusy(true, "Repacking + signing APK…", false);
            worker.execute(() -> {
                try {
                    ByteArrayOutputStream mb = new ByteArrayOutputStream();
                    AxmlEncoder.encodeToStream(text, this, mb, arsc);
                    byte[] manifest = mb.toByteArray();
                    try (OutputStream os = new BufferedOutputStream(getContentResolver().openOutputStream(uri))) {
                        ApkRepackager.repackAndSign(this, openedApkUri, manifest, os);
                    }
                    ui.post(() -> {
                        setBusy(false, "Repacked APK signed & saved", false);
                        Toast.makeText(this, "Signed APK saved", Toast.LENGTH_SHORT).show();
                    });
                } catch (Throwable e) {
                    ui.post(() -> setBusy(false, "Repack error: " + describe(e), true));
                }
            });
        }
    }

    private static byte[] extractEntry(byte[] apk, String name) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new ByteArrayInputStream(apk)))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (name.equals(ze.getName())) return readAll(zis);
            }
        }
        return null;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        if (in == null) throw new Exception("Stream null");
        try (InputStream is = new BufferedInputStream(in, 65536); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static String describe(Throwable e) {
        String m = e.getMessage();
        return m == null ? e.getClass().getSimpleName() : m;
    }

    private void setBusy(boolean busy, String msg, boolean error) {
        btnOpen.setEnabled(!busy);
        btnSaveText.setEnabled(!busy);
        btnCompile.setEnabled(!busy);
        btnCopy.setEnabled(!busy);
        btnRepack.setEnabled(!busy);
        setStatus(msg, error);
    }

    private void showSuggestions() {
        try {
            final List<String> items = Arrays.asList(SUGGESTIONS);
            ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, items);
            ListView lv = new ListView(this);
            lv.setBackgroundColor(0xFF111827);
            lv.setAdapter(adapter);
            float d = getResources().getDisplayMetrics().density;
            int height = (int) (Math.min(items.size(), 7) * 42 * d);
            PopupWindow pw = new PopupWindow(lv, (int) (210 * d), height, true);
            pw.setOutsideTouchable(true);
            pw.setBackgroundDrawable(new ColorDrawable(0xFF111827));
            lv.setOnItemClickListener((parent, view, pos, id) -> {
                pw.dismiss();
                insertSuggestion(SUGGESTIONS[pos]);
            });
            suggestionPopup = pw;
            pw.showAsDropDown(editor, (int) (8 * d), 0);
        } catch (Exception ignored) {}
    }

    private void insertSuggestion(String tag) {
        int pos = editor.getSelectionStart();
        if (pos < 0) pos = 0;
        Editable e = editor.getText();
        e.insert(pos, tag + " ");
        editor.setSelection(pos + tag.length() + 1);
    }

    private void scheduleHighlight() {
        if (hlRunnable == null) return;
        hlHandler.removeCallbacks(hlRunnable);
        hlHandler.postDelayed(hlRunnable, 110);
    }

    private void setStatus(String msg, boolean error) {
        status.setText(msg);
        status.setTextColor(getColor(error ? R.color.danger : R.color.neon_cyan));
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (suggestionPopup != null && suggestionPopup.isShowing()) suggestionPopup.dismiss();
    }

    @Override
    protected void onDestroy() {
        worker.shutdownNow();
        super.onDestroy();
    }
}
