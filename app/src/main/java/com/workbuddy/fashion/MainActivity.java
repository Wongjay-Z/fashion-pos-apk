package com.workbuddy.fashion;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 服装管理 APK 壳
 * - WebView 加载线上网页，禁用缓存 + 拦截 sw.js，实现"改链接/改网页即迭代"
 * - 原生桥接相机/相册，绕开小米浏览器 PWA 拍照失效的坑
 * - 深紫启动遮罩与网页内加载页无缝衔接，无系统原生 splash
 */
public class MainActivity extends Activity {

    private static final String TAG = "FashionPos";
    private static final String APP_URL = "https://fashion-pos-ledger.app.workbuddy.host/?sharecode=RXNVB4WDNW";
    private static final String APP_HOST = "fashion-pos-ledger.app.workbuddy.host";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_CAMERA_PERM = 1002;

    private WebView webView;
    private View splash;
    private ValueCallback<Uri[]> filePathCallback;
    private Uri cameraPhotoUri;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        Window w = getWindow();
        w.setStatusBarColor(Color.parseColor("#160b2e"));
        w.setNavigationBarColor(Color.parseColor("#160b2e"));
        w.setBackgroundDrawable(new ColorDrawable(Color.parseColor("#160b2e")));

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#160b2e"));

        webView = new WebView(getApplicationContext());
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(webView);

        splash = buildSplash();
        root.addView(splash, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);

        setupWebView();
        requestCameraPermission();
        webView.loadUrl(APP_URL);
    }

    /** 原生启动遮罩：深紫底 + 图标 + 应用名，衔接网页内加载页 */
    private View buildSplash() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(Color.parseColor("#160b2e"));

        ImageView im = new ImageView(this);
        im.setImageResource(R.mipmap.ic_launcher);
        int size = dp(96);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.bottomMargin = dp(20);
        im.setLayoutParams(lp);

        TextView tv = new TextView(this);
        tv.setText(R.string.app_name);
        tv.setTextColor(Color.parseColor("#EDE9FE"));
        tv.setTextSize(18);
        tv.setGravity(Gravity.CENTER);

        box.addView(im);
        box.addView(tv);
        return box;
    }

    private void setupWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE); // 关键：每次取线上最新，改网页即迭代
        s.setUserAgentString(s.getUserAgentString() + " FashionPosAndroid/1.0");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                hideSplash();
            }

            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                // 阻断 Service Worker 脚本注册，避免 SW 缓存挡住线上更新
                String u = request.getUrl().toString();
                if (u.contains("sw.js")) {
                    return new WebResourceResponse("text/javascript", "UTF-8",
                            new ByteArrayInputStream(new byte[0]));
                }
                return null;
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                Uri uri = request.getUrl();
                String host = uri.getHost();
                if (host != null && host.endsWith(APP_HOST)) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView webView, ValueCallback<Uri[]> cb,
                                             FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;
                cameraPhotoUri = null;
                boolean capture = params.isCaptureEnabled();
                if (capture) {
                    openCamera();
                } else {
                    openGallery();
                }
                return true;
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        request.grant(request.getResources());
                    }
                });
            }
        });
    }

    private void hideSplash() {
        if (splash == null || splash.getParent() == null) return;
        splash.animate().alpha(0f).setDuration(300).withEndAction(new Runnable() {
            @Override
            public void run() {
                if (splash != null && splash.getParent() != null) {
                    ((ViewGroup) splash.getParent()).removeView(splash);
                }
                splash = null;
            }
        });
    }

    private void requestCameraPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
        }
    }

    private void openCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
            return;
        }
        Intent take = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (take.resolveActivity(getPackageManager()) == null) {
            cancelChooser();
            Toast.makeText(this, "没有可用的相机应用", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            File photo = createImageFile();
            cameraPhotoUri = FileProvider.getUriForFile(this,
                    getPackageName() + ".fileprovider", photo);
            take.putExtra(MediaStore.EXTRA_OUTPUT, cameraPhotoUri);
            take.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            take.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(take, REQ_FILE_CHOOSER);
        } catch (IOException e) {
            cancelChooser();
        }
    }

    private void openGallery() {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType("image/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(Intent.createChooser(pick, "选择照片"), REQ_FILE_CHOOSER);
        } catch (Exception e) {
            cancelChooser();
        }
    }

    private File createImageFile() throws IOException {
        File dir = new File(getCacheDir(), "camera");
        if (!dir.exists()) dir.mkdirs();
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        return File.createTempFile("JPEG_" + ts + "_", ".jpg", dir);
    }

    private void cancelChooser() {
        if (filePathCallback != null) filePathCallback.onReceiveValue(null);
        filePathCallback = null;
        cameraPhotoUri = null;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FILE_CHOOSER) return;
        Uri[] results = null;
        if (resultCode == RESULT_OK) {
            if (cameraPhotoUri != null) {
                results = new Uri[]{cameraPhotoUri};
            } else if (data != null && data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
        }
        if (filePathCallback != null) filePathCallback.onReceiveValue(results);
        filePathCallback = null;
        cameraPhotoUri = null;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        // 权限授予后用户再点一次拍照即可，不自动重触发
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && webView.canGoBack()) {
            webView.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }
}
