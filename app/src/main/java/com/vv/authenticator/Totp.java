package com.vv.authenticator;

import java.util.Locale;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * RFC 6238 TOTP 生成器（默认 SHA1 / 6 位 / 30 秒）。
 */
public final class Totp {

    private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private Totp() {
    }

    /** 解码 Base32 字符串（忽略空格、短横线和填充的 =）。 */
    public static byte[] base32Decode(String source) {
        if (source == null) {
            throw new IllegalArgumentException("secret is null");
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == ' ' || c == '-' || c == '=' || c == '\t' || c == '\n' || c == '\r') {
                continue;
            }
            sb.append(Character.toUpperCase(c));
        }
        String in = sb.toString();
        byte[] out = new byte[in.length() * 5 / 8];
        int buffer = 0;
        int bitsLeft = 0;
        int index = 0;
        for (int i = 0; i < in.length(); i++) {
            int value = ALPHABET.indexOf(in.charAt(i));
            if (value < 0) {
                throw new IllegalArgumentException("invalid base32 character: " + in.charAt(i));
            }
            buffer = (buffer << 5) | value;
            bitsLeft += 5;
            if (bitsLeft >= 8) {
                out[index++] = (byte) ((buffer >> (bitsLeft - 8)) & 0xFF);
                bitsLeft -= 8;
            }
        }
        return out;
    }

    /** 生成指定时刻的验证码。 */
    public static String generate(String secret, long timeMillis, int digits, int period, String algorithm)
            throws Exception {
        int step = period > 0 ? period : 30;
        int len = (digits >= 6 && digits <= 8) ? digits : 6;
        byte[] key = base32Decode(secret);
        if (key.length == 0) {
            throw new IllegalArgumentException("empty secret");
        }

        long counter = timeMillis / 1000L / step;
        byte[] data = new byte[8];
        for (int i = 7; i >= 0; i--) {
            data[i] = (byte) (counter & 0xFF);
            counter >>>= 8;
        }

        String alg = "HmacSHA1";
        if (algorithm != null) {
            String a = algorithm.trim().toUpperCase(Locale.US);
            if ("SHA256".equals(a)) {
                alg = "HmacSHA256";
            } else if ("SHA512".equals(a)) {
                alg = "HmacSHA512";
            }
        }

        Mac mac = Mac.getInstance(alg);
        mac.init(new SecretKeySpec(key, alg));
        byte[] hash = mac.doFinal(data);

        int offset = hash[hash.length - 1] & 0x0F;
        int binary = ((hash[offset] & 0x7F) << 24)
                | ((hash[offset + 1] & 0xFF) << 16)
                | ((hash[offset + 2] & 0xFF) << 8)
                | (hash[offset + 3] & 0xFF);

        int modulo = 1;
        for (int i = 0; i < len; i++) {
            modulo *= 10;
        }
        return String.format(Locale.US, "%0" + len + "d", binary % modulo);
    }

    /** 当前时刻的验证码，失败时返回占位符。 */
    public static String currentCode(String secret, int digits, int period, String algorithm) {
        try {
            return generate(secret, System.currentTimeMillis(), digits, period, algorithm);
        } catch (Exception e) {
            return "------";
        }
    }

    /** 6 位分成 "123 456" 便于阅读。 */
    public static String withSpace(String code) {
        if (code == null || code.length() < 4) {
            return code == null ? "" : code;
        }
        int mid = (code.length() + 1) / 2;
        return code.substring(0, mid) + " " + code.substring(mid);
    }
}
