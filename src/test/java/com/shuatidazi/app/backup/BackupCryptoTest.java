package com.shuatidazi.app.backup;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class BackupCryptoTest {

    @Test
    public void testProtectAndUnprotectApiKeyRoundTrip() {
        String plain = "sk-live-secret-key-987654";
        String enc = BackupCrypto.protectApiKeyForDisk(plain);
        assertTrue(enc.startsWith(BackupCrypto.DISK_KEY_PREFIX));
        assertFalse(enc.contains("secret-key"));
        assertEquals(plain, BackupCrypto.unprotectApiKeyFromDisk(enc));
        assertEquals(enc, BackupCrypto.protectApiKeyForDisk(enc));
    }

    @Test
    public void testEncryptDecryptJsonPayloadRoundTrip() throws Exception {
        String plain = "{\"version\":2,\"note\":\"刷题搭子测试\"}";
        String wrapped = BackupCrypto.encryptJsonPayload(plain, "my-pass-123");
        assertTrue(BackupCrypto.isEncryptedPayload(wrapped));
        assertFalse(wrapped.contains("刷题搭子测试"));
        assertEquals(plain, BackupCrypto.decryptJsonPayload(wrapped, "my-pass-123"));
    }

    @Test
    public void testWrongPassphraseAndTamperedCiphertextFail() throws Exception {
        String wrapped = BackupCrypto.encryptJsonPayload("{\"k\":\"v\"}", "correct-pin");
        try {
            BackupCrypto.decryptJsonPayload(wrapped, "wrong-pin");
            fail("Expected failure with wrong passphrase");
        } catch (IllegalArgumentException expected) {
            // ok
        }

        JSONObject obj = new JSONObject(wrapped);
        String ct = obj.getString("ciphertext");
        char flipped = ct.charAt(0) == 'A' ? 'B' : 'A';
        obj.put("ciphertext", flipped + ct.substring(1));
        try {
            BackupCrypto.decryptJsonPayload(obj.toString(), "correct-pin");
            fail("Expected GCM authentication failure on tampered ciphertext");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }
}
