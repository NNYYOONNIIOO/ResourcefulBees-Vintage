package com.teamresourceful.resourcefulbees.data;

import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import static org.junit.Assert.*;

public class R93HoneyScreenOverlayDataTest {
    private static final String PNG = "textures/block/honey/custom_honey_underwater.png";
    private static final ResourceLocation DEFAULT = new ResourceLocation("resourcefulbees", PNG);

    @Test public void bundlesBothByteIdenticalDonorPngsAtTheirPhysicalPaths() throws Exception {
        assertPng("textures/block/honey/honey_underwater.png", "aaa7a18debc922e1ca4ad554fbd4f7522a46a53d35903146bdcf3e5d8302afd5");
        assertPng(PNG, "9a1a4343f09c3b29d5ec588686e7842d16300dad7aa580e93ac17fd3d128d8ba");
        assertNull(getClass().getResource("/assets/resourcefulbees/block/honey/honey_underwater"));
    }

    private void assertPng(String path, String expectedSha) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = getClass().getResourceAsStream("/assets/resourcefulbees/" + path)) {
            assertNotNull("overlay must be in the output resources: " + path, in);
            byte[] buffer = new byte[256];
            for (int count; (count = in.read(buffer)) != -1; ) digest.update(buffer, 0, count);
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format("%02x", b & 0xff));
        assertEquals(expectedSha, hex.toString());
    }

    @Test public void customDefinitionKeepsItsRawOverrideAndOtherwiseUsesTheDonorDefault() throws Exception {
        assertEquals(DEFAULT, load("{}").screenOverlay);
        assertEquals(DEFAULT, load("{\"rendering\":{\"color\":\"red\"}}").screenOverlay);
        assertEquals(new ResourceLocation("packname", "raw/honey/dive"),
                load("{\"rendering\":{\"color\":\"red\",\"overlay\":\"packname:raw/honey/dive\"}}").screenOverlay);
    }

    private static HoneyDefinition.Liquid load(String fluid) throws Exception {
        // Use the real bundled index and replace only one definition in memory.
        byte[] definition = ("{\"resourcefulbees:bottle/v1\":{},\"resourcefulbees:fluid/v1\":" + fluid + "}")
                .getBytes(StandardCharsets.UTF_8);
        ResourceLocation id = new ResourceLocation("resourcefulbees", "rainbow");
        BundledDefaults replaced = BundledDefaults.load(path -> path.endsWith("/default_honey/Rainbow.json")
                ? new ByteArrayInputStream(definition) : BundledDefaults.class.getResourceAsStream(path));
        return HoneyDefinition.load(replaced, id).liquid;
    }
}
