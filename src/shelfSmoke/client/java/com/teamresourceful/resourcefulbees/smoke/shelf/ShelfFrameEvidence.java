package com.teamresourceful.resourcefulbees.smoke.shelf;

import com.teamresourceful.resourcefulbees.registry.ShelfContent;
import com.teamresourceful.resourcefulbees.shelf.BlockWaxedShelf;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockModelShapes;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.glu.GLU;
import xy177.farmersfuturedelight.client.AquaAcrobaticsWaterCompat;
import xy177.farmersfuturedelight.client.model.WaterloggedPlantBakedModel;

import javax.imageio.ImageIO;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntPredicate;

import static com.teamresourceful.resourcefulbees.smoke.shelf.ShelfClientProbe.POS;
import static com.teamresourceful.resourcefulbees.smoke.shelf.ShelfClientProbe.View;
import static com.teamresourceful.resourcefulbees.smoke.shelf.ShelfClientProbe.report;
import static com.teamresourceful.resourcefulbees.smoke.shelf.ShelfClientProbe.require;

/** Checks the real baked model and samples an actual rendered chunk + TESR frame (before the hand/HUD). */
final class ShelfFrameEvidence {
    private static final String SHELF_SPRITE = "resourcefulbees:block/waxed_shelf";
    private final Path directory;
    private final Map<View, BufferedImage> frames = new EnumMap<>(View.class);
    private ModelResourceLocation key;
    private List<BakedQuad> dryBody;
    private Rectangle[] areas;

    ShelfFrameEvidence(Path directory) throws IOException {
        this.directory = Files.createDirectory(directory);
    }

    boolean hasFrame(View view) { return frames.containsKey(view); }

    void capture(Minecraft client, RenderWorldLastEvent event, View view, IBlockState state) throws IOException {
        Projection project = new Projection(client, event.getPartialTicks());
        // 26.3 NORTH front: lip z=11/16, recess z=13/16, slot centers at x=.8125/.5/.1875, y=.5.
        // Interior rectangles deliberately omit the slot edges and shelf silhouette.
        Rectangle[] current = {project.area(.8125, .50, .75, .11, .11),
                project.area(.5, .50, .75, .07, .11), project.area(.1875, .50, .75, .11, .11),
                project.area(.5, .875, .6875, .18, .05)};
        if (areas == null) areas = current;
        else require(Arrays.equals(areas, current), "Camera/viewport changed between frames: " + Arrays.toString(current));

        int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        BufferedImage image;
        try {
            image = ScreenShotHelper.createScreenshot(client.displayWidth, client.displayHeight, client.getFramebuffer());
        } finally {
            GlStateManager.bindTexture(bound);
        }
        for (Rectangle rect : areas) {
            require(new Rectangle(0, 0, image.getWidth(), image.getHeight()).contains(rect) && rect.width >= 8 && rect.height >= 8,
                    "Probe area outside or too small in framebuffer: " + rect);
        }
        ImageIO.write(image, "PNG", directory.resolve(view.name().toLowerCase(Locale.ROOT) + ".png").toFile());
        frames.put(view, image);
        verifyModel(client, view, state);
    }

    private void verifyModel(Minecraft client, View view, IBlockState state) throws IOException {
        BlockWaxedShelf shelf = ShelfContent.SHELF;
        IBlockState actual = shelf.getActualState(state, client.world, POS);
        IBlockState extended = shelf.getExtendedState(actual, client.world, POS);
        BlockModelShapes shapes = client.getBlockRendererDispatcher().getBlockModelShapes();
        ModelResourceLocation current = shapes.getBlockStateMapper().getVariants(shelf).get(actual);
        require(new ModelResourceLocation(ShelfContent.ID, "facing=north,powered=false,side_chain=unconnected").equals(current),
                "Unexpected Forge state mapper key: " + current);
        if (key == null) key = current;
        require(key.equals(current), "Wet bit changed the shelf model key");
        IBakedModel model = client.getBlockRendererDispatcher().getModelForState(actual);
        require(model instanceof WaterloggedPlantBakedModel, "FFD did not wrap the actual baked shelf model: " + model);
        require(shelf.canRenderInLayer(state, BlockRenderLayer.SOLID), "Shelf body did not enter the SOLID pass");
        require(shelf.canRenderInLayer(state, BlockRenderLayer.TRANSLUCENT) == view.wet, "Unexpected translucent scheduling for " + view);
        List<BakedQuad> solid = quads(model, extended, BlockRenderLayer.SOLID);
        require(solid.size() == 16 && solid.stream().allMatch(q -> SHELF_SPRITE.equals(q.getSprite().getIconName())),
                "Expected 16 faces from the original waxed shelf sprite, got " + solid.size());
        if (dryBody == null) {
            dryBody = solid;
            requirePlane(solid, EnumFacing.NORTH, 0, 4, 11);
            requirePlane(solid, EnumFacing.NORTH, 12, 16, 11);
            requirePlane(solid, EnumFacing.NORTH, 4, 12, 13);
            requirePlane(solid, EnumFacing.SOUTH, 0, 16, 16);
        } else {
            for (int i = 0; i < solid.size(); i++) {
                require(dryBody.get(i).getFace() == solid.get(i).getFace()
                        && Arrays.equals(dryBody.get(i).getVertexData(), solid.get(i).getVertexData()), "Water or contents changed waxed shelf geometry/UVs");
            }
        }
        // FFD's wrapper supplies the fluid quads; only ask for layers the chunk renderer actually schedules.
        List<BakedQuad> water = view.wet ? quads(model, extended, BlockRenderLayer.TRANSLUCENT) : Collections.emptyList();
        if (view.wet) {
            String still = AquaAcrobaticsWaterCompat.stillTexture();
            String flowing = AquaAcrobaticsWaterCompat.flowingTexture();
            for (BakedQuad quad : water) {
                String sprite = quad.getSprite().getIconName();
                require((still.equals(sprite) || flowing.equals(sprite)) && quad.hasTintIndex(), "Unexpected fluid layer quad: " + sprite);
                require(client.getBlockColors().colorMultiplier(extended, client.world, POS, quad.getTintIndex()) != -1,
                        "Contained water has no client color handler");
            }
            require(water.stream().anyMatch(q -> q.getFace() == EnumFacing.UP)
                    && water.stream().anyMatch(q -> q.getFace() == EnumFacing.NORTH), "Missing exposed top/front fluid quads");
        }
        report(view + ": " + current + "; solid=" + solid.size() + "; translucent=" + water.size()
                + "; " + (view.wet ? "level-0 water" : "no fluid") + "; " + (view.stocked ? "display stacks [2,empty,4]" : "empty tile")
                + "; " + frames.get(view).getWidth() + "x" + frames.get(view).getHeight());
    }

    private static List<BakedQuad> quads(IBakedModel model, IBlockState state, BlockRenderLayer layer) {
        ForgeHooksClient.setRenderLayer(layer);
        try {
            List<BakedQuad> quads = new ArrayList<>(model.getQuads(state, null, 0));
            for (EnumFacing side : EnumFacing.values()) quads.addAll(model.getQuads(state, side, 0));
            return quads;
        } finally {
            ForgeHooksClient.setRenderLayer(null);
        }
    }

    private static void requirePlane(List<BakedQuad> quads, EnumFacing face, int minY, int maxY, int z) {
        float[] expected = {0, minY / 16F, z / 16F, 1, maxY / 16F, z / 16F};
        require(quads.stream().anyMatch(q -> q.getFace() == face && Arrays.equals(bounds(q), expected)),
                "Missing 26.3 shelf face " + face + " with bounds " + Arrays.toString(expected));
    }

    private static float[] bounds(BakedQuad quad) {
        float[] box = {1, 1, 1, 0, 0, 0};
        int[] data = quad.getVertexData();
        int stride = quad.getFormat().getIntegerSize();
        for (int vertex = 0; vertex < 4; vertex++) for (int axis = 0; axis < 3; axis++) {
            float coordinate = Float.intBitsToFloat(data[vertex * stride + axis]);
            box[axis] = Math.min(box[axis], coordinate);
            box[axis + 3] = Math.max(box[axis + 3], coordinate);
        }
        return box;
    }

    void verify() throws IOException {
        BufferedImage dry = frames.get(View.DRY_EMPTY), wet = frames.get(View.WET_EMPTY);
        BufferedImage stocked = frames.get(View.WET_STOCKED), drained = frames.get(View.DRAINED_STOCKED);
        Rectangle middle = areas[1];
        double wetChange = difference(dry, wet, middle);
        double stockedChange = difference(drained, stocked, middle);
        double afterDrain = difference(dry, drained, middle);
        double lipMatch = difference(dry, drained, areas[3]);
        IntPredicate blue = c -> b(c) > r(c) + 12 && b(c) > g(c) + 12;
        report(String.format(Locale.ROOT, "Framebuffer center: wet/dry %.1f%%, stocked wet/drained %.1f%%, drained/original dry %.1f%%; drained lip diff %.1f%%",
                100 * wetChange, 100 * stockedChange, 100 * afterDrain, 100 * lipMatch));
        require(wetChange > .30 && stockedChange > .30 && afterDrain < .03 && lipMatch < .03
                        && fraction(wet, middle, blue) > .50 && fraction(drained, middle, blue) < .03,
                "Framebuffer did not show water appearing and disappearing with the wet bit");

        // Water blends over the TESR. Compare each stocked slot to its own empty background;
        // redstone does not have to be dominantly red through the translucent water pass.
        assertMarkers(wet, stocked, "wet");
        assertMarkers(dry, drained, "drained");
        IntPredicate green = c -> g(c) > r(c) + 12 && g(c) > b(c) + 12;
        IntPredicate red = c -> r(c) > b(c) + 20 && r(c) > 2 * g(c);
        require(fraction(drained, areas[0], green) > .10 && fraction(drained, areas[2], red) > .10,
                "Drained framebuffer did not show emerald on the left and redstone on the right");
    }

    private void assertMarkers(BufferedImage empty, BufferedImage stocked, String phase) throws IOException {
        double left = difference(empty, stocked, areas[0]);
        // The water sprite animates between captures. Use a stronger threshold for
        // a false hit in the empty center than for item silhouettes under tinted water.
        double middle = difference(empty, stocked, areas[1], 32);
        double right = difference(empty, stocked, areas[2]);
        report(String.format(Locale.ROOT, "%s framebuffer changed pixels by slot: left %.1f%%, center %.1f%%, right %.1f%%",
                phase, 100 * left, 100 * middle, 100 * right));
        require(left > .15 && right > .15 && middle < .08, "Missing/misplaced front items in the " + phase + " framebuffer");
    }

    private static double difference(BufferedImage a, BufferedImage b, Rectangle area) {
        return difference(a, b, area, 18);
    }

    private static double difference(BufferedImage a, BufferedImage b, Rectangle area, int threshold) {
        return fraction(a, area, (x, y) -> {
            int c = a.getRGB(x, y), d = b.getRGB(x, y);
            return Math.max(Math.abs(r(c) - r(d)), Math.max(Math.abs(g(c) - g(d)), Math.abs(b(c) - b(d)))) > threshold;
        });
    }

    private static double fraction(BufferedImage image, Rectangle area, IntPredicate predicate) {
        return fraction(image, area, (x, y) -> predicate.test(image.getRGB(x, y)));
    }

    private static double fraction(BufferedImage image, Rectangle area, PixelPredicate predicate) {
        int hits = 0;
        for (int y = area.y; y < area.y + area.height; y++) for (int x = area.x; x < area.x + area.width; x++) {
            if (predicate.test(x, y)) hits++;
        }
        return hits / (double) (area.width * area.height);
    }

    private interface PixelPredicate { boolean test(int x, int y); }
    private static int r(int c) { return (c >> 16) & 255; }
    private static int g(int c) { return (c >> 8) & 255; }
    private static int b(int c) { return c & 255; }

    private static final class Projection {
        final FloatBuffer view = BufferUtils.createFloatBuffer(16), projection = BufferUtils.createFloatBuffer(16);
        final IntBuffer viewport = BufferUtils.createIntBuffer(16);
        final double eyeX, eyeY, eyeZ;
        final int height;

        Projection(Minecraft client, float partial) {
            GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, view);
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, projection);
            GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
            Entity camera = client.getRenderViewEntity();
            eyeX = camera.lastTickPosX + partial * (camera.posX - camera.lastTickPosX);
            eyeY = camera.lastTickPosY + partial * (camera.posY - camera.lastTickPosY);
            eyeZ = camera.lastTickPosZ + partial * (camera.posZ - camera.lastTickPosZ);
            height = client.displayHeight;
        }

        Rectangle area(double x, double y, double z, double halfWidth, double halfHeight) {
            FloatBuffer point = BufferUtils.createFloatBuffer(3);
            Rectangle result = null;
            for (double dx : new double[] {-halfWidth, halfWidth}) for (double dy : new double[] {-halfHeight, halfHeight}) {
                require(GLU.gluProject((float) (POS.getX() + x + dx - eyeX), (float) (POS.getY() + y + dy - eyeY),
                        (float) (POS.getZ() + z - eyeZ), view, projection, viewport, point), "Could not project shelf into the world frame");
                int px = Math.round(point.get(0)), py = height - 1 - Math.round(point.get(1));
                if (result == null) result = new Rectangle(px, py, 0, 0);
                else result.add(px, py);
            }
            return result;
        }
    }
}
