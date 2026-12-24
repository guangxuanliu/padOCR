package com.shuatidazi.app;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class LocalDataStoreCryptoTest {

    @Test
    public void testProtectAndUnprotectApiKeyRoundTrip() {
        String plain = "sk-test-123456";
        String enc = LocalDataStore.protectApiKeyForDisk(plain);
        assertTrue(enc.startsWith("enc:v1:"));
        assertFalse(enc.contains("sk-test"));
        assertEquals(plain, LocalDataStore.unprotectApiKeyFromDisk(enc));
        assertEquals(enc, LocalDataStore.protectApiKeyForDisk(enc));
    }

    @Test
    public void testEmptyAndLegacyPlaintextCompatibility() {
        assertEquals("", LocalDataStore.protectApiKeyForDisk(""));
        assertEquals("", LocalDataStore.unprotectApiKeyFromDisk(""));
        assertEquals("sk-legacy-key", LocalDataStore.unprotectApiKeyFromDisk("sk-legacy-key"));
        assertEquals("", LocalDataStore.unprotectApiKeyFromDisk("enc:v1:invalid"));
    }
}
