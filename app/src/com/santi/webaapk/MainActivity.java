package com.santi.webaapk;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;

import javax.security.auth.x500.X500Principal;

/** La interfaz (Material UI) vive en assets/ui; esta clase genera y guarda los APK. */
public class MainActivity extends Activity {
    private static final int SAVE_APK = 1;
    private static final int PICK_PHOTO = 2;
    private static final String KEY_ALIAS = "firma_apk";
    private static final String APK_MIME = "application/vnd.android.package-archive";

    private WebView web;
    private String pendingName;
    private String pendingUrl;
    private String pendingPhoto = ""; // PNG en base64; vacío = usar el logo del sitio
    private String pendingConfig = "{}";
    private ValueCallback<Uri[]> photoCallback;
    private String userAgent;
    private String updateRepo = "";
    private volatile String updateUrl;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            pendingName = state.getString("name");
            pendingUrl = state.getString("url");
            pendingPhoto = state.getString("photo", "");
            pendingConfig = state.getString("config", "{}");
        }
        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        userAgent = s.getUserAgentString();
        updateRepo = readUpdateRepo();
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return true; // la interfaz nunca navega fuera de sí misma
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (photoCallback != null) photoCallback.onReceiveValue(null);
                photoCallback = callback;
                try {
                    startActivityForResult(params.createIntent(), PICK_PHOTO);
                } catch (Exception e) {
                    photoCallback = null;
                    report("error", "No se encontró una app para elegir fotos.");
                    return false;
                }
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "Android");
        setContentView(web);
        web.loadUrl("file:///android_asset/ui/index.html");
    }

    private class Bridge {
        @JavascriptInterface
        public String getInfo() {
            try {
                return new JSONObject()
                        .put("version", getPackageManager().getPackageInfo(getPackageName(), 0).versionName)
                        .put("updates", !updateRepo.isEmpty())
                        .toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void checkUpdate() {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    findUpdate();
                }
            }).start();
        }

        /** Abre en el navegador el APK de la versión nueva. */
        @JavascriptInterface
        public void downloadUpdate() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (updateUrl == null) return;
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(updateUrl)));
                    } catch (Exception e) {
                        report("error", "No se encontró un navegador para descargar.");
                    }
                }
            });
        }

        @JavascriptInterface
        public void generate(final String name, final String url, final String photo,
                             final String config) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    chooseDestination(name.trim(), url.trim(), photo, config);
                }
            });
        }
    }

    private void chooseDestination(String name, String url, String photo, String config) {
        Uri parsed = Uri.parse(url);
        boolean web = "https".equals(parsed.getScheme()) || "http".equals(parsed.getScheme());
        if (name.isEmpty() || name.length() > 40 || !web
                || parsed.getHost() == null || parsed.getHost().isEmpty()) {
            report("error", "Revisá el nombre y el link.");
            return;
        }
        try {
            JSONObject options = new JSONObject(config);
            String mode = options.optString("barColorMode", "auto");
            String color = options.optString("barColor", "#ffffff");
            if (!mode.equals("auto") && !mode.equals("custom")) mode = "auto";
            if (!color.matches("#[0-9a-fA-F]{6}")) color = "#ffffff";
            pendingConfig = new JSONObject()
                    .put("camera", options.optBoolean("camera", false))
                    .put("microphone", options.optBoolean("microphone", false))
                    .put("location", options.optBoolean("location", false))
                    .put("barColorMode", mode)
                    .put("barColor", color)
                    .toString();
        } catch (Exception e) {
            report("error", "No se pudieron leer las opciones elegidas.");
            return;
        }
        pendingName = name;
        pendingUrl = url;
        pendingPhoto = photo;
        String file = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_") + ".apk";
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(APK_MIME);
        i.putExtra(Intent.EXTRA_TITLE, file);
        try {
            startActivityForResult(i, SAVE_APK);
        } catch (Exception e) {
            report("error", "No se encontró un gestor de archivos en este dispositivo.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == PICK_PHOTO) {
            if (photoCallback != null) {
                photoCallback.onReceiveValue(
                        WebChromeClient.FileChooserParams.parseResult(result, data));
                photoCallback = null;
            }
            return;
        }
        if (request != SAVE_APK) return;
        if (result != RESULT_OK || data == null || data.getData() == null || pendingName == null) {
            report("cancelled", "");
            return;
        }
        final Uri target = data.getData();
        final String name = pendingName;
        final String url = pendingUrl;
        final String photo = pendingPhoto;
        final String config = pendingConfig;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Bitmap logo = photo.isEmpty() ? siteLogo(url) : photoLogo(photo);
                    byte[] apk = createApk(name, url, logo, config);
                    OutputStream out = getContentResolver().openOutputStream(target, "w");
                    try {
                        out.write(apk);
                    } finally {
                        out.close();
                    }
                    send("onApkResult", new JSONObject()
                            .put("status", "success")
                            .put("message", displayName(target, name + ".apk"))
                            .put("logo", logo != null));
                } catch (Throwable e) {
                    try {
                        DocumentsContract.deleteDocument(getContentResolver(), target);
                    } catch (Throwable ignored) {
                        // Algunos proveedores no permiten borrar.
                    }
                    String detail = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                    report("error", "No se pudo generar el APK: " + detail);
                }
            }
        }).start();
    }

    private byte[] createApk(String name, String url, Bitmap logo, String options) throws Exception {
        // El identificador depende del link: regenerar el mismo sitio actualiza la app instalada.
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(url.getBytes("UTF-8"));
        StringBuilder id = new StringBuilder("com.webapk.a");
        for (int i = 0; i < 8; i++) id.append(String.format("%02x", hash[i] & 0xff));

        Map<String, String> manifest = new HashMap<String, String>();
        manifest.put("com.webapk.template", id.toString());
        manifest.put("__APP_NAME__", name);
        manifest.put("__CAPTURE_AUTHORITY__", id.toString() + ".capture");

        Map<String, byte[]> files = new HashMap<String, byte[]>();
        JSONObject config = new JSONObject(options).put("name", name).put("url", url);
        files.put("assets/config.json", config.toString().getBytes("UTF-8"));
        files.put("res/mipmap-xxxhdpi-v4/ic_launcher.png", logo != null ? png(logo) : png(letterIcon(name, hash)));

        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        if (!store.containsAlias(KEY_ALIAS)) createKey();
        PrivateKey key = (PrivateKey) store.getKey(KEY_ALIAS, null);
        X509Certificate cert = (X509Certificate) store.getCertificate(KEY_ALIAS);

        InputStream in = getAssets().open("template.apk");
        ByteArrayOutputStream template = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) template.write(buf, 0, n);
        in.close();
        return ApkBuilder.build(template.toByteArray(), manifest, files, key, cert);
    }

    private void createKey() throws Exception {
        long now = System.currentTimeMillis();
        KeyPairGenerator generator =
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
        generator.initialize(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(new X500Principal("CN=Web a APK"))
                .setCertificateNotBefore(new Date(now - 86400000L))
                .setCertificateNotAfter(new Date(now + 40L * 365 * 86400000L))
                .build());
        generator.generateKeyPair();
    }

    /** La foto elegida, ya recortada a 192 px por la interfaz. */
    private static Bitmap photoLogo(String base64) throws Exception {
        byte[] data = Base64.decode(base64, Base64.DEFAULT);
        Bitmap bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (bitmap == null) throw new Exception("No se pudo leer la foto elegida");
        return bitmap;
    }

    /** El logo del sitio centrado en un ícono de 192 px, o null si no se encuentra. */
    private Bitmap siteLogo(String url) {
        try {
            byte[] data = new SiteIcon(userAgent).find(url, new SiteIcon.Measurer() {
                @Override
                public int measure(byte[] image) {
                    BitmapFactory.Options o = bounds(image);
                    if (o.outWidth > 4096 || o.outHeight > 4096) return 0;
                    return Math.max(0, Math.min(o.outWidth, o.outHeight));
                }
            });
            if (data == null) return null;
            BitmapFactory.Options o = bounds(data);
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / (sample * 2) >= 192) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap source = BitmapFactory.decodeByteArray(data, 0, data.length, o);
            if (source == null) return null;
            float scale = 192f / Math.max(source.getWidth(), source.getHeight());
            float w = source.getWidth() * scale;
            float h = source.getHeight() * scale;
            Bitmap result = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
            new Canvas(result).drawBitmap(source, null,
                    new RectF((192 - w) / 2, (192 - h) / 2, (192 + w) / 2, (192 + h) / 2),
                    new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG));
            return result;
        } catch (Throwable e) {
            return null; // el logo nunca impide generar el APK
        }
    }

    private static BitmapFactory.Options bounds(byte[] image) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(image, 0, image.length, o);
        return o;
    }

    private static byte[] png(Bitmap bitmap) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }

    /** Respaldo: la inicial del nombre sobre un círculo de color. */
    private Bitmap letterIcon(String name, byte[] hash) {
        int[] colors = {0xff6750a4, 0xff1565c0, 0xff00796b, 0xff2e7d32,
                0xffc62828, 0xffad1457, 0xffe65100, 0xff455a64};
        Bitmap bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(colors[(hash[8] & 0xff) % colors.length]);
        canvas.drawCircle(96, 96, 92, paint);
        paint.setColor(0xffffffff);
        paint.setTextSize(104);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        String letter = name.substring(0, name.offsetByCodePoints(0, 1)).toUpperCase();
        canvas.drawText(letter, 96, 96 - (paint.ascent() + paint.descent()) / 2, paint);
        return bitmap;
    }

    private String displayName(Uri uri, String fallback) {
        try {
            Cursor c = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            try {
                if (c != null && c.moveToFirst()) return c.getString(0);
            } finally {
                if (c != null) c.close();
            }
        } catch (Exception ignored) {
            // Se usa el nombre sugerido.
        }
        return fallback;
    }

    private void report(String status, String message) {
        try {
            send("onApkResult", new JSONObject().put("status", status).put("message", message));
        } catch (JSONException ignored) {
            // No puede ocurrir con valores de texto.
        }
    }

    private void send(final String callback, final JSONObject data) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                web.evaluateJavascript(
                        "window." + callback + " && window." + callback + "(" + data + ")", null);
            }
        });
    }

    // ---------- Actualizaciones ----------

    /** El workflow de GitHub guarda aquí el repositorio donde publica las versiones. */
    private String readUpdateRepo() {
        try {
            return new JSONObject(readText(getAssets().open("update.json"))).optString("repo");
        } catch (Exception e) {
            return "";
        }
    }

    private void findUpdate() {
        try {
            JSONObject result = new JSONObject();
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(
                        "https://api.github.com/repos/" + updateRepo + "/releases/latest").openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                c.setRequestProperty("Accept", "application/vnd.github+json");
                c.setRequestProperty("User-Agent", "WebAApk");
                int status = c.getResponseCode();
                if (status == 404) {
                    throw new Exception("No hay versiones publicadas o el repositorio es privado.");
                }
                if (status != 200) throw new Exception("GitHub respondió con el error " + status + ".");
                JSONObject release = new JSONObject(readText(c.getInputStream()));
                int latest = Integer.parseInt(release.getString("tag_name").replaceFirst("^v", ""));
                int installed = getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
                if (latest <= installed) {
                    result.put("status", "current");
                } else {
                    String download = null;
                    JSONArray assets = release.getJSONArray("assets");
                    for (int i = 0; i < assets.length(); i++) {
                        String link = assets.getJSONObject(i).getString("browser_download_url");
                        if (link.startsWith("https://github.com/") && link.endsWith(".apk")) download = link;
                    }
                    if (download == null) throw new Exception("La versión nueva no incluye un APK.");
                    updateUrl = download;
                    result.put("status", "available").put("name", release.optString("name"));
                }
            } catch (java.io.IOException e) {
                result.put("status", "error").put("message", "Revisá tu conexión a internet.");
            } catch (Exception e) {
                result.put("status", "error").put("message", e.getMessage());
            }
            send("onUpdateResult", result);
        } catch (JSONException ignored) {
            // No puede ocurrir con valores de texto.
        }
    }

    private static String readText(InputStream in) throws java.io.IOException {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("name", pendingName);
        state.putString("url", pendingUrl);
        state.putString("photo", pendingPhoto);
        state.putString("config", pendingConfig);
    }
}
