package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class BeeModelResourcePackTest {
    private static final ResourceLocation SLIME = id("geckolib/models/slime.geo.json");
    private static final ResourceLocation ORE = id("geckolib/models/ore.geo.json");
    private static final ResourceLocation FLY = id("geckolib/animations/bee.animation.json");

    @Test public void activePackRebakesDrawnGeometryAndExistingPreviewBoundsThenRestoresStock() throws IOException {
        SimpleReloadableResourceManager resources = manager();
        Pack base = new Pack("bundled").put(SLIME, bundled(SLIME)).put(ORE, bundled(ORE));
        Pack lower = new Pack("lower").put(SLIME, tallTorso(10));
        Pack higher = new Pack("geometry override").put(SLIME, tallTorso(14)).put(FLY, "invalid animation, not in scope");
        resources.reloadResources(Collections.singletonList(base));
        LegacyBeeModel icy = model("slime", resources);
        LegacyBeeModel slimy = model("slime", resources);
        LegacyBeeModel coal = model("ore", resources);
        BeePreviewFrame frame = icy.previewFrame;
        float originalY = frame.centerY();
        assertTrue(frame.valid());
        assertSame(icy, icy.selectedGeometry());
        assertSame(coal, coal.selectedGeometry());
        assertEquals(7F, torsoHeight(icy), 0F);

        resources.reloadResources(Arrays.asList(base, lower, higher));
        // GUI can be first after reload: its existing bounds handle must see the same bake as a subsequent draw.
        assertNotEquals("Preview still measures the bundled mesh", originalY, frame.centerY(), 0F);
        LegacyBeeModel tall = icy.selectedGeometry();
        assertNotSame(icy, tall);
        assertEquals(14F, torsoHeight(tall), 0F);
        assertEquals(14F, torsoHeight(slimy.selectedGeometry()), 0F);
        assertSame(coal, coal.selectedGeometry());
        assertSame(tall, icy.selectedGeometry());
        assertEquals(tall.previewFrame.centerY(), frame.centerY(), 0F);
        assertEquals(0, lower.opens(SLIME));
        assertEquals(1, higher.opens(SLIME));
        assertEquals(1, higher.closes(SLIME));
        assertEquals(0, higher.opens(FLY));

        resources.reloadResources(Arrays.asList(base, lower, higher));
        assertSame("Identical data after reload must not replace existing display lists", tall, icy.selectedGeometry());
        assertEquals(2, higher.opens(SLIME));
        assertEquals(2, higher.closes(SLIME));
        resources.reloadResources(Collections.singletonList(base));
        assertSame(icy, icy.selectedGeometry());
        assertEquals(7F, torsoHeight(icy.selectedGeometry()), 0F);
        assertEquals(originalY, frame.centerY(), 0F);
        assertSame(coal, coal.selectedGeometry());

        resources.reloadResources(Arrays.asList(base, higher));
        LegacyBeeModel reapplied = icy.selectedGeometry();
        assertNotSame("Discarded mesh must not be reused after reacquiring the resource", tall, reapplied);
        assertEquals(14F, torsoHeight(reapplied), 0F);
        assertEquals(reapplied.previewFrame.centerY(), frame.centerY(), 0F);
    }

    @Test public void malformedAndCyclicAssetsFallBackWithoutPoisoningOtherManagersOrFutureReload() throws IOException {
        SimpleReloadableResourceManager resources = manager(), other = manager();
        LegacyBeeModel icy = model("slime", resources), switched = model("slime", other);
        assertSame(icy, icy.selectedGeometry()); // no matching client resource, use the packaged mesh
        Pack good = new Pack("good").put(SLIME, tallTorso(14));
        resources.reloadResources(Collections.singletonList(good));
        assertEquals(14F, torsoHeight(icy.selectedGeometry()), 0F);
        assertSame(switched, switched.selectedGeometry());

        Pack malformed = new Pack("broken JSON").put(SLIME, "{");
        resources.reloadResources(Collections.singletonList(malformed));
        assertSame(icy, icy.selectedGeometry());
        assertSame(icy, icy.selectedGeometry());
        assertEquals(1, malformed.opens(SLIME));
        assertEquals(1, malformed.closes(SLIME));
        JsonObject cycle = bundled(SLIME);
        bone(cycle, "torso").addProperty("parent", "torso");
        Pack illegal = new Pack("parent cycle").put(SLIME, cycle);
        resources.reloadResources(Collections.singletonList(illegal));
        assertSame(icy, icy.selectedGeometry());
        assertEquals(1, illegal.closes(SLIME));

        resources.reloadResources(Collections.singletonList(good));
        assertEquals(14F, torsoHeight(icy.selectedGeometry()), 0F);
        assertSame(switched, switched.selectedGeometry());
    }

    private static SimpleReloadableResourceManager manager() {
        return new SimpleReloadableResourceManager(new MetadataSerializer());
    }

    private static LegacyBeeModel model(String model, SimpleReloadableResourceManager manager) {
        return new LegacyBeeModel(id(model), id("bee"), Collections.emptySet(), () -> manager);
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }

    private static float torsoHeight(LegacyBeeModel mesh) {
        ModelRenderer torso = mesh.boxList.stream().filter(part -> "torso".equals(part.boxName)).findFirst().get();
        ModelBox box = torso.childModels.get(0).cubeList.get(0);
        return box.posY2 - box.posY1;
    }

    private static JsonObject tallTorso(int height) throws IOException {
        JsonObject asset = bundled(SLIME);
        bone(asset, "torso").getAsJsonArray("cubes").get(0).getAsJsonObject().getAsJsonArray("size")
                .set(1, new JsonPrimitive(height));
        return asset;
    }

    private static JsonObject bone(JsonObject asset, String name) {
        for (JsonElement e : asset.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonArray("bones")) {
            JsonObject bone = e.getAsJsonObject();
            if (name.equals(bone.get("name").getAsString())) return bone;
        }
        throw new AssertionError("No bone " + name);
    }

    private static JsonObject bundled(ResourceLocation id) throws IOException {
        String path = "/assets/" + id.getResourceDomain() + "/" + id.getResourcePath();
        try (InputStream asset = BeeModelResourcePackTest.class.getResourceAsStream(path)) {
            assertNotNull(path, asset);
            return new JsonParser().parse(new InputStreamReader(asset, StandardCharsets.UTF_8)).getAsJsonObject();
        }
    }

    // Actual Forge 1.12 fallback/priority/reload logic, with only the pack bytes supplied in memory.
    private static final class Pack implements IResourcePack {
        final String name;
        final Map<ResourceLocation, byte[]> assets = new HashMap<>();
        final Map<ResourceLocation, Integer> opened = new HashMap<>(), closed = new HashMap<>();

        Pack(String name) { this.name = name; }
        Pack put(ResourceLocation id, JsonObject asset) { return put(id, asset.toString()); }
        Pack put(ResourceLocation id, String asset) {
            assets.put(id, asset.getBytes(StandardCharsets.UTF_8));
            return this;
        }
        int opens(ResourceLocation id) { return opened.getOrDefault(id, 0); }
        int closes(ResourceLocation id) { return closed.getOrDefault(id, 0); }

        @Override public InputStream getInputStream(ResourceLocation id) throws FileNotFoundException {
            if (!resourceExists(id)) throw new FileNotFoundException(id.toString());
            opened.merge(id, 1, Integer::sum);
            return new ByteArrayInputStream(assets.get(id)) {
                @Override public void close() { closed.merge(id, 1, Integer::sum); }
            };
        }

        @Override public boolean resourceExists(ResourceLocation id) { return assets.containsKey(id); }
        @Override public Set<String> getResourceDomains() { return Collections.singleton("resourcefulbees"); }
        @Override public <T extends IMetadataSection> T getPackMetadata(MetadataSerializer metadata, String name) { return null; }
        @Override public BufferedImage getPackImage() { return null; }
        @Override public String getPackName() { return name; }
    }
}
