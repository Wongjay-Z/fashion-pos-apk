# 服装管理 · Android APK 壳

一个原生 WebView 壳，加载线上网页：`https://fashion-pos-ledger.app.workbuddy.host/?sharecode=RXNVB4WDNW`

## 为什么用它

- **装一次，网页更新即迭代**：APK 每次启动都从网络取最新网页（禁用缓存 + 拦截 Service Worker），你改网页、重新发布链接后，打开 APK 就是新版，**不用重装 APK**。
- **相机/相册走原生**：绕开小米浏览器 PWA 打不开相机的坑。拍照、相册都通过原生权限桥接。
- **无系统启动屏**：深紫启动遮罩 + 应用内加载页，没有 PWA 那种系统原生 splash。

## 下载安装

每次 push 代码，GitHub Actions 会自动构建 APK 并发布到 Releases：

- 下载页：https://github.com/Wongjay-Z/fashion-pos-apk/releases
- 直链（固定文件名）：https://github.com/Wongjay-Z/fashion-pos-apk/releases/latest/download/fashion-pos.apk

手机浏览器打开直链下载 `fashion-pos.apk`，允许安装未知来源即可。

## 日常迭代（重要）

**绝大多数情况不用动这个仓库。** 网页功能、界面、版本（v37 等）都在网页那边更新，你照常让我改网页并发布链接即可，APK 打开自动是新版。

只有以下情况才需要改本仓库并重新出 APK：
1. 入口网址变了（域名或 sharecode 变了）→ 改 `app/src/main/java/com/workbuddy/fashion/MainActivity.java` 里的 `APP_URL`
2. 应用名/图标/权限等壳本身要改

改完 push 到 GitHub，Actions 自动出新 APK，手机覆盖安装即可（数据存在网页域名下，覆盖安装不丢数据）。

## 本地构建（可选）

需要 Android Studio + JDK 17 + Android SDK 34。打开项目，Run 或 `gradle assembleDebug`。

## 目录说明

- `.github/workflows/build.yml`：云打包 + 发布 Release
- `app/src/main/java/.../MainActivity.java`：WebView 壳核心（相机/相册桥接、缓存策略、启动遮罩）
- `app/src/main/AndroidManifest.xml`：权限声明
