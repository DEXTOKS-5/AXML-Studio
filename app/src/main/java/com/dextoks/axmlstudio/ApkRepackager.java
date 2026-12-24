package com.dextoks.axmlstudio;

import android.content.Context;
import android.net.Uri;

import com.android.apksig.ApkSigner;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Replaces AndroidManifest.xml inside an APK and signs the result (v1 + v2). */
public final class ApkRepackager {

    private static final String KS_ASSET = "dextoks_signing.p12";
    private static final char[] KS_PASS = "dextoks123".toCharArray();
    private static final String KS_ALIAS = "dextoks";

    private ApkRepackager() {}

    public static void repackAndSign(Context ctx, Uri apkUri, byte[] newManifest, OutputStream finalOut) throws Exception {
        File cache = ctx.getCacheDir();
        File orig = new File(cache, "axml_orig.apk");
        File unsigned = new File(cache, "axml_unsigned.apk");
        File signed = new File(cache, "axml_signed.apk");
        try {
            // 1) copy original APK to cache
            try (InputStream in = ctx.getContentResolver().openInputStream(apkUri);
                 OutputStream os = new BufferedOutputStream(new FileOutputStream(orig), 65536)) {
                copy(in, os);
            }

            // 2) rewrite zip: replace manifest, drop old signatures
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(orig), 65536));
                 ZipOutputStream zos = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(unsigned), 65536))) {
                byte[] buf = new byte[65536];
                ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    String name = ze.getName();
                    if (ze.isDirectory()) continue;
                    if ("AndroidManifest.xml".equals(name)) continue;
                    if (name.startsWith("META-INF/")) {
                        String upper = name.toUpperCase();
                        if (upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA")
                                || upper.endsWith(".EC") || upper.endsWith("MANIFEST.MF")
                                || upper.startsWith("META-INF/") && upper.contains("CERT.")) {
                            continue;
                        }
                    }
                    zos.putNextEntry(new ZipEntry(name));
                    int n;
                    while ((n = zis.read(buf)) > 0) zos.write(buf, 0, n);
                    zos.closeEntry();
                }
                zos.putNextEntry(new ZipEntry("AndroidManifest.xml"));
                zos.write(newManifest);
                zos.closeEntry();
            }

            // 3) sign with bundled test key
            KeyStore ks = KeyStore.getInstance("PKCS12");
            try (InputStream kin = ctx.getAssets().open(KS_ASSET)) {
                ks.load(kin, KS_PASS);
            }
            PrivateKey pk = (PrivateKey) ks.getKey(KS_ALIAS, KS_PASS);
            Certificate[] chain = ks.getCertificateChain(KS_ALIAS);
            List<X509Certificate> certs = new ArrayList<>();
            for (Certificate c : chain) certs.add((X509Certificate) c);
            ApkSigner.SignerConfig signerConfig =
                    new ApkSigner.SignerConfig.Builder("DexToks", pk, certs).build();
            ApkSigner signer = new ApkSigner.Builder(Collections.singletonList(signerConfig))
                    .setInputApk(unsigned)
                    .setOutputApk(signed)
                    .setV1SigningEnabled(true)
                    .setV2SigningEnabled(true)
                    .setV3SigningEnabled(true)
                    .build();
            signer.sign();

            // 4) stream signed APK to the user chosen output
            try (InputStream in = new BufferedInputStream(new FileInputStream(signed), 65536)) {
                copy(in, finalOut);
            }
            finalOut.flush();
        } finally {
            //noinspection ResultOfMethodCallIgnored
            orig.delete();
            //noinspection ResultOfMethodCallIgnored
            unsigned.delete();
            //noinspection ResultOfMethodCallIgnored
            signed.delete();
        }
    }

    private static void copy(InputStream in, OutputStream out) throws Exception {
        if (in == null) throw new Exception("Input stream null");
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
    }
}
