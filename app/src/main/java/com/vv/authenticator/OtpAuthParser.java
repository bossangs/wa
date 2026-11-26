package com.vv.authenticator;

import android.net.Uri;

import java.util.Locale;

/**
 * 解析 otpauth://totp/... 链接。
 */
public final class OtpAuthParser {

    public static final class ParseException extends Exception {
        public ParseException(String message) {
            super(message);
        }
    }

    private OtpAuthParser() {
    }

    /** 去掉空格、短横线和 =，统一大写。 */
    public static String normalizeSecret(String raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ' || c == '-' || c == '=' || c == '\t' || c == '\n' || c == '\r') {
                continue;
            }
            sb.append(Character.toUpperCase(c));
        }
        return sb.toString();
    }

    public static Entry parse(String raw) throws ParseException {
        if (raw == null || raw.trim().isEmpty()) {
            throw new ParseException("二维码内容为空");
        }
        String text = raw.trim();
        if (!text.toLowerCase(Locale.US).startsWith("otpauth://")) {
            throw new ParseException("这不是 TOTP 验证器二维码");
        }

        Uri uri;
        try {
            uri = Uri.parse(text);
        } catch (Exception e) {
            throw new ParseException("二维码链接无法解析");
        }

        String host = uri.getHost();
        if (host == null) {
            throw new ParseException("二维码链接不完整");
        }
        if (host.equalsIgnoreCase("hotp")) {
            throw new ParseException("暂不支持 HOTP（计数器型）验证码");
        }
        if (!host.equalsIgnoreCase("totp")) {
            throw new ParseException("不支持的验证器类型：" + host);
        }

        String secret = normalizeSecret(uri.getQueryParameter("secret"));
        if (secret.isEmpty()) {
            throw new ParseException("二维码里缺少密钥（secret）");
        }
        try {
            if (Totp.base32Decode(secret).length == 0) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new ParseException("密钥不是有效的 Base32 格式");
        }

        int digits = 6;
        String digitsParam = uri.getQueryParameter("digits");
        if (digitsParam != null) {
            try {
                digits = Integer.parseInt(digitsParam.trim());
            } catch (NumberFormatException ignored) {
                digits = 6;
            }
        }
        if (digits < 6 || digits > 8) {
            digits = 6;
        }

        int period = 30;
        String periodParam = uri.getQueryParameter("period");
        if (periodParam != null) {
            try {
                period = Integer.parseInt(periodParam.trim());
            } catch (NumberFormatException ignored) {
                period = 30;
            }
        }
        if (period < 5 || period > 300) {
            period = 30;
        }

        String algorithm = uri.getQueryParameter("algorithm");
        algorithm = algorithm == null ? "SHA1" : algorithm.trim().toUpperCase(Locale.US);
        if (!"SHA256".equals(algorithm) && !"SHA512".equals(algorithm)) {
            algorithm = "SHA1";
        }

        String label = uri.getPath();
        if (label == null) {
            label = "";
        }
        if (label.startsWith("/")) {
            label = label.substring(1);
        }
        String issuer = uri.getQueryParameter("issuer");
        if (issuer != null) {
            issuer = issuer.trim();
        }
        String name = label.trim();
        int sep = name.indexOf(':');
        if (sep >= 0) {
            String prefix = name.substring(0, sep).trim();
            String rest = name.substring(sep + 1).trim();
            if (issuer == null || issuer.isEmpty()) {
                issuer = prefix;
            }
            name = rest;
        }
        if (name.isEmpty()) {
            name = (issuer != null && !issuer.isEmpty()) ? issuer : "未命名";
        }

        Entry entry = new Entry();
        entry.name = name;
        entry.issuer = issuer == null ? "" : issuer;
        entry.secret = secret;
        entry.digits = digits;
        entry.period = period;
        entry.algorithm = algorithm;
        return entry;
    }
}
