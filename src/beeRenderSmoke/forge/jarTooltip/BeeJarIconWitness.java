package local.rb112.jarTooltip;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.IResource;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static local.rb112.jarTooltip.BeeJarIconPixels.SIDE;
import static local.rb112.jarTooltip.BeeJarTooltipProbe.require;

/** Observer of the real GuiInventory's main-framebuffer item draw; never sets an atlas frame or renders a substitute jar. */
final class BeeJarIconWitness {
    private static final int FILLED_SLOT = BeeJarCaptureZhCn.Sample.COAL.output;
    private static final int EMPTY_SLOT = BeeJarCaptureZhCn.EMPTY_SLOT;
    private static final int BLANK_SLOT = 7;
    private static final String PREFIX = "resourcefulbees:item/";
    private static final String EMPTY = "bee_jar_empty", BODY = "bee_jar_filled", FACE = "bee_face";
    private final ByteBuffer pixels = BufferUtils.createByteBuffer(SIDE * SIDE * 4);
    private final boolean[] seen = new boolean[4];
    private final JsonArray frames = new JsonArray();
    private final JsonObject proof = new JsonObject();
    private int framesRead;
    private int[][] filledExpected;
    private int[] emptyExpected;
    private long start;

    JsonObject receipt() { return proof; }
    boolean complete() { return frames.size() == seen.length; }

    void capture(Minecraft mc, GuiInventory screen, ItemStack[] jars, Path evidence, float delta) throws IOException {
        require(new ScaledResolution(mc).getScaleFactor() == 1 && OpenGlHelper.isFramebufferEnabled()
                        && GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING) == mc.getFramebuffer().framebufferObject,
                "expected the main 1:1 inventory framebuffer");
        Slot filled = slot(mc, screen, FILLED_SLOT), empty = slot(mc, screen, EMPTY_SLOT), blank = slot(mc, screen, BLANK_SLOT);
        require(blank.getStack().isEmpty() && mc.player.inventory.getItemStack().isEmpty()
                        && ItemStack.areItemStacksEqual(jars[FILLED_SLOT], filled.getStack())
                        && ItemStack.areItemStacksEqual(jars[EMPTY_SLOT], empty.getStack()), "captured inventory changed");
        if (filledExpected == null) {
            prepare(mc, filled.getStack(), empty.getStack());
            proof.addProperty("filled_stack", filled.getStack().serializeNBT().toString());
            proof.addProperty("empty_stack", empty.getStack().serializeNBT().toString());
            proof.addProperty("filled_slot", FILLED_SLOT);
            proof.addProperty("empty_slot", EMPTY_SLOT);
            proof.addProperty("blank_slot", BLANK_SLOT);
        }
        require(System.nanoTime() - start <= TimeUnit.SECONDS.toNanos(16), "did not see all four natural jar phases");
        // Feed a pointer outside the slots to the stock screen, as the tooltip lane does for a hover.
        // No custom item draw: GuiContainer.drawSlot calls RenderItem with the actual synced stacks.
        screen.drawScreen(0, 0, delta);
        BufferedImage background = readSlot(mc, screen, blank);
        BufferedImage emptyImage = readSlot(mc, screen, empty);
        BufferedImage filledImage = readSlot(mc, screen, filled);
        int emptyDiff = BeeJarIconPixels.differences(emptyImage, background, emptyExpected);
        int matched = BeeJarIconPixels.matchingFrame(filledImage, background, filledExpected);
        if (++framesRead == 1) {
            write(background, evidence, "icon-background");
            write(emptyImage, evidence, "icon-empty");
        }
        proof.addProperty("frames_read", framesRead);
        proof.addProperty("empty_differences", emptyDiff);
        if (emptyDiff != 0 || matched < 0) {
            write(filledImage, evidence, "icon-unmatched");
            write(emptyImage, evidence, "icon-empty-unmatched");
            throw new IllegalStateException("inventory sprite mismatch: empty differences=" + emptyDiff + ", joint frame=" + matched);
        }
        if (!seen[matched]) {
            write(filledImage, evidence, "icon-frame-" + matched);
            frames.add(matched);
            seen[matched] = true;
        }
    }

    private void prepare(Minecraft mc, ItemStack filled, ItemStack empty) throws IOException {
        checkModel(mc, empty, EMPTY, null);
        checkModel(mc, filled, BODY, FACE);
        int tint = mc.getItemColors().colorMultiplier(filled, 1) & 0xffffff;
        require(tint == BeeJarCaptureZhCn.COAL_TINT && mc.getItemColors().colorMultiplier(filled, 0) == -1,
                "captured Coal Bee tint must apply only to the face");
        emptyExpected = BeeJarIconPixels.composite(asset(mc, EMPTY, 1)[0], null, -1);
        int[][] body = asset(mc, BODY, 4), face = asset(mc, FACE, 4);
        filledExpected = new int[seen.length][];
        for (int i = 0; i < seen.length; i++) filledExpected[i] = BeeJarIconPixels.composite(body[i], face[i], tint);
        proof.add("frames", frames);
        proof.addProperty("tint", tint);
        start = System.nanoTime();
    }

    private static Slot slot(Minecraft mc, GuiInventory screen, int index) {
        Slot slot = screen.inventorySlots.getSlotFromInventory(mc.player.inventory, index);
        require(slot != null && slot.isEnabled(), "missing hotbar slot " + index);
        return slot;
    }

    private static int[][] asset(Minecraft mc, String path, int frames) throws IOException {
        ResourceLocation location = new ResourceLocation("resourcefulbees", "textures/item/" + path + ".png");
        try (IResource resource = mc.getResourceManager().getResource(location)) {
            return BeeJarIconPixels.frames(ImageIO.read(resource.getInputStream()), frames);
        }
    }

    private static void checkModel(Minecraft mc, ItemStack stack, String base, String overlay) {
        IBakedModel model = mc.getRenderItem().getItemModelWithOverrides(stack, mc.world, mc.player);
        require(!model.isBuiltInRenderer() && !model.isGui3d(), "expected a generated jar model");
        TextureAtlasSprite layer0 = mc.getTextureMapBlocks().getAtlasSprite(PREFIX + base);
        TextureAtlasSprite layer1 = overlay == null ? null : mc.getTextureMapBlocks().getAtlasSprite(PREFIX + overlay);
        require(layer0.getIconName().equals(PREFIX + base) && (layer1 == null ||
                (layer1.getIconName().equals(PREFIX + overlay) && layer1.getFrameCount() == 4 && layer0.getFrameCount() == 4)),
                "wrong loaded jar sprites");
        boolean renderedBase = false, renderedFace = false;
        for (BakedQuad quad : model.getQuads(null, null, 0L)) {
            if (quad.getTintIndex() == 0 && quad.getSprite() == layer0) renderedBase = true;
            else if (quad.getTintIndex() == 1 && quad.getSprite() == layer1) renderedFace = true;
            else throw new IllegalStateException("unexpected jar quad: " + quad.getSprite().getIconName());
        }
        require(renderedBase && renderedFace == (layer1 != null), "wrong baked sprite/tint-index binding");
    }

    private BufferedImage readSlot(Minecraft mc, GuiInventory screen, Slot slot) {
        int x = screen.getGuiLeft() + slot.xPos, y = screen.getGuiTop() + slot.yPos;
        require(x >= 0 && y >= 0 && x + SIDE <= mc.displayWidth && y + SIDE <= mc.displayHeight, "slot outside framebuffer");
        pixels.clear();
        GL11.glReadPixels(x, mc.displayHeight - y - SIDE, SIDE, SIDE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        BufferedImage image = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB);
        for (int r = 0; r < SIDE; r++) for (int c = 0; c < SIDE; c++) {
            int p = ((SIDE - 1 - r) * SIDE + c) * 4;
            image.setRGB(c, r, ((pixels.get(p) & 255) << 16) | ((pixels.get(p + 1) & 255) << 8) | (pixels.get(p + 2) & 255));
        }
        return image;
    }

    private static void write(BufferedImage image, Path dir, String name) throws IOException {
        require(ImageIO.write(image, "PNG", dir.resolve(name + ".png").toFile()), "no PNG writer");
    }
}
