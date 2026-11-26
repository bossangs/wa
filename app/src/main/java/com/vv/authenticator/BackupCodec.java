package com.vv.authenticator;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 本地备份：导出为 JSON 文件 / otpauth 链接，以及从这些格式导入。
 *
 * 导出格式（完整保留位数、周期和算法）：
 * {"app":"wa-authenticator","version":1,"exportedAt":"...","entries":[{...}]}
 *
 * 导入同时兼容：
 *   1. 上面的导出格式；
 *   2. 云端同步使用的简版格式 [{"issuer":"","name":"","secret":""}]；
 *   3. 每行一个 otpauth://totp/... 链接的纯文本。
 */
public final class BackupCodec {

    public static class ParseException extends Exception {
        public ParseException(String message) {
            super(message);
        }
    }

    private BackupCodec() {
    }

    // ---------------- 导出 ----------------

    public static String toBackupJson(List<Entry> list) {
        try {
            JSONObject root = new JSONObject();
            root.put("app", "wa-authenticator");
            root.put("version", 1);
            root.put("exportedAt", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(new Date()));
            JSONArray entries = new JSONArray();
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("name", e.name == null ? "" : e.name);
                o.put("issuer", e.issuer == null ? "" : e.issuer);
                o.put("secret", e.secret == null ? "" : e.secret);
                o.put("digits", e.digits);
                o.put("period", e.period);
                o.put("algorithm", e.algorithm == null ? "SHA1" : e.algorithm);
                entries.put(o);
            }
            root.put("entries", entries);
            return root.toString(2);
        } catch (JSONException e) {
            throw new IllegalStateException("导出数据生成失败", e);
        }
    }

    /**
     * 上传到云端的格式：保持旧版是「JSON 数组」的形状（旧版 App 也能读），
     * 但额外带上 digits / period / algorithm，新版本恢复时不会丢这些参数。
     */
    public static String toSyncJson(List<Entry> list) {
        try {
            JSONArray entries = new JSONArray();
            for (Entry e : list) {
                JSONObject o = new JSONObject();
                o.put("issuer", e.issuer == null ? "" : e.issuer);
                o.put("name", e.name == null ? "" : e.name);
                o.put("secret", e.secret == null ? "" : e.secret);
                o.put("digits", e.digits);
                o.put("period", e.period);
                o.put("algorithm", e.algorithm == null ? "SHA1" : e.algorithm);
                entries.put(o);
            }
            return entries.toString(2);
        } catch (JSONException e) {
            throw new IllegalStateException("同步数据生成失败", e);
        }
    }

    /** 每行一个 otpauth://totp/... 链接，方便导入到别的验证器 App。 */
    public static String toOtpAuthLinks(List<Entry> list) {
        StringBuilder sb = new StringBuilder();
        for (Entry e : list) {
            if (e.secret == null || e.secret.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            String issuer = e.issuer == null ? "" : e.issuer.trim();
            String name = e.name == null ? "" : e.name.trim();
            String label = issuer.isEmpty() ? name : issuer + ":" + name;
            if (label.isEmpty()) {
                label = "验证器";
            }
            sb.append("otpauth://totp/").append(encode(label))
                    .append("?secret=").append(encode(e.secret));
            if (!issuer.isEmpty()) {
                sb.append("&issuer=").append(encode(issuer));
            }
            sb.append("&digits=").append(e.digits)
                    .append("&period=").append(e.period);
            if (e.algorithm != null && !"SHA1".equalsIgnoreCase(e.algorithm)) {
                sb.append("&algorithm=").append(encode(e.algorithm.toUpperCase(Locale.US)));
            }
        }
        return sb.toString();
    }

    private static String encode(String text) {
        try {
            return URLEncoder.encode(text, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return text;
        }
    }

    // ---------------- 导入 ----------------

    public static List<Entry> parse(String text) throws ParseException {
        if (text == null || text.trim().isEmpty()) {
            throw new ParseException("文件内容是空的");
        }
        String t = text.trim();
        if (t.startsWith("\uFEFF")) {
            t = t.substring(1).trim();
        }
        if (t.startsWith("otpauth-migration://")) {
            throw new ParseException("这是 Google Authenticator 的迁移码，暂不支持。请改用 JSON 备份或 otpauth 链接导入");
        }
        List<Entry> result = new ArrayList<>();
        if (t.startsWith("[")) {
            result.addAll(parseJsonArray(t));
        } else if (t.startsWith("{")) {
            result.addAll(parseJsonObject(t));
        } else {
            result.addAll(parseLines(t));
        }
        if (result.isEmpty()) {
            throw new ParseException("文件里没有找到可导入的验证器");
        }
        return result;
    }

    private static List<Entry> parseJsonArray(String text) throws ParseException {
        JSONArray array;
        try {
            array = new JSONArray(text);
        } catch (JSONException e) {
            throw new ParseException("JSON 格式不正确");
        }
        return readArray(array);
    }

    private static List<Entry> parseJsonObject(String text) throws ParseException {
        JSONObject root;
        try {
            root = new JSONObject(text);
        } catch (JSONException e) {
            throw new ParseException("JSON 格式不正确");
        }
        JSONArray array = root.optJSONArray("entries");
        if (array == null) {
            array = root.optJSONArray("accounts");
        }
        if (array != null) {
            return readArray(array);
        }
        // 单个记录对象
        Entry single = readObject(root);
        List<Entry> list = new ArrayList<>();
        if (single != null) {
            list.add(single);
        }
        return list;
    }

    private static List<Entry> readArray(JSONArray array) {
        List<Entry> list = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject o = array.optJSONObject(i);
            if (o == null) {
                continue;
            }
            Entry e = readObject(o);
            if (e != null) {
                list.add(e);
            }
        }
        return list;
    }

    private static Entry readObject(JSONObject o) {
        String secret = OtpAuthParser.normalizeSecret(o.optString("secret", ""));
        if (secret.isEmpty()) {
            return null;
        }
        try {
            if (Totp.base32Decode(secret).length == 0) {
                return null;
            }
        } catch (IllegalArgumentException e) {
            return null;
        }
        Entry e = new Entry();
        e.name = o.optString("name", "").trim();
        if (e.name.isEmpty()) {
            e.name = o.optString("label", "").trim();
        }
        e.issuer = o.optString("issuer", "").trim();
        e.secret = secret;
        e.digits = o.optInt("digits", 6);
        if (e.digits < 6 || e.digits > 8) {
            e.digits = 6;
        }
        e.period = o.optInt("period", 30);
        if (e.period < 5 || e.period > 300) {
            e.period = 30;
        }
        String algorithm = o.optString("algorithm", "SHA1").trim().toUpperCase(Locale.US);
        if (!"SHA256".equals(algorithm) && !"SHA512".equals(algorithm)) {
            algorithm = "SHA1";
        }
        e.algorithm = algorithm;
        if (e.name.isEmpty()) {
            e.name = e.issuer.isEmpty() ? "未命名" : e.issuer;
        }
        return e;
    }

    private static List<Entry> parseLines(String text) throws ParseException {
        List<Entry> list = new ArrayList<>();
        int bad = 0;
        for (String line : text.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            try {
                list.add(OtpAuthParser.parse(s));
            } catch (OtpAuthParser.ParseException e) {
                bad++;
            }
        }
        if (list.isEmpty()) {
            if (bad > 0) {
                throw new ParseException("文件里没有可识别的 otpauth 链接");
            }
            throw new ParseException("文件内容不是 JSON，也没有 otpauth 链接");
        }
        return list;
    }
}
