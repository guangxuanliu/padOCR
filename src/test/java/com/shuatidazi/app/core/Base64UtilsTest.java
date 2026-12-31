package com.shuatidazi.app.core;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

public class Base64UtilsTest {

    @Test
    public void testRfc4648Vectors() {
        assertEquals("", Base64Utils.encodeNoWrap(new byte[0]));
        assertEquals("Zg==", Base64Utils.encodeNoWrap("f".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("Zm8=", Base64Utils.encodeNoWrap("fo".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("Zm9v", Base64Utils.encodeNoWrap("foo".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("Zm9vYg==", Base64Utils.encodeNoWrap("foob".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("Zm9vYmE=", Base64Utils.encodeNoWrap("fooba".getBytes(StandardCharsets.US_ASCII)));
        assertEquals("Zm9vYmFy", Base64Utils.encodeNoWrap("foobar".getBytes(StandardCharsets.US_ASCII)));

        assertArrayEquals("foobar".getBytes(StandardCharsets.US_ASCII), Base64Utils.decode("Zm9v\nYmFy\r\n"));
        assertArrayEquals("f".getBytes(StandardCharsets.US_ASCII), Base64Utils.decode("Zg=="));
        assertArrayEquals("fo".getBytes(StandardCharsets.US_ASCII), Base64Utils.decode("Zm8="));
        assertArrayEquals(new byte[0], Base64Utils.decode("   \n\t "));
    }

    @Test
    public void testBinaryAndUtf8RoundTrip() {
        byte[] allBytes = new byte[256];
        for (int i = 0; i < 256; i++) {
            allBytes[i] = (byte) i;
        }
        assertArrayEquals(allBytes, Base64Utils.decode(Base64Utils.encodeNoWrap(allBytes)));

        byte[] utf8 = "刷题搭子 √(a+b)/c = π²".getBytes(StandardCharsets.UTF_8);
        assertArrayEquals(utf8, Base64Utils.decode(Base64Utils.encodeNoWrap(utf8)));
    }

    @Test
    public void testInvalidBase64Rejected() {
        String[] bad = {"abc", "ab!d", "Zg=a", "Zg==Zm9v"};
        for (String s : bad) {
            try {
                Base64Utils.decode(s);
                fail("Expected IllegalArgumentException for: " + s);
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
    }
}
