package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import local.rb112.beerender.BeeDisplayPlan;
import local.rb112.beerender.BeeRenderProbe;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.RenderItem;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static local.rb112.beerender.BeeRenderProbe.require;

/** Test-only access to the actual GUI mesh branch, not a replica of model, UV, or layer drawing. */
public final class BeeDisplayMatrix {
    public static final String ENABLE_PROPERTY = "rb112.beeRenderProbe.displayMatrix";
    private static final int GRAY = 24, MATTE = GRAY * 0x010101, ROW = 96, TILE = 88;
    private static final String COLUMNS = "bee\tvariant\tworld_textures\tpreview_textures\tslot_textures"
            + "\tworld_pixels\tpreview_pixels\tunion\tshape_delta\trgb_delta\tworld_w\tworld_h\tpreview_w\tpreview_h"
            + "\tworld_calm_delta\tpreview_calm_delta\tuv_vertices\tslot_pixels\tjar_pixels\tempty_pixels\tjar_delta\tegg_pixels";
    private static final String ASSETS = "resourcefulbees:item/";

    private BeeDisplayMatrix() {}

    public static BeeDisplayPlan preflight(Path profile) throws IOException {
        BeeDisplayPlan plan = BeeDisplayPlan.read(profile.resolve(BeeDisplayPlan.FILE_NAME));
        Set<String> registered = new TreeSet<>();
        BeeContent.definitions().forEach(bee -> registered.add(bee.id().toString()));
        plan.verifyRegistered(registered);
        return plan;
    }

    public static void capture(Minecraft mc, BeeDisplayPlan plan) throws IOException {
        Path root = mc.mcDataDir.toPath();
        BufferedImage sheet = new BufferedImage(662, (plan.rows + 1) * ROW, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = sheet.createGraphics();
        List<String> rows = new ArrayList<>();
        rows.add(COLUMNS);
        graphics.setColor(new Color(MATTE));
        graphics.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        graphics.setColor(Color.WHITE);
        graphics.drawString("Species / state", 10, 36);
        graphics.drawString("Ingredient / filled jar / empty jar / egg", 181, 36);
        graphics.drawString("World / GUI mesh", 481, 36);
        RenderManager manager = mc.getRenderManager();
        boolean shadows = manager.isRenderShadow();
        manager.setRenderShadow(false);
        int line = 1;
        try (Trace trace = new Trace(mc.getTextureManager(), plan.watchedTextures)) {
            for (BeeDisplayPlan.Bee row : plan.bees) {
                String species = row.species;
                Sample calmWorld = null, calmPreview = null;
                boolean stingerControl = row.variants.contains("stung");
                for (String variant : row.variants) {
                    boolean wrongUv = BeeDisplayPlan.UV_CONTROL.equals(variant);
                    EntityResourcefulBee world = bee(mc, species, variant, false);
                    EntityResourcefulBee display = bee(mc, species, variant, true);
                    Render<EntityResourcefulBee> actual = manager.getEntityRenderObject(world);
                    require(actual instanceof RenderResourcefulBee && actual == manager.<EntityResourcefulBee>getEntityRenderObject(display),
                            "Not the same registered renderer: " + species);
                    RenderResourcefulBee renderer = (RenderResourcefulBee) actual;
                    // Fresh model before its first draw; leave registered geometry and actual atlas intact.
                    RenderResourcefulBee preview = wrongUv ? new RenderResourcefulBee(manager, display.definition()) : renderer;
                    int uvVertices = wrongUv ? BeeDisplayUvControl.mirrorIron(preview.getMainModel()) : 0;
                    boolean checkStinger = stingerControl && ("calm".equals(variant) || "stung".equals(variant));
                    Sample worldFrame = mesh(mc, trace, () -> manager.renderEntity(world, 0, 0, 0, 0F, .25F, true));
                    if (checkStinger) stinger(renderer, world.hasStung(), species + "/world");
                    Sample previewFrame = mesh(mc, trace, () -> preview.renderPreview(display, .25F));
                    if (checkStinger) stinger(preview, display.hasStung(), species + "/preview");
                    boolean calm = "calm".equals(variant);
                    if (calm) { calmWorld = worldFrame; calmPreview = previewFrame; }
                    require(calmWorld != null && calmPreview != null, "Calm control must precede variants");
                    Slots slots = calm ? slots(mc, trace, bee(mc, species, variant, true), row) : null;
                    int[] pair = compare(worldFrame.image, previewFrame.image);
                    rows.add(String.join("\t", species, variant, String.join(",", worldFrame.textures),
                            String.join(",", previewFrame.textures), slots == null ? "-" : String.join(",", slots.textures),
                            ints(worldFrame.covered, previewFrame.covered, pair[0], pair[1], pair[2],
                                    worldFrame.bounds.width, worldFrame.bounds.height, previewFrame.bounds.width, previewFrame.bounds.height,
                                    compare(calmWorld.image, worldFrame.image)[2], compare(calmPreview.image, previewFrame.image)[2], uvVertices),
                            slots == null ? "-1\t-1\t-1\t-1\t-1" : slots.counts()));
                    int y = line++ * ROW;
                    graphics.drawString(species + " / " + variant, 10, y + 44);
                    Rectangle crop = worldFrame.bounds.isEmpty() ? previewFrame.bounds : previewFrame.bounds.isEmpty()
                            ? worldFrame.bounds : worldFrame.bounds.union(previewFrame.bounds);
                    crop.grow(5, 5);
                    crop = crop.intersection(new Rectangle(worldFrame.image.getWidth(), worldFrame.image.getHeight()));
                    if (!crop.isEmpty()) {
                        paint(graphics, worldFrame.image.getSubimage(crop.x, crop.y, crop.width, crop.height), 459, y + 4, TILE);
                        paint(graphics, previewFrame.image.getSubimage(crop.x, crop.y, crop.width, crop.height), 553, y + 4, TILE);
                    }
                    if (slots != null) for (int i = 0; i < slots.images.length; i++) paint(graphics, slots.images[i], 187 + i * 60, y + 24, 48);
                }
            }
        } finally {
            manager.setRenderShadow(shadows);
            graphics.dispose();
        }
        Files.write(root.resolve("bee-display-observations.tsv"), rows, StandardCharsets.UTF_8);
        require(ImageIO.write(sheet, "PNG", root.resolve("bee-display-contact.png").toFile()), "No PNG writer");
    }

    private static EntityResourcefulBee bee(Minecraft mc, String species, String variant, boolean preview) {
        EntityResourcefulBee bee = BeeRenderProbe.makeBee(mc, species, "baby".equals(variant));
        int id = bee.getEntityId();
        GuiEntityPreview.prepare(bee);
        if (!preview) bee.setEntityId(id);
        bee.setAnger("angry".equals(variant) ? 400 : 0);
        bee.setHasNectar("nectar".equals(variant));
        bee.setHasStung("stung".equals(variant));
        require((bee.getAnger() > 0) == "angry".equals(variant) && bee.hasNectar() == "nectar".equals(variant)
                && bee.hasStung() == "stung".equals(variant), "Unapplied variant " + species + "/" + variant);
        return bee;
    }

    private static void stinger(RenderResourcefulBee renderer, boolean hidden, String context) {
        ModelRenderer bone = renderer.getMainModel().boxList.stream().filter(part -> "stinger".equals(part.boxName))
                .findFirst().orElseThrow(() -> new AssertionError("Missing authored stinger bone: " + context));
        require(bone.isHidden == hidden, "Stinger pose did not follow the entity state: " + context);
    }

    private static Sample mesh(Minecraft mc, Trace trace, Runnable draw) {
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        BufferedImage frame = BeeRenderProbe.captureFramebuffer(mc, GRAY, () -> {
            mc.entityRenderer.disableLightmap();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.enableTexture2D();
            GlStateManager.disableLighting();
            GlStateManager.disableFog();
            GlStateManager.disableBlend();
            GlStateManager.enableDepth();
            GlStateManager.depthFunc(GL11.GL_LEQUAL);
            GlStateManager.depthMask(true);
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
            GlStateManager.color(1F, 1F, 1F, 1F);
            trace.record(draw);
        });
        return new Sample(frame, trace.read());
    }

    private static Slots slots(Minecraft mc, Trace trace, EntityResourcefulBee bee, BeeDisplayPlan.Bee row) {
        ResourceLocation id = bee.definition().id();
        ItemBeeJar jar = BeeContainers.jar();
        ItemStack filled = jar.displayJar(id, bee.definition().jarColor());
        ItemStack empty = new ItemStack(jar);
        Item eggItem = BeeContent.egg(id);
        require(eggItem != null && id.equals(ItemBeeJar.species(filled)) && !ItemBeeJar.hasCapturedBee(filled), "Bad item inputs: " + id);
        ItemStack egg = new ItemStack(eggItem);
        RenderItem renderer = mc.getRenderItem();
        itemModel(mc, filled, "bee_jar_filled", "bee_face", id);
        itemModel(mc, empty, "bee_jar_empty", null, id);
        itemModel(mc, egg, "bee_spawn_egg", "bee_spawn_egg_wings", id);
        tint(mc, filled, 1, row.jarColor, id);
        tint(mc, egg, 0, row.eggColor, id);
        ScaledResolution size = new ScaledResolution(mc);
        int factor = size.getScaleFactor();
        int y = 24;
        int[] x = {24, 56, 88, 120};
        Framebuffer target = new Framebuffer(mc.displayWidth, mc.displayHeight, true);
        require(target.framebufferObject > 0 && (x[3] + 17) * factor < mc.displayWidth && (y + 17) * factor < mc.displayHeight,
                "Physical GUI viewport is too small");
        float c = GRAY / 255F;
        target.setFramebufferColor(c, c, c, 1F);
        target.framebufferClear();
        target.bindFramebuffer(true);
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        try {
            mc.entityRenderer.disableLightmap();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            mc.entityRenderer.setupOverlayRendering();
            trace.record(() -> GuiEntityPreview.draw(mc, x[0], y, bee));
            Set<String> textures = trace.read();
            RenderHelper.enableGUIStandardItemLighting();
            renderer.renderItemAndEffectIntoGUI(filled, x[1], y);
            renderer.renderItemAndEffectIntoGUI(empty, x[2], y);
            renderer.renderItemAndEffectIntoGUI(egg, x[3], y);
            BufferedImage[] images = new BufferedImage[x.length];
            for (int i = 0; i < x.length; i++) images[i] = readSlot(x[i] * factor, mc.displayHeight - (y + 16) * factor, 16 * factor);
            // Leave a generous clear guard around the 16 logical px viewport on this otherwise empty patch.
            BufferedImage margin = readSlot((x[0] - 5) * factor, mc.displayHeight - (y + 21) * factor, 26 * factor);
            for (int rowY = 0; rowY < margin.getHeight(); rowY++) for (int column = 0; column < margin.getWidth(); column++) {
                if (column / factor < 5 || column / factor >= 21 || rowY / factor < 5 || rowY / factor >= 21) {
                    require(rgb(margin, column, rowY) == MATTE, "Ingredient escaped the GUI slot: " + id);
                }
            }
            require(GL11.glGetError() == GL11.GL_NO_ERROR, "GL error during real item/ingredient draws: " + id);
            return new Slots(images, textures);
        } finally {
            RenderHelper.disableStandardItemLighting();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            target.deleteFramebuffer();
            mc.getFramebuffer().bindFramebuffer(true);
        }
    }

    private static BufferedImage readSlot(int x, int y, int span) {
        ByteBuffer pixels = BufferUtils.createByteBuffer(span * span * 4);
        GL11.glReadPixels(x, y, span, span, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
        BufferedImage image = new BufferedImage(span, span, BufferedImage.TYPE_INT_RGB);
        for (int i = 0; i < span * span; i++) {
            int p = i * 4;
            image.setRGB(i % span, span - 1 - i / span, (pixels.get(p) & 255) << 16 | (pixels.get(p + 1) & 255) << 8 | (pixels.get(p + 2) & 255));
        }
        return image;
    }

    private static void itemModel(Minecraft mc, ItemStack stack, String layer0, String layer1, ResourceLocation bee) {
        RenderItem renderer = mc.getRenderItem();
        IBakedModel model = renderer.getItemModelWithOverrides(stack, mc.world, mc.player);
        require(model != renderer.getItemModelMesher().getModelManager().getMissingModel(), "Missing " + layer0 + " for " + bee);
        Map<Integer, Set<String>> sprites = new LinkedHashMap<>();
        for (BakedQuad quad : model.getQuads(null, null, 0L)) {
            sprites.computeIfAbsent(quad.getTintIndex(), unused -> new TreeSet<>()).add(quad.getSprite().getIconName());
        }
        Set<String> expected = new TreeSet<>(Arrays.asList(ASSETS + layer0));
        if (layer1 != null) expected.add(ASSETS + layer1);
        Set<String> seen = new TreeSet<>();
        sprites.values().forEach(seen::addAll);
        require(expected.equals(seen) && (layer1 == null || java.util.Collections.singleton(ASSETS + layer1).equals(sprites.get(1))),
                "Unexpected baked item sprites/layers for " + bee + ": " + sprites);
    }

    private static void tint(Minecraft mc, ItemStack stack, int layer, String expected, ResourceLocation bee) {
        int actual = mc.getItemColors().colorMultiplier(stack, layer);
        require("rainbow".equals(expected) ? actual >= 0 && actual <= 0xffffff
                : actual == Integer.parseInt(expected.substring(1), 16), "Wrong item layer tint for " + bee + ": " + actual);
    }

    /** union, silhouette XOR and RGB differences over 2/255 (per corresponding pixel, not a palette hash). */
    private static int[] compare(BufferedImage a, BufferedImage b) {
        int union = 0, shape = 0, color = 0;
        for (int y = 0; y < a.getHeight(); y++) for (int x = 0; x < a.getWidth(); x++) {
            int av = rgb(a, x, y), bv = rgb(b, x, y);
            boolean ac = av != MATTE, bc = bv != MATTE;
            if (ac || bc) union++;
            if (ac != bc) shape++;
            if (differs(av, bv)) color++;
        }
        return new int[]{union, shape, color};
    }

    private static boolean differs(int a, int b) {
        for (int shift = 0; shift <= 16; shift += 8) if (Math.abs((a >> shift & 255) - (b >> shift & 255)) > 2) return true;
        return false;
    }

    private static int rgb(BufferedImage image, int x, int y) { return image.getRGB(x, y) & 0xffffff; }

    private static String ints(int... values) {
        String[] parts = new String[values.length];
        for (int i = 0; i < values.length; i++) parts[i] = Integer.toString(values[i]);
        return String.join("\t", parts);
    }

    private static void paint(Graphics2D g, BufferedImage image, int x, int y, int size) {
        double ratio = (double) size / Math.max(image.getWidth(), image.getHeight());
        int w = (int) Math.round(image.getWidth() * ratio), h = (int) Math.round(image.getHeight() * ratio);
        g.drawImage(image, x + (size - w) / 2, y + (size - h) / 2, w, h, null);
    }

    private static final class Sample {
        final BufferedImage image;
        final Set<String> textures;
        final Rectangle bounds;
        final int covered;

        Sample(BufferedImage image, Set<String> textures) {
            this.image = image;
            this.textures = textures;
            int minX = image.getWidth(), minY = image.getHeight(), maxX = -1, maxY = -1, count = 0;
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) if (rgb(image, x, y) != MATTE) {
                minX = Math.min(minX, x); minY = Math.min(minY, y); maxX = Math.max(maxX, x); maxY = Math.max(maxY, y);
                count++;
            }
            covered = count;
            bounds = count == 0 ? new Rectangle() : new Rectangle(minX, minY, maxX - minX + 1, maxY - minY + 1);
            require(count == 0 || minX > 1 && minY > 1 && maxX < image.getWidth() - 2 && maxY < image.getHeight() - 2,
                    "Matched camera clipped the specimen: " + bounds);
        }
    }

    private static final class Slots {
        final BufferedImage[] images;
        final Set<String> textures;

        Slots(BufferedImage[] images, Set<String> textures) { this.images = images; this.textures = textures; }
        String counts() {
            return ints(covered(images[0]), covered(images[1]), covered(images[2]), compare(images[1], images[2])[2], covered(images[3]));
        }
        private static int covered(BufferedImage image) {
            int count = 0;
            for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) if (rgb(image, x, y) != MATTE) count++;
            return count;
        }
    }

    /** Observe access to the real uploaded texture object; do not replace the underlying pixels or GL IDs. */
    private static final class Trace implements AutoCloseable {
        private final TextureManager manager;
        private final Map<ResourceLocation, ITextureObject> originals = new LinkedHashMap<>();
        private final Set<String> seen = new LinkedHashSet<>();
        private boolean active;

        Trace(TextureManager manager, Set<String> paths) {
            this.manager = manager;
            try {
                for (String path : paths) {
                    ResourceLocation id = new ResourceLocation("resourcefulbees", "textures/entity/" + path + ".png");
                    if (manager.getTexture(id) == null) require(manager.loadTexture(id, new SimpleTexture(id)), "Missing source atlas " + id);
                    ITextureObject original = manager.getTexture(id);
                    require(original instanceof SimpleTexture, "Unexpected texture object for " + id);
                    originals.put(id, original);
                    require(manager.loadTexture(id, new ITextureObject() {
                        @Override public void loadTexture(IResourceManager unused) {} // Already uploaded by the real texture manager.
                        @Override public void setBlurMipmap(boolean blur, boolean mipmap) { original.setBlurMipmap(blur, mipmap); }
                        @Override public void restoreLastBlurMipmap() { original.restoreLastBlurMipmap(); }
                        @Override public int getGlTextureId() {
                            if (active) seen.add(path);
                            return original.getGlTextureId();
                        }
                    }), "Could not observe texture " + id);
                }
            } catch (RuntimeException | Error failure) {
                close();
                throw failure;
            }
        }

        void record(Runnable action) {
            seen.clear();
            active = true;
            try { action.run(); } finally { active = false; }
        }

        Set<String> read() { return new TreeSet<>(seen); }

        @Override public void close() {
            originals.forEach((id, original) -> require(manager.loadTexture(id, original), "Could not restore " + id));
        }
    }
}
