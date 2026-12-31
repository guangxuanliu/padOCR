package com.shuatidazi.app.backup;

import com.shuatidazi.app.core.Base64Utils;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 备份加解密与自动落盘 API Key 混淆工具（纯 Java + 标准 JCE，兼容 API 24+ 与 JVM 单测）。
 */
public final class BackupCrypto {
    public static final String DISK_KEY_PREFIX = "enc:v1:";
    private static final String DISK_KEY_SEED = "ShuatiBuddy::com.shuatidazi.app::LocalDiskKey::v1";
    private static final int DEFAULT_PBKDF2_ITERATIONS = 65536;
    private static final char[] HEX_CHARS = "0123456789abcdef".toCharArray();

    private BackupCrypto() {}

    /** 判断文本是否为本应用生成的 AES-256-GCM 加密备份包。 */
    public static boolean isEncryptedPayload(String rawText) {
        if (rawText == null || rawText.trim().isEmpty()) return false;
        try {
            JSONObject obj = new JSONObject(rawText.trim());
            return obj.optBoolean("encrypted", false) && obj.has("ciphertext");
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 使用 PBKDF2WithHmacSHA256 + AES-256-GCM 加密完整备份 JSON 字符串。 */
    public static String encryptJsonPayload(String plainJson, String passphrase) throws Exception {
        SecureRandom rng = new SecureRandom();
        byte[] salt = new byte[16];
        byte[] iv = new byte[12];
        rng.nextBytes(salt);
        rng.nextBytes(iv);

        SecretKeySpec key = deriveAesKey(passphrase, salt, DEFAULT_PBKDF2_ITERATIONS);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] cipherBytes = cipher.doFinal(plainJson.getBytes(StandardCharsets.UTF_8));

        JSONObject wrap = new JSONObject();
        wrap.put("format", "shuatibuddy_backup");
        wrap.put("encrypted", true);
        wrap.put("kdf", "PBKDF2WithHmacSHA256");
        wrap.put("iterations", DEFAULT_PBKDF2_ITERATIONS);
        wrap.put("salt", Base64Utils.encodeNoWrap(salt));
        wrap.put("iv", Base64Utils.encodeNoWrap(iv));
        wrap.put("ciphertext", Base64Utils.encodeNoWrap(cipherBytes));
        return wrap.toString(2);
    }

    /** 解密由 {@link #encryptJsonPayload(String, String)} 生成的备份包。 */
    public static String decryptJsonPayload(String wrappedJson, String passphrase) throws Exception {
        JSONObject wrap = new JSONObject(wrappedJson);
        byte[] salt = Base64Utils.decode(wrap.getString("salt"));
        byte[] iv = Base64Utils.decode(wrap.getString("iv"));
        byte[] cipherBytes = Base64Utils.decode(wrap.getString("ciphertext"));
        int iter = Math.max(10000, wrap.optInt("iterations", DEFAULT_PBKDF2_ITERATIONS));

        SecretKeySpec key = deriveAesKey(passphrase, salt, iter);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
        try {
            byte[] plain = cipher.doFinal(cipherBytes);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalArgumentException("解密失败，请检查口令是否正确");
        }
    }

    private static SecretKeySpec deriveAesKey(String passphrase, byte[] salt, int iterations) throws Exception {
        PBEKeySpec spec = new PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256);
        SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
        byte[] encoded = skf.generateSecret(spec).getEncoded();
        return new SecretKeySpec(encoded, "AES");
    }

    /** 供自动落盘使用的透明 AES-256-GCM 混淆加密（纯 Java 十六进制输出，兼容 API 24 与单测）。 */
    public static String protectApiKeyForDisk(String plainKey) {
        if (plainKey == null || plainKey.isEmpty() || plainKey.startsWith(DISK_KEY_PREFIX)) {
            return plainKey == null ? "" : plainKey;
        }
        try {
            byte[] iv = new byte[12];
            new SecureRandom().nextBytes(iv);
            SecretKeySpec key = deriveDiskAesKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] ct = cipher.doFinal(plainKey.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + ct.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(ct, 0, combined, iv.length, ct.length);
            return DISK_KEY_PREFIX + bytesToHex(combined);
        } catch (Throwable ignored) {
            return plainKey;
        }
    }

    /** 解密自动落盘的 API Key（向后兼容旧版明文 Key 与用户明文 SAF 导出）。 */
    public static String unprotectApiKeyFromDisk(String storedKey) {
        if (storedKey == null || storedKey.isEmpty()) return "";
        if (!storedKey.startsWith(DISK_KEY_PREFIX)) return storedKey;
        try {
            byte[] combined = hexToBytes(storedKey.substring(DISK_KEY_PREFIX.length()));
            if (combined.length <= 12 + 16) return "";
            byte[] iv = new byte[12];
            byte[] ct = new byte[combined.length - 12];
            System.arraycopy(combined, 0, iv, 0, 12);
            System.arraycopy(combined, 12, ct, 0, ct.length);
            SecretKeySpec key = deriveDiskAesKey();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            byte[] plain = cipher.doFinal(ct);
            return new String(plain, StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static SecretKeySpec deriveDiskAesKey() throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] hash = sha.digest(DISK_KEY_SEED.getBytes(StandardCharsets.UTF_8));
        return new SecretKeySpec(hash, "AES");
    }

    public static String bytesToHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            int v = bytes[i] & 0xFF;
            out[i * 2] = HEX_CHARS[v >>> 4];
            out[i * 2 + 1] = HEX_CHARS[v & 0x0F];
        }
        return new String(out);
    }

    public static byte[] hexToBytes(String hex) {
        int len = hex.length();
        if ((len & 1) != 0) throw new IllegalArgumentException("Invalid hex length");
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            int hi = Character.digit(hex.charAt(i), 16);
            int lo = Character.digit(hex.charAt(i + 1), 16);
            if (hi < 0 || lo < 0) throw new IllegalArgumentException("Invalid hex char");
            out[i / 2] = (byte) ((hi << 4) + lo);
        }
        return out;
    }
}
