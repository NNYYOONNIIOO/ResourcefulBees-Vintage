package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.Vec3d;
import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class LegacyBeeModelTest {
    @Test public void mysticMaterialBeesBakeDistinctBackPiecesInsteadOfEmptyCrystalBones() throws Exception {
        Set<String> ornaments = new HashSet<>(Arrays.asList("portal", "sapling", "leaf", "sunburst", "billet", "flame",
                "eldritch_eye", "dense_core", "lantern", "visor", "cut_shield", "cog", "infinity_loop"));
        int crystals = 0, count = 0;
        Path configs = Paths.get("mystic-star/config/resourcefulbees/bees/mystic");
        try (DirectoryStream<Path> files = Files.newDirectoryStream(configs, "*.json")) {
            for (Path file : files) {
                String name = file.getFileName().toString().replace(".json", "");
                String path = "geckolib/models/mystic_" + name + ".geo.json";
                assertNull(getClass().getResource("/assets/resourcefulbees/" + path));
                SimpleReloadableResourceManager manager = new SimpleReloadableResourceManager(new MetadataSerializer());
                BeeModelResourcePackTest.Pack pack = new BeeModelResourcePackTest.Pack("external").put(
                        new ResourceLocation("resourcefulbees", path), new String(Files.readAllBytes(
                                Paths.get("mystic-star/resources/resourcefulbees", path)), StandardCharsets.UTF_8));
                manager.reloadResources(Collections.singletonList(pack));
                LegacyBeeModel base = new LegacyBeeModel(new ResourceLocation("resourcefulbees", "mystic_" + name),
                        new ResourceLocation("resourcefulbees", "bee"), Collections.emptySet(), () -> manager);
                LegacyBeeModel model = base.selectedGeometry();
                assertTrue(model != base);
                assertPng("mystic/" + name, model.textureWidth, model.textureHeight);
                assertPng("mystic/" + name + "_angry", model.textureWidth, model.textureHeight);
                int backPieces = 0;
                for (ModelRenderer bone : model.boxList) {
                    if ("crystals".equals(bone.boxName)) crystals++;
                    else if (!ornaments.remove(bone.boxName)) continue;
                    assertTrue(name, visibleCubes(bone) > 3);
                    backPieces++;
                }
                assertEquals(name, 1, backPieces);
                count++;
            }
        }
        assertEquals(26, count);
        assertEquals(13, crystals);
        assertTrue(ornaments.toString(), ornaments.isEmpty());
        try (InputStream stream = resource("textures/entity/mystic/infinity_glow.png")) {
            assertNotNull(stream);
            BufferedImage mask = ImageIO.read(stream);
            assertTrue((mask.getRGB(38, 36) >>> 24) > 0);
            assertEquals(0, mask.getRGB(0, 0) >>> 24);
        }
    }

    @Test
    public void mushroomDecorationsDoNotChangeJeiFraming() {
        ResourceLocation fly = new ResourceLocation("resourcefulbees", "bee");
        LegacyBeeModel moss = new LegacyBeeModel(new ResourceLocation("resourcefulbees", "flower_moss"), fly);
        BeePreviewFrame base = new LegacyBeeModel(new ResourceLocation("resourcefulbees", "base"), fly).previewFrame;
        assertEquals(4, visibleCubes(part(moss, "mushroom")));
        assertEquals(base.span(), moss.previewFrame.span(), 0.001F);
        assertEquals(base.centerX(), moss.previewFrame.centerX(), 0.001F);
        assertEquals(base.centerY(), moss.previewFrame.centerY(), 0.001F);
    }

    @Test
    public void bothDragonHornsStartInsideTheHeadAndExtendAboveIt() {
        LegacyBeeModel model = new LegacyBeeModel(new ResourceLocation("resourcefulbees", "dragon"),
                new ResourceLocation("resourcefulbees", "bee"));
        ModelRenderer horns = part(model, "horns");
        ModelRenderer dragon = part(model, "dragon");
        ModelBox head = part(model, "torso").childModels.get(0).cubeList.get(0);
        double cos = Math.cos(horns.rotateAngleX), sin = Math.sin(horns.rotateAngleX);
        assertEquals(2, horns.childModels.size());
        for (ModelRenderer mesh : horns.childModels) {
            ModelBox box = mesh.cubeList.get(0);
            assertTrue(box.posX1 >= head.posX1 && box.posX2 <= head.posX2);
            for (float z : new float[]{box.posZ1, box.posZ2}) {
                double y0 = dragon.rotationPointY + horns.rotationPointY - z * sin;
                double rootZ = dragon.rotationPointZ + horns.rotationPointZ + z * cos + box.posY2 * sin;
                assertTrue(rootZ >= head.posZ1 && rootZ <= head.posZ2);
                assertTrue(y0 + box.posY2 * cos >= head.posY1);
                assertTrue(y0 + box.posY2 * cos <= head.posY2);
                assertTrue(y0 + box.posY1 * cos < head.posY1);
            }
        }
    }

    @Test
    public void originalDefaultBeeGeometryAndFlyTracksBakeWithoutFallbacks() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        Set<ResourceLocation> checked = new HashSet<>();
        for (ResourceLocation id : defaults.ids(BundledDefaults.Kind.BEE)) {
            BeeDefinition bee = BeeDefinition.load(defaults, id);
            assertNotNull("Original bee texture missing: " + id, getClass().getResource(
                    "/assets/resourcefulbees/textures/entity/" + bee.texture() + ".png"));
            if (checked.add(bee.model())) new LegacyBeeModel(bee.model(), bee.animation());
            for (BeeDefinition.Layer layer : bee.layers()) {
                assertNotNull("Layer missing: " + id, getClass().getResource(
                        "/assets/resourcefulbees/textures/entity/" + layer.texture() + ".png"));
            }
        }
        assertEquals(6, checked.size());
    }

    @Test
    public void developerAndSupporterBeesBakeTheirOriginalGeometryAndEggModels() throws Exception {
        BundledDefaults defaults = BundledDefaults.load(true, true);
        checkExtraAssets(defaults, "kitten_bee", "kitten", "kitten/bee", true);
        checkExtraAssets(defaults, "oreo_bee", "base", "oreo/oreo_bee", true);
        checkExtraAssets(defaults, "yeti_bee", "yeti", "yeti/yeti_bee", true);
        checkExtraAssets(defaults, "abbee_bee", "bunny", "abbee/bee", false);
        assertPng("custom_nectar", 64, 64);
        assertNull(resource("textures/entity/custom_nectar_angry.png"));
    }

    @Test
    public void routesOnlyTheSelectedBonesOwnCubesOutOfTheOrdinaryTree() {
        String cube = "{\"origin\":[0,0,0],\"size\":[1,1,1],\"uv\":[0,0]}";
        JsonParser json = new JsonParser();
        JsonObject geometry = json.parse("{\"description\":{\"texture_width\":32,\"texture_height\":16},\"bones\":["
                + "{\"name\":\"body\"},"
                + "{\"name\":\"target\",\"parent\":\"body\",\"cubes\":[" + cube + "]},"
                + "{\"name\":\"child\",\"parent\":\"target\",\"cubes\":[" + cube + "]},"
                + "{\"name\":\"sibling\",\"parent\":\"body\",\"cubes\":[" + cube + "]}]}").getAsJsonObject();
        JsonObject animation = json.parse("{\"animation.bee.fly\":{\"animation_length\":1,\"bones\":{}}}").getAsJsonObject();
        LegacyBeeModel model = new LegacyBeeModel(geometry, animation,
                new HashSet<>(Arrays.asList("target", "body", "missing")));
        assertTrue(model.hasReplacement("target"));
        assertFalse(model.hasReplacement("body"));
        assertFalse(model.hasReplacement("missing"));
        assertFalse(model.hasReplacement("child"));
        assertEquals(Collections.singletonList(part(model, "child")), part(model, "target").childModels);
        assertEquals(2L, visibleCubes(part(model, "body")));
        assertEquals(3L, model.boxList.stream().filter(part -> !part.cubeList.isEmpty()).count());
    }

    @Test
    public void shippedEnchantmentsDetachSevenCrystalsWithoutChangingTheAtlas() throws Exception {
        BundledDefaults defaults = BundledDefaults.load();
        for (String ore : new String[]{"diamond", "emerald", "lapis", "redstone"}) {
            BeeDefinition bee = BeeDefinition.load(defaults, new ResourceLocation("resourcefulbees", ore + "_bee"));
            BeeDefinition.Layer glint = bee.layers().stream()
                    .filter(layer -> layer.effect() == BeeDefinition.Layer.Effect.ENCHANTED).findFirst().get();
            assertEquals("crystals", glint.bone());
            LegacyBeeModel stock = new LegacyBeeModel(bee.model(), bee.animation());
            LegacyBeeModel routed = new LegacyBeeModel(bee.model(), bee.animation(), Collections.singleton(glint.bone()));
            assertEquals(7, visibleCubes(part(stock, "crystals")));
            assertEquals(0, visibleCubes(part(routed, "crystals")));
            assertEquals(stock.boxList.size(), routed.boxList.size());
            assertPng(glint.texture(), routed.textureWidth, routed.textureHeight);
        }
    }

    @Test
    public void enchantedScrollUsesThePinnedSingleGlobalClock() {
        long phase = EnchantedBeeMaterial.glintPhase(12345);
        assertEquals(49380L, phase);
        assertEquals(-49380F / 110000F, EnchantedBeeMaterial.glintOffsetU(phase), 0F);
        assertEquals(19380F / 30000F, EnchantedBeeMaterial.glintOffsetV(phase), 0F);
        assertEquals(0F, EnchantedBeeMaterial.glintOffsetU(110000), 0F);
        assertEquals(0F, EnchantedBeeMaterial.glintOffsetV(30000), 0F);
    }

    private static ModelRenderer part(LegacyBeeModel model, String name) {
        return model.boxList.stream().filter(part -> name.equals(part.boxName)).findFirst().get();
    }

    private static int visibleCubes(ModelRenderer part) {
        int count = part.cubeList.size();
        if (part.childModels != null) for (ModelRenderer child : part.childModels) count += visibleCubes(child);
        return count;
    }

    private void checkExtraAssets(BundledDefaults defaults, String id, String model, String texture,
                                  boolean hasAngryPng) throws Exception {
        BeeDefinition bee = BeeDefinition.load(defaults, new ResourceLocation("resourcefulbees", id));
        assertEquals(new ResourceLocation("resourcefulbees", model), bee.model());
        assertEquals(new ResourceLocation("resourcefulbees", "bee"), bee.animation());
        assertEquals(texture, bee.texture());
        LegacyBeeModel baked = new LegacyBeeModel(bee.model(), bee.animation());
        assertEquals(64, baked.textureWidth);
        assertEquals(64, baked.textureHeight);
        assertPng(texture, baked.textureWidth, baked.textureHeight);
        if (hasAngryPng) assertPng(texture + "_angry", baked.textureWidth, baked.textureHeight);
        else assertNull(resource("textures/entity/" + texture + "_angry.png"));
        try (InputStream stream = resource("models/item/" + id + "_spawn_egg.json")) {
            assertNotNull(id, stream);
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                ModelBlock egg = ModelBlock.deserialize(reader);
                assertEquals(new ResourceLocation("minecraft", "item/generated"), egg.getParentLocation());
                assertEquals("resourcefulbees:item/bee_spawn_egg", egg.resolveTextureName("layer0"));
                assertEquals("resourcefulbees:item/bee_spawn_egg_wings", egg.resolveTextureName("layer1"));
            }
        }
    }

    private void assertPng(String path, int width, int height) throws Exception {
        try (InputStream stream = resource("textures/entity/" + path + ".png")) {
            assertNotNull(path, stream);
            BufferedImage texture = ImageIO.read(stream);
            assertEquals(path, width, texture.getWidth());
            assertEquals(path, height, texture.getHeight());
        }
    }

    private InputStream resource(String path) throws java.io.IOException {
        if (path.startsWith("textures/entity/mystic/")) {
            return Files.newInputStream(Paths.get("mystic-star/resources/resourcefulbees", path));
        }
        return getClass().getResourceAsStream("/assets/resourcefulbees/" + path);
    }

    @Test
    public void usesSignedFaceUvAndOutwardWindingWithoutInventingMissingFaces() {
        ModelRenderer renderer = new ModelRenderer(new ModelBase() {}, 0, 0).setTextureSize(64, 32);
        FaceUvBox cube = new FaceUvBox(renderer, 1, 2, 3, new float[] {2, 3, 4}, 0, false,
                new JsonParser().parse("{\"north\":{\"uv\":[12,8],\"uv_size\":[-2,3]}}").getAsJsonObject());
        TexturedQuad[] faces = cube.quads();
        assertEquals(1, faces.length);
        Vec3d a = faces[0].vertexPositions[0].vector3D;
        Vec3d b = faces[0].vertexPositions[1].vector3D;
        Vec3d c = faces[0].vertexPositions[2].vector3D;
        assertTrue(b.subtract(a).crossProduct(c.subtract(a)).z < 0);
        assertEquals(10F / 64, faces[0].vertexPositions[0].texturePositionX, 0F);
        assertEquals(12F / 64, faces[0].vertexPositions[1].texturePositionX, 0F);
        assertEquals(11F / 32, faces[0].vertexPositions[2].texturePositionY, 0F);
    }
}
