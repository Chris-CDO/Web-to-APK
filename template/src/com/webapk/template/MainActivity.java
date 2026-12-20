package com.webapk.template;

import android.app.Activity;
import android.app.AlertDialog;
import android.Manifest;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.ClipData;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.DownloadListener;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/** Muestra una sola aplicación web a pantalla completa. */
public class MainActivity extends Activity {
    private static final int PICK_FILE = 1;
    private static final int REQUEST_MEDIA_PERMISSIONS = 2;
    private static final int REQUEST_LOCATION_PERMISSION = 3;
    private static final int REQUEST_FILE_CAMERA_PERMISSION = 4;
    private static final int CAMERA_URI_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

    private FrameLayout root;
    private WebView web;
    private ProgressBar progress;
    private LinearLayout errorView;
    private View fullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private ValueCallback<Uri[]> fileCallback;
    private Uri pendingCameraUri;
    private Intent pendingFileIntent;
    private String startUrl = "about:blank";
    private String failedUrl;
    private boolean allowCamera;
    private boolean allowMicrophone;
    private boolean allowLocation;
    private boolean autoBarColor = true;
    private boolean colorCopyPending;
    private int barColor = Color.WHITE;
    private PermissionRequest pendingMediaRequest;
    private List<String> pendingMediaResources;
    private GeolocationPermissions.Callback pendingLocationCallback;
    private String pendingLocationOrigin;
    private final Handler colorHandler = new Handler(Looper.getMainLooper());
    private final Runnable sampleColor = new Runnable() {
        @Override
        public void run() {
            if (autoBarColor && web != null) {
                samplePageColor();
                colorHandler.postDelayed(this, 500);
            }
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        readConfig();

        root = new FrameLayout(this);
        web = new WebView(this) {
            @Override
            protected void onScrollChanged(int x, int y, int oldX, int oldY) {
                super.onScrollChanged(x, y, oldX, oldY);
                scheduleColorSample();
            }
        };
        root.addView(web, match());

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        root.addView(progress, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(4), Gravity.TOP));

        errorView = buildErrorView();
        root.addView(errorView, match());
        setContentView(root);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, true);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setAllowFileAccess(false);
        s.setGeolocationEnabled(allowLocation);

        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String ua, String disposition, String mime, long size) {
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    open(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } else {
                    toast("Este tipo de descarga no es compatible");
                }
            }
        });

        if (state == null || web.restoreState(state) == null) {
            web.loadUrl(startUrl);
        }
    }

    private void readConfig() {
        try {
            InputStream in = getAssets().open("config.json");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            in.close();
            JSONObject config = new JSONObject(out.toString("UTF-8"));
            startUrl = config.getString("url");
            allowCamera = config.optBoolean("camera", false);
            allowMicrophone = config.optBoolean("microphone", false);
            allowLocation = config.optBoolean("location", false);
            autoBarColor = !"custom".equals(config.optString("barColorMode", "auto"));
            if (!autoBarColor) {
                try {
                    barColor = Color.parseColor(config.optString("barColor", "#ffffff"));
                } catch (IllegalArgumentException ignored) {
                    barColor = Color.WHITE;
                }
            }
            applyStatusBarColor(barColor);
        } catch (Exception e) {
            toast("No se pudo leer la configuración");
        }
    }

    private class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            String scheme = Uri.parse(url).getScheme();
            if (scheme == null || scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) {
                return false;
            }
            try {
                if (scheme.equalsIgnoreCase("intent")) {
                    Intent i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME);
                    i.addCategory(Intent.CATEGORY_BROWSABLE);
                    i.setComponent(null);
                    i.setSelector(null);
                    String fallback = i.getStringExtra("browser_fallback_url");
                    if (!open(i) && fallback != null
                            && (fallback.startsWith("https://") || fallback.startsWith("http://"))) {
                        view.loadUrl(fallback);
                    }
                } else if (!scheme.equalsIgnoreCase("file") && !scheme.equalsIgnoreCase("content")) {
                    open(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                }
            } catch (Exception e) {
                toast("No se pudo abrir el enlace");
            }
            return true;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap icon) {
            errorView.setVisibility(View.GONE);
            failedUrl = null;
            colorHandler.removeCallbacks(sampleColor);
            if (pendingMediaRequest != null) {
                pendingMediaRequest.deny();
                pendingMediaRequest = null;
                pendingMediaResources = null;
            }
            if (pendingLocationCallback != null) {
                pendingLocationCallback.invoke(pendingLocationOrigin, false, false);
                pendingLocationCallback = null;
                pendingLocationOrigin = null;
            }
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            scheduleColorSample();
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request.isForMainFrame()) {
                failedUrl = request.getUrl().toString();
                errorView.setVisibility(View.VISIBLE);
            }
        }
    }

    private class Chrome extends WebChromeClient {
        @Override
        public void onProgressChanged(WebView view, int value) {
            progress.setProgress(value);
            progress.setVisibility(value < 100 ? View.VISIBLE : View.GONE);
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (fileCallback != null) fileCallback.onReceiveValue(null);
            discardPendingCapture();
            fileCallback = callback;
            try {
                Intent fileIntent = params.createIntent();
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    fileIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                boolean imageSelection = acceptsImages(params);
                if (allowCamera && imageSelection) {
                    pendingFileIntent = fileIntent;
                    if (hasPermission(Manifest.permission.CAMERA)) {
                        pendingFileIntent = null;
                        showFileChooser(fileIntent, true);
                    } else {
                        requestPermissions(new String[]{Manifest.permission.CAMERA},
                                REQUEST_FILE_CAMERA_PERMISSION);
                    }
                } else {
                    if (imageSelection && !allowCamera) {
                        toast("La cámara no está habilitada en esta APK.");
                    }
                    startActivityForResult(fileIntent, PICK_FILE);
                }
            } catch (Exception e) {
                fileCallback = null;
                discardPendingCapture();
                callback.onReceiveValue(null);
                return true;
            }
            return true;
        }

        @Override
        public void onPermissionRequest(final PermissionRequest request) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    handleMediaPermissionRequest(request);
                }
            });
        }

        @Override
        public void onGeolocationPermissionsShowPrompt(String origin,
                                                        GeolocationPermissions.Callback callback) {
            handleLocationPermissionRequest(origin, callback);
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            if (fullscreenView != null) {
                callback.onCustomViewHidden();
                return;
            }
            fullscreenView = view;
            fullscreenCallback = callback;
            view.setBackgroundColor(Color.BLACK);
            root.addView(view, match());
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }

        @Override
        public void onHideCustomView() {
            if (fullscreenView == null) return;
            root.removeView(fullscreenView);
            fullscreenView = null;
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
            applyStatusBarColor(barColor);
            fullscreenCallback.onCustomViewHidden();
        }
    }

    private void showFileChooser(Intent fileIntent, boolean withCamera) {
        if (!withCamera) {
            launchFilePicker(fileIntent);
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("¿Cómo quieres añadir la imagen?")
                .setItems(new String[]{"Tomar una foto", "Elegir desde la galería"},
                        new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                if (which == 0) launchCamera();
                                else launchFilePicker(fileIntent);
                            }
                        })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        completeFileChooser(null);
                    }
                })
                .show();
    }

    private void launchCamera() {
        Intent camera = new Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE);
        try {
            pendingCameraUri = CaptureFileProvider.prepareCaptureUri(this);
            camera.putExtra(android.provider.MediaStore.EXTRA_OUTPUT, pendingCameraUri);
            camera.setClipData(ClipData.newUri(getContentResolver(), "Camera photo", pendingCameraUri));
            camera.addFlags(CAMERA_URI_FLAGS);
            for (ResolveInfo handler : getPackageManager().queryIntentActivities(
                    camera, PackageManager.MATCH_DEFAULT_ONLY)) {
                grantUriPermission(handler.activityInfo.packageName, pendingCameraUri, CAMERA_URI_FLAGS);
            }
            startActivityForResult(camera, PICK_FILE);
        } catch (Exception e) {
            discardPendingCapture();
            toast("No se pudo abrir la cámara");
            completeFileChooser(null);
        }
    }

    private void launchFilePicker(Intent fileIntent) {
        try {
            startActivityForResult(fileIntent, PICK_FILE);
        } catch (Exception e) {
            toast("No se pudo abrir la galería");
            completeFileChooser(null);
        }
    }

    private void completeFileChooser(Uri[] uris) {
        if (fileCallback != null) {
            fileCallback.onReceiveValue(uris);
            fileCallback = null;
        }
        discardPendingCapture();
    }

    private void handleMediaPermissionRequest(PermissionRequest request) {
        if (!sameOrigin(request.getOrigin().toString())) {
            request.deny();
            return;
        }
        if (pendingLocationCallback != null) {
            request.deny();
            return;
        }
        if (pendingMediaRequest != null) pendingMediaRequest.deny();
        ArrayList<String> resources = new ArrayList<String>();
        ArrayList<String> androidPermissions = new ArrayList<String>();
        for (String resource : request.getResources()) {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource) && allowCamera) {
                resources.add(resource);
                if (!hasPermission(Manifest.permission.CAMERA)) {
                    addIfMissing(androidPermissions, Manifest.permission.CAMERA);
                }
            } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource) && allowMicrophone) {
                resources.add(resource);
                if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    addIfMissing(androidPermissions, Manifest.permission.RECORD_AUDIO);
                }
            }
        }
        if (resources.isEmpty()) {
            request.deny();
        } else if (androidPermissions.isEmpty()) {
            request.grant(resources.toArray(new String[resources.size()]));
        } else {
            pendingMediaRequest = request;
            pendingMediaResources = resources;
            requestPermissions(androidPermissions.toArray(new String[androidPermissions.size()]),
                    REQUEST_MEDIA_PERMISSIONS);
        }
    }

    private void handleLocationPermissionRequest(String origin,
                                                  GeolocationPermissions.Callback callback) {
        if (!allowLocation || !sameOrigin(origin) || pendingMediaRequest != null) {
            callback.invoke(origin, false, false);
            return;
        }
        if (hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                || hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)) {
            callback.invoke(origin, true, false);
            return;
        }
        if (pendingLocationCallback != null) {
            pendingLocationCallback.invoke(pendingLocationOrigin, false, false);
        }
        pendingLocationOrigin = origin;
        pendingLocationCallback = callback;
        requestPermissions(new String[]{
                Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION
        }, REQUEST_LOCATION_PERMISSION);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_MEDIA_PERMISSIONS && pendingMediaRequest != null) {
            ArrayList<String> granted = new ArrayList<String>();
            for (String resource : pendingMediaResources) {
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)
                        && allowCamera && hasPermission(Manifest.permission.CAMERA)) {
                    granted.add(resource);
                } else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)
                        && allowMicrophone && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                    granted.add(resource);
                }
            }
            if (granted.isEmpty()) pendingMediaRequest.deny();
            else pendingMediaRequest.grant(granted.toArray(new String[granted.size()]));
            pendingMediaRequest = null;
            pendingMediaResources = null;
        } else if (requestCode == REQUEST_LOCATION_PERMISSION && pendingLocationCallback != null) {
            boolean granted = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    || hasPermission(Manifest.permission.ACCESS_FINE_LOCATION);
            pendingLocationCallback.invoke(pendingLocationOrigin, granted, false);
            pendingLocationCallback = null;
            pendingLocationOrigin = null;
        } else if (requestCode == REQUEST_FILE_CAMERA_PERMISSION && pendingFileIntent != null) {
            Intent fileIntent = pendingFileIntent;
            pendingFileIntent = null;
            try {
                showFileChooser(fileIntent, hasPermission(Manifest.permission.CAMERA));
            } catch (Exception e) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = null;
                discardPendingCapture();
            }
        }
    }

    private boolean hasPermission(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private static void addIfMissing(List<String> values, String value) {
        if (!values.contains(value)) values.add(value);
    }

    private boolean sameOrigin(String candidate) {
        String pageUrl = web != null && web.getUrl() != null ? web.getUrl() : startUrl;
        Uri site = Uri.parse(pageUrl);
        Uri origin = Uri.parse(candidate);
        int sitePort = site.getPort();
        int originPort = origin.getPort();
        if (sitePort == -1) sitePort = "https".equalsIgnoreCase(site.getScheme()) ? 443 : 80;
        if (originPort == -1) originPort = "https".equalsIgnoreCase(origin.getScheme()) ? 443 : 80;
        return site.getScheme() != null && site.getScheme().equalsIgnoreCase(origin.getScheme())
                && site.getHost() != null && site.getHost().equalsIgnoreCase(origin.getHost())
                && sitePort == originPort;
    }

    private void scheduleColorSample() {
        if (autoBarColor) {
            colorHandler.removeCallbacks(sampleColor);
            colorHandler.postDelayed(sampleColor, 100);
        }
    }

    private void samplePageColor() {
        if (!autoBarColor || web == null || colorCopyPending) return;
        if (Build.VERSION.SDK_INT >= 26 && sampleRenderedColor()) return;
        sampleComputedColor();
    }

    private boolean sampleRenderedColor() {
        if (progress != null && progress.getVisibility() == View.VISIBLE) return true;
        int width = web.getWidth();
        if (width < 6) return false;
        int[] location = new int[2];
        web.getLocationInWindow(location);
        Rect source = new Rect(location[0], location[1], location[0] + width,
                location[1] + 1);
        final Bitmap pixels = Bitmap.createBitmap(width, 1, Bitmap.Config.ARGB_8888);
        try {
            Class<?> pixelCopy = Class.forName("android.view.PixelCopy");
            Class<?> listenerType =
                    Class.forName("android.view.PixelCopy$OnPixelCopyFinishedListener");
            Method request = pixelCopy.getMethod("request", Window.class, Rect.class,
                    Bitmap.class, listenerType, Handler.class);
            Object listener = Proxy.newProxyInstance(listenerType.getClassLoader(),
                    new Class<?>[]{listenerType}, new InvocationHandler() {
                        @Override
                        public Object invoke(Object proxy, Method method, Object[] args) {
                            if (!"onPixelCopyFinished".equals(method.getName())) return null;
                            colorCopyPending = false;
                            try {
                                if (((Integer) args[0]) == 0 && autoBarColor && !isFinishing()) {
                                    applyStatusBarColor(averageColors(
                                            pixels.getPixel(2, 0), pixels.getPixel(pixels.getWidth() - 3, 0)));
                                } else if (autoBarColor && !isFinishing()) {
                                    sampleComputedColor();
                                }
                            } finally {
                                pixels.recycle();
                            }
                            return null;
                        }
                    });
            colorCopyPending = true;
            request.invoke(null, getWindow(), source, pixels, listener, colorHandler);
            return true;
        } catch (Exception e) {
            colorCopyPending = false;
            pixels.recycle();
            return false;
        }
    }

    private static int averageColors(int first, int second) {
        return Color.rgb((Color.red(first) + Color.red(second)) / 2,
                (Color.green(first) + Color.green(second)) / 2,
                (Color.blue(first) + Color.blue(second)) / 2);
    }

    private void sampleComputedColor() {
        String script = "(function(){"
                + "function hex(c){"
                + "var m=c&&c.match(/rgba?\\(([^)]+)\\)/i);"
                + "if(!m){var h=c&&c.match(/#[0-9a-f]{3,8}/i);"
                + "if(h){var v=h[0].slice(1);"
                + "if(v.length===3||v.length===4)v=v.replace(/./g,'$&$&');"
                + "if(v.length===8&&parseInt(v.slice(6),16)<26)return null;"
                + "return '#'+v.slice(0,6);}}"
                + "if(!m)return null;"
                + "var p=m[1].split(/[\\s,\\/]+/).filter(Boolean);"
                + "if(p.length>3&&parseFloat(p[3])<0.1)return null;"
                + "return '#'+p.slice(0,3).map(function(v){"
                + "var n=parseFloat(v);if(v.indexOf('%')>=0)n=n*2.55;"
                + "return Math.max(0,Math.min(255,Math.round(n)||0)).toString(16).padStart(2,'0')"
                + "}).join('');}"
                + "function gradient(s){var m=s&&s.match(/rgba?\\([^)]*\\)|#[0-9a-f]{3,8}/i);"
                + "return m?hex(m[0]):null;}"
                + "function sample(x){var e=document.elementFromPoint(x,0);"
                + "while(e){var s=getComputedStyle(e),c=gradient(s.backgroundImage);"
                + "if(c)return c;c=hex(s.backgroundColor);if(c)return c;"
                + "c=gradient(getComputedStyle(e,'::before').backgroundImage);if(c)return c;"
                + "c=gradient(getComputedStyle(e,'::after').backgroundImage);if(c)return c;"
                + "e=e.parentElement;}return '#ffffff';}"
                + "var colors=[sample(2),sample(Math.max(2,innerWidth-3))];"
                + "return '#'+[1,3,5].map(function(i){"
                + "var a=parseInt(colors[0].slice(i,i+2),16),b=parseInt(colors[1].slice(i,i+2),16);"
                + "return Math.round((a+b)/2).toString(16).padStart(2,'0');"
                + "}).join('');})()";
        web.evaluateJavascript(script, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                try {
                    Object decoded = new org.json.JSONTokener(value).nextValue();
                    if (decoded instanceof String) {
                        applyStatusBarColor(Color.parseColor((String) decoded));
                    }
                } catch (Exception ignored) {
                    // El muestreo se vuelve a intentar al próximo desplazamiento.
                }
            }
        });
    }

    private void applyStatusBarColor(int color) {
        barColor = color;
        getWindow().setStatusBarColor(color);
        double luminance = (0.299 * Color.red(color) + 0.587 * Color.green(color)
                + 0.114 * Color.blue(color)) / 255;
        View decor = getWindow().getDecorView();
        int flags = decor.getSystemUiVisibility() & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (luminance > 0.6) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        decor.setSystemUiVisibility(flags);
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK_FILE || fileCallback == null) return;
        Uri[] uris = null;
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                uris = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < uris.length; i++) uris[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) {
                uris = new Uri[]{data.getData()};
            }
        }
        if (result == RESULT_OK && uris == null && pendingCameraUri != null
                && CaptureFileProvider.hasCapture(this)) {
            uris = new Uri[]{pendingCameraUri};
        }
        fileCallback.onReceiveValue(uris);
        fileCallback = null;
        if (uris != null && uris.length > 0 && pendingCameraUri != null
                && pendingCameraUri.equals(uris[0])) {
            revokeUriPermission(pendingCameraUri, CAMERA_URI_FLAGS);
            pendingCameraUri = null;
        } else {
            discardPendingCapture();
        }
    }

    private boolean acceptsImages(WebChromeClient.FileChooserParams params) {
        String[] types = params.getAcceptTypes();
        if (types == null || types.length == 0) return true;
        for (String type : types) {
            if (type == null) continue;
            for (String accepted : type.toLowerCase(java.util.Locale.US).split(",")) {
                String value = accepted.trim();
                if (value.isEmpty() || value.equals("*/*") || value.startsWith("image/")
                        || value.matches("\\.((jpe?g)|(png)|(gif)|(webp)|(heic)|(heif)|(bmp))")) {
                    return true;
                }
            }
        }
        return false;
    }

    private void discardPendingCapture() {
        if (pendingCameraUri != null) {
            revokeUriPermission(pendingCameraUri, CAMERA_URI_FLAGS);
            CaptureFileProvider.discardCapture(this);
            pendingCameraUri = null;
        }
    }

    @Override
    public void onBackPressed() {
        if (fullscreenView != null) {
            new Chrome().onHideCustomView();
        } else if (web.canGoBack()) {
            errorView.setVisibility(View.GONE);
            web.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        web.saveState(state);
    }

    @Override
    protected void onPause() {
        colorHandler.removeCallbacks(sampleColor);
        web.onPause();
        CookieManager.getInstance().flush();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
        scheduleColorSample();
    }

    @Override
    protected void onDestroy() {
        colorHandler.removeCallbacks(sampleColor);
        CookieManager.getInstance().flush();
        root.removeView(web);
        web.destroy();
        super.onDestroy();
    }

    private LinearLayout buildErrorView() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(32), dp(32), dp(32), dp(32));
        android.util.TypedValue bg = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.colorBackground, bg, true);
        box.setBackgroundColor(bg.data);
        box.setClickable(true);
        TextView text = new TextView(this);
        text.setText("No se pudo cargar la página.\nRevisá tu conexión a internet.");
        text.setTextSize(18);
        text.setGravity(Gravity.CENTER);
        text.setPadding(0, 0, 0, dp(16));
        box.addView(text);
        Button retry = new Button(this);
        retry.setText("Reintentar");
        retry.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                web.loadUrl(failedUrl != null ? failedUrl : startUrl);
            }
        });
        box.addView(retry, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.setVisibility(View.GONE);
        return box;
    }

    private boolean open(Intent i) {
        try {
            startActivity(i);
            return true;
        } catch (Exception e) {
            toast("No hay una app para abrir este enlace");
            return false;
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }
}
