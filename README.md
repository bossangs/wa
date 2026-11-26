# 验证器（wa）

一个轻量的安卓 TOTP 双因素验证器，界面为简体中文。

- 包名：`com.vv.authenticator`（minSdk 24 / targetSdk 34）
- 语言：Java + Gradle
- 核心库：ZXing（二维码识别）、CameraX（相机预览）

## 功能

- 首页列表显示每个验证器的名称 / 发行方、实时 6 位动态验证码（RFC 6238，SHA1 / 6 位 / 30 秒）、30 秒倒计时进度条（剩余 5 秒变红）。
- **点击卡片**复制当前验证码并弹出提示。
- **长按卡片**或点右侧垃圾桶按钮删除，带二次确认。
- 右下角 **+** 添加，支持三种方式：
  1. 摄像头实时扫码（CameraX + ZXing），自动解析 `otpauth://totp/...` 的 label、issuer、secret、digits、period（以及 SHA256/SHA512）；
  2. 从相册选择二维码图片识别；
  3. 手动输入名称、发行方（可选）和 Base32 密钥。
- 数据用 SharedPreferences 本地保存，不上传网络。

## 编译

GitHub Actions 会在推送到 `main` 时自动编译：`.github/workflows/build-apk.yml`。

生成的 APK 在 Actions 运行页面的 Artifacts 里，名为 `authenticator-debug`，解压后是 `app-debug.apk`。

本地编译（需要 JDK 17 + Android SDK）：

```bash
./gradlew assembleDebug
```

输出：`app/build/outputs/apk/debug/app-debug.apk`

## 安装

把 `app-debug.apk` 传到手机点击安装，首次打开允许“安装未知来源应用”。这是 Debug 签名包，可以自用；若要上架或长期使用建议换正式签名。
