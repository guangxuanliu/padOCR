package com.shuatidazi.app.verify;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class VerifyTapWordControllerTest {

    @Test
    public void testTokenizeWordsContractionsHyphensCjkAndNumbers() {
        List<String> tokens = VerifyTapWordController.tokenize(
                "It's a well-known 2025.5 test, 中文词组!", 20);
        assertEquals(List.of("It's", "a", "well-known", "2025.5", "test", "中文词组"), tokens);
    }

    @Test
    public void testTokenizeRespectsLimitAndHandlesEmpty() {
        assertTrue(VerifyTapWordController.tokenize("", 10).isEmpty());
        assertTrue(VerifyTapWordController.tokenize(null, 10).isEmpty());
        List<String> limited = VerifyTapWordController.tokenize("one two three four five", 3);
        assertEquals(List.of("one", "two", "three"), limited);
    }
}
