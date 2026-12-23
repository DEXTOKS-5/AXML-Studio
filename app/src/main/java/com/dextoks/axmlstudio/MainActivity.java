package com.dextoks.axmlstudio;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class MainActivity extends Activity {

    private static final int REQ_OPEN = 1;
    private static final int REQ_SAVE_TEXT = 2;
    private static final int REQ_SAVE_BIN = 3;

    private EditText editor;
    private TextView status;

    private String pendingText;
    private byte[] pendingBin;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        AttrIds.init(this);

        editor = findViewById(R.id.editor);
        status = findViewById(R.id.status);
        Button btnOpen = findViewById(R.id.btnOpen);
        Button btnSaveText = findViewById(R.id.btnSaveText);
        Button btnCompile = findViewById(R.id.btnCompile);
        Button btnCopy = findViewById(R.id.btnCopy);

        btnOpen.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_OPEN);
        });

        btnSaveText.setOnClickListener(v -> {
            String text = editor.getText().toString();
            if (text.trim().isEmpty()) { setStatus("Editor khaali hai", true); return; }
            pendingText = text;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("text/xml");
            i.putExtra(Intent.EXTRA_TITLE, "AndroidManifest.xml");
            startActivityForResult(i, REQ_SAVE_TEXT);
        });

        btnCompile.setOnClickListener(v -> {
            String text = editor.getText().toString();
            if (text.trim().isEmpty()) { setStatus("Editor khaali hai", true); return; }
            try {
                byte[] out = AxmlEncoder.encode(text, this);
                pendingBin = out;
                setStatus("Compiled AXML: " + out.length + " bytes — save location chuno…", false);
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/octet-stream");
                i.putExtra(Intent.EXTRA_TITLE, "AndroidManifest.xml");
                startActivityForResult(i, REQ_SAVE_BIN);
            } catch (Exception e) {
                setStatus("Compile error: " + e.getMessage(), true);
                Toast.makeText(this, "Compile error: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });

        btnCopy.setOnClickListener(v -> {
            String text = editor.getText().toString();
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("AXML", text));
            }
            setStatus("XML clipboard me copy ho gaya", false);
            Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
        });
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        try {
            if (requestCode == REQ_OPEN) {
                byte[] bytes = readAll(getContentResolver().openInputStream(uri));
                String label = uri.getLastPathSegment();
                if (bytes.length >= 2 && bytes[0] == 'P' && bytes[1] == 'K') {
                    byte[] manifest = extractManifest(bytes);
                    if (manifest == null) { setStatus("APK me AndroidManifest.xml nahi mila", true); return; }
                    bytes = manifest;
                    label = "APK: AndroidManifest.xml";
                }
                if (AxmlDecoder.isAxml(bytes)) {
                    String xml = AxmlDecoder.decode(bytes);
                    editor.setText(xml);
                    setStatus("Decoded binary AXML -> XML  (" + label + ", " + xml.length() + " chars)", false);
                } else {
                    String text = new String(bytes, StandardCharsets.UTF_8);
                    editor.setText(text);
                    setStatus("Loaded text XML  (" + label + ", " + text.length() + " chars)", false);
                }
            } else if (requestCode == REQ_SAVE_TEXT) {
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    os.write(pendingText.getBytes(StandardCharsets.UTF_8));
                }
                setStatus("Text XML saved", false);
                Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
            } else if (requestCode == REQ_SAVE_BIN) {
                try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                    os.write(pendingBin);
                }
                setStatus("Compiled AXML saved (" + pendingBin.length + " bytes)", false);
                Toast.makeText(this, "AXML saved", Toast.LENGTH_SHORT).show();
            }
        } catch (Exception e) {
            setStatus("Error: " + e.getMessage(), true);
            Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private static byte[] extractManifest(byte[] apk) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(apk))) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if ("AndroidManifest.xml".equals(ze.getName())) {
                    return readAll(zis);
                }
            }
        }
        return null;
    }

    private static byte[] readAll(InputStream in) throws Exception {
        if (in == null) throw new Exception("Stream null");
        try (InputStream is = in; ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) {
                bos.write(buf, 0, n);
                if (bos.size() > 64 * 1024 * 1024) throw new Exception("File too large");
            }
            return bos.toByteArray();
        }
    }

    private void setStatus(String msg, boolean error) {
        status.setText(msg);
        status.setTextColor(getColor(error ? R.color.danger : R.color.neon_cyan));
    }
}
