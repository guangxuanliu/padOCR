package com.shuatidazi.app.model;

import com.shuatidazi.app.ModelStore;
import com.shuatidazi.app.OcrRouter;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class ModelCatalogTest {

    private ModelCatalog loadAssetCatalog() throws Exception {
        Path p = Paths.get("src/main/assets/model_catalog.json");
        String json = new String(Files.readAllBytes(p), StandardCharsets.UTF_8);
        return ModelCatalog.parseJson(json);
    }

    @Test
    public void testBundledCatalogNeverUsesInvalidNoneReasoningForGemini3OrGemma4() throws Exception {
        ModelCatalog cat = loadAssetCatalog();
        assertTrue(cat.catalogVersion >= 26);
        assertFalse(cat.providers.isEmpty());
        assertFalse(cat.models.isEmpty());

        ModelStore.ModelItem g35 = ModelStore.findModelByRouteKey(cat.models, "google:gemini-3.5-flash-lite");
        assertNotNull(g35);
        assertNotEquals(ModelCatalog.THINKING_REASONING_NONE, g35.thinkingStyle);
        assertEquals(ModelCatalog.THINKING_REASONING_LOW, g35.thinkingStyle);

        ModelStore.ModelItem gemma31 = ModelStore.findModelByRouteKey(cat.models, "google:gemma-4-31b-it");
        assertNotNull(gemma31);
        assertNotEquals(ModelCatalog.THINKING_REASONING_NONE, gemma31.thinkingStyle);
    }

    @Test
    public void testMigrationPreservesKeysAndCustomModelsWhileCleaningDeprecated() throws Exception {
        ModelCatalog cat = loadAssetCatalog();

        List<ModelStore.ProviderConfig> oldProvs = new ArrayList<>();
        oldProvs.add(new ModelStore.ProviderConfig("google", "Google", ModelStore.DEFAULT_GOOGLE_BASE, "secret-google-key"));

        List<ModelStore.ModelItem> oldModels = new ArrayList<>();
        oldModels.add(new ModelStore.ModelItem("google", "gemini-2.5-pro", "Old Pro", "", false, false, false, false));
        oldModels.add(new ModelStore.ModelItem("google", "gemini-3.5-flash-lite", "G35", "", false, true, true, false,
                ModelCatalog.THINKING_REASONING_NONE, 4096, false));
        oldModels.add(new ModelStore.ModelItem("custom", "my-private-vl", "MyVL", "", false, false, true, false));

        ModelCatalog.SyncResult res = ModelCatalog.applyMigration(cat, oldProvs, oldModels, "google:gemini-2.5-pro");

        assertTrue(res.changed);
        assertEquals(OcrRouter.ROUTE_AUTO, res.selectedRoute);
        assertEquals("secret-google-key", ModelStore.findProvider(res.providers, "google").apiKey);
        assertNull(ModelStore.findModelByRouteKey(res.models, "google:gemini-2.5-pro"));
        assertNotNull(ModelStore.findModelByRouteKey(res.models, "custom:my-private-vl"));

        ModelStore.ModelItem upgradedG35 = ModelStore.findModelByRouteKey(res.models, "google:gemini-3.5-flash-lite");
        assertNotNull(upgradedG35);
        assertEquals(ModelCatalog.THINKING_REASONING_LOW, upgradedG35.thinkingStyle);
    }
}
