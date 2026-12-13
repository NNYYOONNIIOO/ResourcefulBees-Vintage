package com.teamresourceful.resourcefulbees.shelf;

import com.google.common.hash.Hashing;
import com.google.common.io.ByteStreams;
import com.teamresourceful.resourcefulbees.registry.ShelfContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BlockPart;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.ModelBlockDefinition;
import net.minecraft.client.renderer.block.model.Variant;
import net.minecraft.client.renderer.block.model.multipart.Selector;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

import static com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf.FACING;
import static com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf.POWERED;
import static com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf.SIDE_CHAIN_PART;
import static org.junit.Assert.*;

public class WaxedShelfAssetsTest {
    @Test
    public void legacyMultipartSelectsTheBodyAndExactlyOnePanelInEveryState() throws IOException {
        Bootstrap.register();
        BlockWaxedShelf shelf = ShelfContent.SHELF;
        ModelBlockDefinition definition;
        try (Reader reader = resourceReader("blockstates/waxed_shelf.json")) {
            definition = ModelBlockDefinition.parseFromReader(reader, ShelfContent.ID);
        }
        assertTrue(definition.hasMultipartData());
        assertEquals(24, definition.getMultipartData().getSelectors().size());
        ResourceLocation body = blockModelId("waxed_shelf");
        for (IBlockState state : shelf.getBlockState().getValidStates()) {
            Set<ResourceLocation> models = new HashSet<>();
            int matched = 0;
            for (Selector selector : definition.getMultipartData().getSelectors()) {
                if (!selector.getPredicate(shelf.getBlockState()).apply(state)) continue;
                assertEquals(1, selector.getVariantList().getVariantList().size());
                Variant variant = selector.getVariantList().getVariantList().get(0);
                assertSame(state.getValue(FACING), variant.getRotation().rotateFace(EnumFacing.NORTH));
                models.add(variant.getModelLocation());
                matched++;
            }
            String panel = state.getValue(POWERED) ? state.getValue(SIDE_CHAIN_PART).getName() : "unpowered";
            assertEquals(state.toString(), 2, matched);
            assertTrue(state.toString(), models.contains(body));
            assertTrue(state.toString(), models.contains(blockModelId("waxed_shelf_" + panel)));
        }
    }

    @Test
    public void legacyModelsResolveOriginalTextureAndCoplanarFrontPanels() throws IOException {
        assertEquals(blockModelId("waxed_shelf_inventory"), model(new ResourceLocation("resourcefulbees:item/waxed_shelf")).getParentLocation());
        ModelBlock inventory = model(blockModelId("waxed_shelf_inventory"));
        ModelBlock body = model(blockModelId("waxed_shelf"));
        assertEquals(3, inventory.getElements().size());
        assertEquals(3, body.getElements().size());
        assertTrue(inventory.getElements().get(0).mapFaces.containsKey(EnumFacing.NORTH));
        assertFalse(body.getElements().get(0).mapFaces.containsKey(EnumFacing.NORTH));
        for (String panel : new String[] {"unpowered", "unconnected", "left", "center", "right"}) {
            ModelBlock model = model(blockModelId("waxed_shelf_" + panel));
            assertEquals("resourcefulbees:block/waxed_shelf", model.resolveTextureName("#all"));
            assertEquals("resourcefulbees:block/waxed_planks", model.resolveTextureName("#particle"));
            assertEquals(1, model.getElements().size());
            BlockPart face = model.getElements().get(0);
            assertEquals(13F, face.positionFrom.z, 0F);
            assertEquals(13F, face.positionTo.z, 0F);
            assertEquals(1, face.mapFaces.size());
            assertTrue(face.mapFaces.containsKey(EnumFacing.NORTH));
        }
    }

    @Test
    public void sourceShelfPngIsAvailableByteForByte() throws IOException {
        byte[] png;
        try (InputStream stream = resource("textures/block/waxed_shelf.png")) {
            png = ByteStreams.toByteArray(stream);
        }
        assertEquals("003b25bf7304f4364fd1a4e374fb4fce0f1394f4c3c3ea060930b67a8d2e46b5",
                Hashing.sha256().hashBytes(png).toString());
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
        assertNotNull(image);
        assertEquals(32, image.getWidth());
        assertEquals(32, image.getHeight());
    }

    private static ResourceLocation blockModelId(String name) {
        return new ResourceLocation("resourcefulbees", "block/" + name);
    }

    private static ModelBlock model(ResourceLocation id) throws IOException {
        assertEquals("resourcefulbees", id.getResourceDomain());
        try (Reader reader = resourceReader("models/" + id.getResourcePath() + ".json")) {
            return ModelBlock.deserialize(reader);
        }
    }

    private static Reader resourceReader(String path) {
        return new InputStreamReader(resource(path), StandardCharsets.UTF_8);
    }

    private static InputStream resource(String path) {
        InputStream resource = WaxedShelfAssetsTest.class.getResourceAsStream("/assets/resourcefulbees/" + path);
        assertNotNull(path, resource);
        return resource;
    }
}
