package com.santi.webaapk;

import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;

/** Ejecuta en la PC el mismo generador que usa el teléfono. */
public class GenerateTest {
    public static void main(String[] args) throws Exception {
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(new FileInputStream("keystore/webaapk.keystore"), "android".toCharArray());
        Map<String, String> m = new HashMap<String, String>();
        m.put("com.webapk.template", "com.webapk.a0123456789abcdef");
        m.put("__CAPTURE_AUTHORITY__", "com.webapk.a0123456789abcdef.capture");
        m.put("__APP_NAME__", args[1]);
        Map<String, byte[]> f = new HashMap<String, byte[]>();
        f.put("assets/config.json",
                "{\"url\":\"https://example.com/\",\"camera\":true}".getBytes("UTF-8"));
        // Archivo grande para probar la firma con varios bloques de 1 MB.
        byte[] big = new byte[3000000];
        new java.util.Random(1).nextBytes(big);
        if (args.length > 2) f.put("assets/big.bin", big);
        f.put("res/mipmap-xxxhdpi-v4/ic_launcher.png",
                Files.readAllBytes(Paths.get("app/res/mipmap-xxxhdpi/ic_launcher.png")));
        Files.write(Paths.get(args[0]), ApkBuilder.build(
                Files.readAllBytes(Paths.get("build/template.apk")), m, f,
                (PrivateKey) ks.getKey("app", "android".toCharArray()),
                (X509Certificate) ks.getCertificate("app")));
    }
}
