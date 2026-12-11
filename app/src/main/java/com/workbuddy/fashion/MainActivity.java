package com.workbuddy.fashion;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ContentValues;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.os.Environment;
import android.view.KeyEvent;
import android.view.Window;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.widget.FrameLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 服装管理 APK 壳
 * - WebView 加载线上网页，禁用缓存 + 拦截 sw.js，实现"改链接/改网页即迭代"
 * - 原生桥接相机/相册，绕开小米浏览器 PWA 拍照失效的坑
 * - 不绘制原生启动遮罩，直接由网页内加载动画接管，无重复启动画面
 */
public class MainActivity extends Activity {

    private static final String TAG = "FashionPos";
    private static final String APP_URL = "https://fashion-pos-ledger.app.workbuddy.host/?sharecode=RXNVB4WDNW";
    private static final String APP_HOST = "fashion-pos-ledger.app.workbuddy.host";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_CAMERA_PERM = 1002;
    private static final int REQ_STORAGE_PERM = 1003;

    private WebView webView;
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
        // 与窗口背景同色，网页加载动画出现前不闪白屏；不再叠加原生图标+文字遮罩
        webView.setBackgroundColor(Color.parseColor("#160b2e"));
        root.addView(webView);

        setContentView(root);

        setupWebView();
        requestCameraPermission();
        requestStoragePermission();
        webView.loadUrl(APP_URL);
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
        // 供网页调用：关闭应用（返回键两次退出）
        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void finishApp() {
                runOnUiThread(new Runnable() {
                    @Override public void run() { finish(); }
                });
            }
            // v56.9：网页点导出时调用，把完整备份文本写入手机「下载」目录，绕开剪贴板 5000 字限制
            @JavascriptInterface
            public String saveBackup(String text, String name) {
                return writeBackup(text, name);
            }
        }, "Android");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        }

        webView.setWebViewClient(new WebViewClient() {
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
                String[] accept = params.getAcceptTypes();
                boolean wantsFile = false;
                if (accept != null) {
                    for (String a : accept) {
                        String al = (a == null) ? "" : a.toLowerCase();
                        if (al.contains("json") || al.contains("text/plain") || al.contains("*/*")) { wantsFile = true; break; }
                    }
                }
                if (capture) {
                    openCamera();
                } else if (wantsFile) {
                    openFilePicker();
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

    private void requestStoragePermission() {
        if (Build.VERSION.SDK_INT < 29
                && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE_PERM);
        }
    }

    private String writeBackup(String text, String name) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                cv.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) return "ERR:insert failed";
                OutputStream os = getContentResolver().openOutputStream(uri);
                if (os == null) return "ERR:open stream";
                os.write(text.getBytes("UTF-8"));
                os.flush();
                os.close();
                return "OK:" + name;
            } else {
                File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                if (!dir.exists()) dir.mkdirs();
                File f = new File(dir, name);
                java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                fos.write(text.getBytes("UTF-8"));
                fos.flush();
                fos.close();
                return "OK:" + f.getAbsolutePath();
            }
        } catch (Exception e) {
            return "ERR:" + e.getMessage();
        }
    }

    private void openFilePicker() {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType("*/*");
        pick.addCategory(Intent.CATEGORY_OPENABLE);
        try {
            startActivityForResult(pick, REQ_FILE_CHOOSER);
        } catch (Exception e) {
            cancelChooser();
        }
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
        // 关键：让系统相册进入「多选（圆圈勾选）」模式，网页 input 已带 multiple
        pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            // 直接启动，不用 createChooser：部分机型 chooser 会丢掉多选标志
            startActivityForResult(pick, REQ_FILE_CHOOSER);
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
            } else if (data != null) {
                // 多选：从 ClipData 读取全部选中的图片 Uri
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) {
                    int n = clip.getItemCount();
                    results = new Uri[n];
                    for (int i = 0; i < n; i++) results[i] = clip.getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
        }
        if (results != null) {
            for (Uri u : results) {
                try { grantUriPermission(getPackageName(), u, Intent.FLAG_GRANT_READ_URI_PERMISSION); } catch (Exception ignored) {}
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
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // 交给网页处理：有弹层则关闭弹层，主界面两次返回才退出
            try {
                webView.evaluateJavascript("window.__appBack && window.__appBack();", null);
            } catch (Exception e) {
                return super.onKeyDown(keyCode, event);
            }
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
