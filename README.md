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
- 数据用 SharedPreferences 本地保存。

### 云同步（Cloudflare Worker `vv-auth-sync`）

顶部栏 **云同步** 按钮，弹窗里填「同步地址」和「同步口令」：

- 默认地址 `https://vv-auth-sync.lsb996.workers.dev`，可改成自己的 Worker；
- **从云端恢复**：拉取并解密云端备份，按密钥去重合并到本地，提示新增 / 跳过了多少条；
- **立即备份到云端**：把本地全部验证器加密后上传，覆盖云端备份；
- **增删验证器后自动备份到云端**：勾选并保存后，添加或删除时自动上传一次。

加密方式与旧版一致，两边可互读：

- `GET/POST {base}/sync`，请求头 `X-Sync-Token: <口令>`，Body 为 Base64 字符串；
- 密钥 = `SHA-256(口令)`，`AES/CBC/PKCS5Padding`，16 字节随机 IV 拼在密文前再 Base64；
- 数据为 `[{"issuer":"…","name":"…","secret":"…"}]` 形状的 JSON（另带 digits / period / algorithm，旧版忽略多余字段也能读）。

**口令不写在代码里**，只保存在本机 SharedPreferences（`vv_authenticator_cfsync`）里，由用户在弹窗输入。

### 本地备份（不依赖云端）

顶部栏 **备份** 按钮，弹窗里可选：

- **查看明文密钥**：逐条 `otpauth://totp/...` 链接 + 格式化 JSON，可一键复制链接或 JSON；
- **导出到文件（JSON）**：走系统「保存到文件」，生成 `authenticator-backup-日期.json`；
- **分享备份**：把 JSON 通过系统分享发给别的应用 / 自己；
- **复制全部 otpauth 链接**：一行一条，便于导入别的验证器 App；
- **从文件导入**：支持本 App 的 JSON、云端简版 JSON 数组、以及 otpauth 链接文本，按密钥去重合并。

> 备份文件和明文密钥里都是可直接生成验证码的密钥，注意别发给别人。

### 换手机

新手机装好后打开 **云同步**，填同样的地址和口令，点 **从云端恢复** 即可。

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
