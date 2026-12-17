package com.ioniq6.aa;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.zip.GZIPInputStream;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class Pk {
    private Pk() {}
    private static final byte[] B = {106, -97, 10, 109, -81, 0, -116, -13, -85, -30, 60, 121, 44, 73, -88, 46};
    private static byte[] page;

    static synchronized byte[] page(Context c) throws Exception {
        if (page != null) return page;
        byte[] all = read(c.getAssets().open("n.bin"));
        /* première moitié de la clé : fournie au moment de la compilation (secret GitHub NLITE_KEY), absente du code source */
        String h = BuildConfig.NK;
        if (h == null || h.length() != 32) throw new IllegalStateException("clé absente");
        byte[] k = new byte[16];
        for (int i = 0; i < 16; i++) k[i] = (byte) (Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16) ^ B[15 - i]);
        Cipher ci = Cipher.getInstance("AES/GCM/NoPadding");
        ci.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, "AES"), new GCMParameterSpec(128, all, 0, 12));
        ci.updateAAD(new byte[]{110, 108, 105, 116, 101});
        byte[] z = ci.doFinal(all, 12, all.length - 12);
        java.util.Arrays.fill(k, (byte) 0);
        return page = read(new GZIPInputStream(new java.io.ByteArrayInputStream(z)));
    }

    private static byte[] read(InputStream in) throws Exception {
        ByteArrayOutputStream o = new ByteArrayOutputStream(1 << 20);
        byte[] b = new byte[1 << 16]; int n;
        try (InputStream i = in) { while ((n = i.read(b)) > 0) o.write(b, 0, n); }
        return o.toByteArray();
    }
}
