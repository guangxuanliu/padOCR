package com.shuatidazi.app.model;

import org.junit.Test;

import static org.junit.Assert.assertTrue;

public class PromptTemplatesTest {

    @Test
    public void ocrPrompts_retainCoreRulesAndExcludeWatermarks() {
        String general = PromptTemplates.promptForOcr(false);
        assertTrue(general.contains(PromptTemplates.NO_TEXT_SENTINEL));
        assertTrue(general.contains("√(2)"));
        assertTrue(general.contains("\\frac"));
        assertTrue(general.contains("水印"));

        String dedicated = PromptTemplates.promptForOcr(true);
        assertTrue(dedicated.contains(PromptTemplates.NO_TEXT_SENTINEL));
        assertTrue(dedicated.contains("\\frac"));
        assertTrue(dedicated.contains("水印"));
    }

    @Test
    public void explainPrompts_allModesAndRolesIgnoreWatermarkNoise() {
        int[] roles = {
                PromptTemplates.EXPLAIN_ROLE_LANGUAGE,
                PromptTemplates.EXPLAIN_ROLE_MEDICAL,
                PromptTemplates.EXPLAIN_ROLE_CIVIL
        };
        for (int role : roles) {
            String p = PromptTemplates.promptForExplain(PromptTemplates.EXPLAIN_MODE_GENERAL, role);
            assertTrue("Missing watermark rule for role " + role, p.contains("水印"));
        }

        String vocab = PromptTemplates.promptForExplain(
                PromptTemplates.EXPLAIN_MODE_VOCAB, PromptTemplates.EXPLAIN_ROLE_LANGUAGE);
        assertTrue("Missing watermark rule for vocab explain", vocab.contains("水印"));

        String sentence = PromptTemplates.promptForExplain(
                PromptTemplates.EXPLAIN_MODE_SENTENCE, PromptTemplates.EXPLAIN_ROLE_LANGUAGE);
        assertTrue("Missing watermark rule for sentence explain", sentence.contains("水印"));
    }
}
