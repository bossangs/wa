package com.vv.authenticator;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 与 Cloudflare Worker「vv-auth-sync」同步加密备份。
 *
 * 协议（与旧版 100% 兼容）：
 *   GET  {base}/sync   Header X-Sync-Token: <口令>  → 返回 Base64(IV + AES 密文)
 *   POST {base}/sync   Header X-Sync-Token: <口令>  Body 为同样的 Base64 字符串
 * 加密：key = SHA-256(口令)，AES/CBC/PKCS5Padding，16 字节随机 IV 拼在密文前。
 */
public final class CfSync {

    /** 默认同步地址，用户可在弹窗里改成自己的 Worker 地址。 */
    public static final String DEFAULT_BASE_URL = "https://vv-auth-sync.lsb996.workers.dev";

    /** 同步设置单独放在一个 SharedPreferences 里，口令不上传、不进代码。 */
    private static final String PREFS = "vv_authenticator_cfsync";
    private static final String KEY_TOKEN = "sync_token";
    private static final String KEY_URL = "sync_url";
    private static final String KEY_AUTO = "autoSync";

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 20000;

    /** 带中文提示的同步错误。 */
    public static class SyncException extends Exception {
        public SyncException(String message) {
            super(message);
        }
    }

    private CfSync() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    // ---------------- 设置 ----------------

    public static String normalizeBaseUrl(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        String lower = s.toLowerCase(Locale.US);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            s = "https://" + s;
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.toLowerCase(Locale.US).endsWith("/sync")) {
            s = s.substring(0, s.length() - 5);
        }
        return s;
    }

    public static String getBaseUrl(Context context) {
        String v = prefs(context).getString(KEY_URL, "");
        if (v == null || v.trim().isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        return v.trim();
    }

    public static void setBaseUrl(Context context, String url) {
        prefs(context).edit().putString(KEY_URL, normalizeBaseUrl(url)).apply();
    }

    public static String getToken(Context context) {
        String v = prefs(context).getString(KEY_TOKEN, "");
        return v == null ? "" : v.trim();
    }

    public static void setToken(Context context, String token) {
        prefs(context).edit().putString(KEY_TOKEN, token == null ? "" : token.trim()).apply();
    }

    public static boolean isAutoSync(Context context) {
        return prefs(context).getBoolean(KEY_AUTO, false);
    }

    public static void setAutoSync(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_AUTO, on).apply();
    }

    public static boolean isConfigured(Context context) {
        return !getToken(context).isEmpty();
    }

    // ---------------- 加解密 ----------------

    private static byte[] deriveKey(String token) throws GeneralSecurityException {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return digest.digest(token.getBytes(StandardCharsets.UTF_8));
    }

    /** 加密后返回 Base64(IV + 密文)，与旧版完全一致。 */
    public static String encrypt(String plain, String token) throws GeneralSecurityException {
        byte[] iv = new byte[16];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(deriveKey(token), "AES"), new IvParameterSpec(iv));
        byte[] encrypted = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] all = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(encrypted, 0, all, iv.length, encrypted.length);
        return Base64.encodeToString(all, Base64.NO_WRAP);
    }

    /** 解密 Base64(IV + 密文)；格式不对或口令不对时抛异常。 */
    public static String decrypt(String base64, String token)
            throws GeneralSecurityException, IllegalArgumentException {
        if (base64 == null) {
            throw new IllegalArgumentException("empty");
        }
        byte[] all = Base64.decode(base64.trim(), Base64.DEFAULT);
        if (all.length <= 16 || (all.length - 16) % 16 != 0) {
            throw new IllegalArgumentException("bad length");
        }
        byte[] iv = Arrays.copyOfRange(all, 0, 16);
        byte[] encrypted = Arrays.copyOfRange(all, 16, all.length);
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(deriveKey(token), "AES"), new IvParameterSpec(iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }

    // ---------------- 网络 ----------------

    /** 拉取云端备份并解密，返回明文 JSON。 */
    public static String fetchBackup(Context context) throws SyncException {
        String base = getBaseUrl(context);
        String token = getToken(context);
        if (token.isEmpty()) {
            throw new SyncException("请先填写同步口令");
        }
        HttpURLConnection conn = null;
        try {
            conn = open(base + "/sync", "GET", token);
            int code = conn.getResponseCode();
            if (code == 404) {
                throw new SyncException("云端还没有备份，请先在这台手机上点「立即备份到云端」");
            }
            if (code == 401) {
                throw new SyncException("云端没收到同步口令，请检查口令是否为空");
            }
            if (code != 200) {
                throw new SyncException("云端返回错误（HTTP " + code + "）");
            }
            String body = readAll(conn.getInputStream()).trim();
            if (body.isEmpty()) {
                throw new SyncException("云端备份是空的");
            }
            String plain = decrypt(body, token);
            if (plain.trim().isEmpty()) {
                throw new SyncException("云端备份是空的");
            }
            return plain;
        } catch (SyncException e) {
            throw e;
        } catch (GeneralSecurityException e) {
            throw new SyncException("同步口令不对，或云端备份已损坏（解密失败）");
        } catch (IllegalArgumentException e) {
            throw new SyncException("云端备份格式不正确（不是有效的同步数据）");
        } catch (IOException e) {
            throw new SyncException("网络连接失败：" + reason(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    /** 把明文 JSON 加密后上传，覆盖云端备份。 */
    public static void uploadBackup(Context context, String plainJson) throws SyncException {
        String base = getBaseUrl(context);
        String token = getToken(context);
        if (token.isEmpty()) {
            throw new SyncException("请先填写同步口令");
        }
        HttpURLConnection conn = null;
        try {
            String body = encrypt(plainJson, token);
            conn = open(base + "/sync", "POST", token);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "text/plain; charset=utf-8");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new SyncException("云端返回错误（HTTP " + code + "）");
            }
            // 读掉响应体，让连接正常结束
            readAll(conn.getInputStream());
        } catch (SyncException e) {
            throw e;
        } catch (GeneralSecurityException e) {
            throw new SyncException("加密失败：" + e.getMessage());
        } catch (IOException e) {
            throw new SyncException("网络连接失败：" + reason(e));
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static HttpURLConnection open(String url, String method, String token) throws SyncException {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("X-Sync-Token", token);
            conn.setRequestProperty("Accept", "text/plain, */*");
            return conn;
        } catch (IOException e) {
            throw new SyncException("同步地址不正确（" + url + "）");
        } catch (RuntimeException e) {
            throw new SyncException("同步口令或地址里有不支持的字符，请改用字母、数字或常见符号");
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try (InputStream is = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String reason(IOException e) {
        String msg = e.getMessage();
        if (msg == null || msg.trim().isEmpty()) {
            return e.getClass().getSimpleName();
        }
        return msg;
    }
}
