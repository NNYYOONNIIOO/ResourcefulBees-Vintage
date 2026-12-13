package com.teamresourceful.resourcefulbees.client;

import com.google.common.io.ByteStreams;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.Variant;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

import static org.junit.Assert.*;

public class LegacyColonyAssetsTest {
    private static final String DOMAIN = "resourcefulbees";
    private static final String CONTROLLER = "block/colony_controller";
    private static final String ACCELERATOR_ART = "block/waxed_machine_block";
    private static final String CASING = "block/centrifuge/casing";
    private static final String LOCATOR = "item/bee_locator";
    private static final String CARD = "item/energy_cap_upgrade";
    private static final String RADIUS = "item/t2_nest_upgrade";
    private static final String ROUTE = "gui/sprites/beepedia/hive";
    private static final String BEE = "item/bee_face";

    @Test
    public void originalControllerModelServesBothNormalAndInventory() throws IOException {
        assertEquals(id(CONTROLLER), normalModel("colony_controller"));
        assertEquals(id(CONTROLLER), model("item/colony_controller").getParentLocation());
        assertOriginal("main", "models/" + CONTROLLER + ".json");
        ModelBlock controller = model(CONTROLLER);
        assertEquals(new ResourceLocation("minecraft:block/cube_all"), controller.getParentLocation());
        BufferedImage panel = texture(controller, "#all", CONTROLLER);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) assertEquals(255, panel.getRGB(x, y) >>> 24);
        }
        assertEquals(png(CASING).getRGB(0, 0), panel.getRGB(0, 0));
        assertEquals(png(LOCATOR).getRGB(7, 6), panel.getRGB(7, 6));
    }

    @Test
    public void threeUpgradesUseDistinctDrawnTilesOnTheOriginalCardFrame() throws IOException {
        BufferedImage card = png(CARD);
        BufferedImage radius = upgrade("radius", card);
        BufferedImage route = upgrade("route", card);
        BufferedImage bee = upgrade("bee", card);
        // Anchor each badge to a nontransparent pixel in its named upstream glyph source.
        assertEquals(png(RADIUS).getRGB(7, 3), radius.getRGB(7, 6));
        int green = png(ROUTE).getRGB(41, 13);
        assertEquals(green, route.getRGB(6, 7));
        assertEquals(green, route.getRGB(9, 8)); // arrowhead, below the shaft
        assertNotEquals(green, route.getRGB(5, 8));
        assertEquals(png(BEE).getRGB(7, 8), bee.getRGB(7, 5));
        assertNotEquals(radius.getRGB(7, 6), route.getRGB(7, 6));
        assertNotEquals(route.getRGB(7, 6), bee.getRGB(7, 6));
        assertNotEquals(bee.getRGB(7, 6), radius.getRGB(7, 6));
    }

    @Test
    public void acceleratorNormalReusesTheShippedCubeAndHasNoItemModel() throws IOException {
        assertEquals(id(ACCELERATOR_ART), normalModel("accelerator"));
        assertOriginal("generated", "models/" + ACCELERATOR_ART + ".json");
        ModelBlock model = model(ACCELERATOR_ART);
        assertEquals(new ResourceLocation("minecraft:block/cube_all"), model.getParentLocation());
        texture(model, "#all", ACCELERATOR_ART);
        assertNull(getClass().getResource(assetPath("models/item/accelerator.json")));
    }

    @Test
    public void allDonorTexturesStillShipByteForByte() throws IOException {
        for (String source : new String[] { CASING, LOCATOR, CARD, RADIUS, ROUTE, BEE, ACCELERATOR_ART }) {
            assertOriginal("main", "textures/" + source + ".png");
        }
    }

    private static BufferedImage upgrade(String name, BufferedImage original) throws IOException {
        String path = "item/colony_" + name + "_upgrade";
        ModelBlock model = model(path);
        assertEquals(new ResourceLocation("minecraft:item/generated"), model.getParentLocation());
        BufferedImage png = texture(model, "#layer0", path);
        for (int y = 0; y < 16; y++) {
            for (int x = 0; x < 16; x++) {
                if (x >= 5 && x < 11 && y >= 4 && y < 11) continue;
                int argb = original.getRGB(x, y);
                // Ignore color channels of zero-alpha pixels.
                assertEquals(path + " frame at " + x + "," + y, argb >>> 24 == 0 ? 0 : argb,
                        png.getRGB(x, y) >>> 24 == 0 ? 0 : png.getRGB(x, y));
            }
        }
        return png;
    }

    private static BufferedImage texture(ModelBlock model, String key, String path) throws IOException {
        assertEquals(id(path).toString(), model.resolveTextureName(key));
        BufferedImage png = png(path);
        assertEquals(path, 16, png.getWidth());
        assertEquals(path, 16, png.getHeight());
        return png;
    }

    private static BufferedImage png(String path) throws IOException {
        try (InputStream in = resource("textures/" + path + ".png")) {
            BufferedImage png = ImageIO.read(in);
            assertNotNull(path, png);
            return png;
        }
    }

    private static ResourceLocation normalModel(String name) throws IOException {
        try (Reader reader = reader("blockstates/" + name + ".json")) {
            ModelBlockDefinition state = ModelBlockDefinition.parseFromReader(reader, id(name));
            List<Variant> variants = state.getVariant("normal").getVariantList();
            assertEquals(1, variants.size());
            return variants.get(0).getModelLocation();
        }
    }

    private static ModelBlock model(String path) throws IOException {
        try (Reader reader = reader("models/" + path + ".json")) {
            return ModelBlock.deserialize(reader);
        }
    }

    private static Reader reader(String path) {
        return new InputStreamReader(resource(path), StandardCharsets.UTF_8);
    }

    private static void assertOriginal(String scope, String path) throws IOException {
        try (InputStream packed = resource(path)) {
            byte[] original = Files.readAllBytes(Paths.get("upstream", "26.3", scope, "assets", DOMAIN, path));
            assertArrayEquals(path, original, ByteStreams.toByteArray(packed));
        }
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation(DOMAIN, path);
    }

    private static String assetPath(String path) {
        return "/assets/" + DOMAIN + "/" + path;
    }

    private static InputStream resource(String path) {
        InputStream stream = LegacyColonyAssetsTest.class.getResourceAsStream(assetPath(path));
        assertNotNull(path, stream);
        return stream;
    }
}
