package com.shuatidazi.app.core;

import java.util.Arrays;

/**
 * 纯 Java RFC 4648 Base64 编解码工具：
 * 兼容 Android API 24+（避开 java.util.Base64 的 API 26 限制）与本地 JVM 单元测试
 * （android.util.Base64 在 returnDefaultValues=true 单测下会返回 null）。
 */
public final class Base64Utils {
    private static final char[] ENCODE_TABLE =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();
    private static final int[] DECODE_TABLE = new int[128];

    static {
        Arrays.fill(DECODE_TABLE, -1);
        for (int i = 0; i < ENCODE_TABLE.length; i++) {
            DECODE_TABLE[ENCODE_TABLE[i]] = i;
        }
    }

    private Base64Utils() {}

    /** 标准 Base64 编码（无换行，带 '=' 填充）。 */
    public static String encodeNoWrap(byte[] data) {
        if (data == null || data.length == 0) return "";
        int len = data.length;
        int outLen = ((len + 2) / 3) * 4;
        char[] out = new char[outLen];
        int i = 0;
        int o = 0;
        while (i + 2 < len) {
            int n = ((data[i] & 0xFF) << 16)
                    | ((data[i + 1] & 0xFF) << 8)
                    | (data[i + 2] & 0xFF);
            out[o++] = ENCODE_TABLE[(n >>> 18) & 0x3F];
            out[o++] = ENCODE_TABLE[(n >>> 12) & 0x3F];
            out[o++] = ENCODE_TABLE[(n >>> 6) & 0x3F];
            out[o++] = ENCODE_TABLE[n & 0x3F];
            i += 3;
        }
        int rem = len - i;
        if (rem == 1) {
            int n = (data[i] & 0xFF) << 16;
            out[o++] = ENCODE_TABLE[(n >>> 18) & 0x3F];
            out[o++] = ENCODE_TABLE[(n >>> 12) & 0x3F];
            out[o++] = '=';
            out[o] = '=';
        } else if (rem == 2) {
            int n = ((data[i] & 0xFF) << 16) | ((data[i + 1] & 0xFF) << 8);
            out[o++] = ENCODE_TABLE[(n >>> 18) & 0x3F];
            out[o++] = ENCODE_TABLE[(n >>> 12) & 0x3F];
            out[o++] = ENCODE_TABLE[(n >>> 6) & 0x3F];
            out[o] = '=';
        }
        return new String(out);
    }

    /** 标准 Base64 解码（自动忽略空白字符；非法输入抛出 IllegalArgumentException）。 */
    public static byte[] decode(String input) {
        if (input == null || input.isEmpty()) return new byte[0];
        // 先剥离空白字符并验证合法字符
        int len = input.length();
        char[] clean = new char[len];
        int cLen = 0;
        for (int i = 0; i < len; i++) {
            char ch = input.charAt(i);
            if (ch == ' ' || ch == '\n' || ch == '\r' || ch == '\t') continue;
            clean[cLen++] = ch;
        }
        if (cLen == 0) return new byte[0];
        if ((cLen & 3) != 0) {
            throw new IllegalArgumentException("Invalid Base64 length: " + cLen);
        }
        int pad = 0;
        if (clean[cLen - 1] == '=') {
            pad++;
            if (clean[cLen - 2] == '=') pad++;
        }
        int outLen = (cLen / 4) * 3 - pad;
        byte[] out = new byte[outLen];
        int o = 0;
        for (int i = 0; i < cLen; i += 4) {
            int a = decodeChar(clean[i]);
            int b = decodeChar(clean[i + 1]);
            boolean cPad = clean[i + 2] == '=';
            boolean dPad = clean[i + 3] == '=';
            if ((cPad && !dPad) || (i + 4 < cLen && (cPad || dPad))) {
                throw new IllegalArgumentException("Invalid Base64 padding");
            }
            int c = cPad ? 0 : decodeChar(clean[i + 2]);
            int d = dPad ? 0 : decodeChar(clean[i + 3]);
            if (a < 0 || b < 0 || (!cPad && c < 0) || (!dPad && d < 0)) {
                throw new IllegalArgumentException("Invalid Base64 character");
            }
            int n = (a << 18) | (b << 12) | (c << 6) | d;
            out[o++] = (byte) ((n >>> 16) & 0xFF);
            if (!cPad) out[o++] = (byte) ((n >>> 8) & 0xFF);
            if (!dPad) out[o++] = (byte) (n & 0xFF);
        }
        return out;
    }

    private static int decodeChar(char ch) {
        if (ch >= 128) return -1;
        return DECODE_TABLE[ch];
    }
}
