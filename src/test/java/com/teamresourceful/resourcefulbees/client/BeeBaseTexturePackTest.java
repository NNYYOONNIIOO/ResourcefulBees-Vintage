package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

import static org.junit.Assert.assertEquals;

public class BeeBaseTexturePackTest {
    private static final ResourceLocation ABBEE = texture("abbee/bee");
    private static final ResourceLocation ABBEE_ANGRY = texture("abbee/bee_angry");

    @Test public void anOptionalPackFeedsAnAngryTextureAndReloadRestoresFallback() {
        SimpleReloadableResourceManager resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        Pack base = new Pack("ordinary", ABBEE);
        Pack overlay = new Pack("user pack", ABBEE_ANGRY);
        RenderResourcefulBee.Texture abbee = new RenderResourcefulBee.Texture("abbee/bee");
        resources.reloadResources(Collections.singletonList(base));
        assertEquals(ABBEE, abbee.pick(true, () -> resources));
        assertEquals(0, base.opened);
        resources.reloadResources(Arrays.asList(base, overlay));
        assertEquals(ABBEE_ANGRY, abbee.pick(true, () -> resources));
        assertEquals(ABBEE_ANGRY, abbee.pick(true, () -> resources));
        assertEquals(1, overlay.opened);
        assertEquals(1, overlay.closed);
        assertEquals(ABBEE, abbee.pick(false, () -> { throw new AssertionError("calm should not probe the resource manager"); }));
        resources.reloadResources(Collections.singletonList(base));
        assertEquals(ABBEE, abbee.pick(true, () -> resources));
        resources.reloadResources(Arrays.asList(base, overlay));
        assertEquals(ABBEE_ANGRY, abbee.pick(true, () -> resources));
        assertEquals(2, overlay.opened);
        assertEquals(2, overlay.closed);
    }

    @Test public void aBundledAngryVariantWorksAndASeparateManagerKeepsItsOwnFallback() {
        ResourceLocation coal = texture("ores/coal/coal_bee"), angry = texture("ores/coal/coal_bee_angry");
        SimpleReloadableResourceManager bundled = new SimpleReloadableResourceManager(new MetadataSerializer());
        SimpleReloadableResourceManager other = new SimpleReloadableResourceManager(new MetadataSerializer());
        Pack normalPack = new Pack("normal", coal), angryPack = new Pack("bundled variant", angry);
        bundled.reloadResources(Arrays.asList(normalPack, angryPack));
        other.reloadResources(Collections.singletonList(normalPack));
        RenderResourcefulBee.Texture coalTexture = new RenderResourcefulBee.Texture("ores/coal/coal_bee");
        assertEquals(coal, coalTexture.pick(false, () -> bundled));
        assertEquals(angry, coalTexture.pick(true, () -> bundled));
        assertEquals(coal, coalTexture.pick(true, () -> other));
        assertEquals(angry, coalTexture.pick(true, () -> bundled));
        assertEquals(1, angryPack.opened);
    }

    @Test public void theDefaultTextureDoesNotGainAnAngryVariantFromThePack() throws Exception {
        ResourceLocation missing = texture("missing_texture"), angry = texture("missing_texture_angry");
        ResourceLocation bee = new ResourceLocation("resourcefulbees", "base_texture_test");
        BundledDefaults defaults = BundledDefaults.load();
        SimpleReloadableResourceManager resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        Pack ordinary = new Pack("ordinary fallback", missing), optional = new Pack("angry fallback variant", angry);
        resources.reloadResources(Arrays.asList(ordinary, optional));
        for (String fields : new String[]{"{}", "{\"texture\":null}"}) {
            BeeDefinition data = BeeDefinition.decode(defaults, bee, new JsonParser().parse(
                    "{\"resourcefulbees:rendering/v1\":" + fields + "}").getAsJsonObject());
            RenderResourcefulBee.Texture candidate = new RenderResourcefulBee.Texture(data);
            assertEquals(missing, candidate.pick(true, () -> { throw new AssertionError("default has no separate angry slot"); }));
            assertEquals(missing, candidate.pick(false, () -> resources));
            assertEquals(0, optional.opened);
        }
        BeeDefinition data = BeeDefinition.decode(defaults, bee, new JsonParser().parse(
                "{\"resourcefulbees:rendering/v1\":{\"texture\":\"missing_texture\"}}").getAsJsonObject());
        RenderResourcefulBee.Texture authored = new RenderResourcefulBee.Texture(data);
        assertEquals(missing, authored.pick(false, () -> resources));
        assertEquals(angry, authored.pick(true, () -> resources));
        assertEquals(1, optional.opened);
        resources.reloadResources(Collections.singletonList(ordinary));
        assertEquals(missing, authored.pick(true, () -> resources));
    }

    private static ResourceLocation texture(String path) {
        return new ResourceLocation("resourcefulbees", "textures/entity/" + path + ".png");
    }

    // The resource manager and reload notifications are vanilla; no image is generated or decoded for a path lookup.
    private static final class Pack implements IResourcePack {
        final String name;
        final ResourceLocation path;
        int opened, closed;

        Pack(String name, ResourceLocation path) { this.name = name; this.path = path; }

        @Override public InputStream getInputStream(ResourceLocation location) throws FileNotFoundException {
            if (!resourceExists(location)) throw new FileNotFoundException(location.toString());
            ++opened;
            return new ByteArrayInputStream(new byte[0]) {
                @Override public void close() { ++closed; }
            };
        }

        @Override public boolean resourceExists(ResourceLocation location) { return path.equals(location); }
        @Override public Set<String> getResourceDomains() { return Collections.singleton("resourcefulbees"); }
        @Override public <T extends IMetadataSection> T getPackMetadata(MetadataSerializer metadata, String name) { return null; }
        @Override public BufferedImage getPackImage() { return null; }
        @Override public String getPackName() { return name; }
    }
}
