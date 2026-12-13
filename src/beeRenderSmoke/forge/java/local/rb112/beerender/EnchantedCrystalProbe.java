package local.rb112.beerender;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

import static local.rb112.beerender.BeeRenderProbe.EDGE;
import static local.rb112.beerender.BeeRenderProbe.require;

/** Black-box GPU probe. Every draw is the real Forge renderer and crystal/bee geometry. */
final class EnchantedCrystalProbe {
    static final String ENABLE_PROPERTY = "rb112.beeRenderProbe.enchanted";
    private static final ResourceLocation LEGACY_GLINT = new ResourceLocation("minecraft", "textures/misc/enchanted_item_glint.png");
    private static final String[] CRYSTALS = {"diamond", "emerald", "lapis", "redstone"};
    private static final int DARK = 24, LIGHT = 224;
    private static final int RED = 0xffc83418, GREEN = 0xff20c840, BLUE = 0xff1830c8;
    private static final float PARTIAL = .25F;
    private static final float DEPTH_EPSILON = .000002F;
    private static final float REAR_Z = -2F, SIDE_X = .53F;

    private final Minecraft mc;
    private final Path frames;
    private final List<String> rows = new ArrayList<>();
    private final EntityResourcefulBee coal;
    private final RenderResourcefulBee coalRenderer;

    private EnchantedCrystalProbe(Minecraft mc) throws IOException {
        this.mc = mc;
        frames = Files.createDirectory(mc.mcDataDir.toPath().resolve("enchanted-crystal-frames"));
        coal = BeeRenderProbe.makeBee(mc, "coal_bee", false);
        coalRenderer = registered(coal);
        rows.add("control\treference\tcovered\tdepth_writes\trgb_delta\tdepth_delta\tmask_delta"
                + "\tmatched_depth\tmatched_rgb_delta\treceded_depth\tadded_depth\tbrighter\ttransfer_errors\tstate_changes");
    }

    static void capture(Minecraft mc) throws IOException {
        EnchantedCrystalProbe probe = new EnchantedCrystalProbe(mc);
        OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
        mc.entityRenderer.enableLightmap();
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        try (Atlas lightmap = new Atlas(); Atlas glint = probe.load(LEGACY_GLINT)) {
            lightmap.fill(0xffffffff);
            RenderManager manager = mc.getRenderManager();
            boolean shadows = manager.isRenderShadow();
            manager.setRenderShadow(false);
            try {
                probe.run(glint, lightmap);
            } finally {
                manager.setRenderShadow(shadows);
            }
        }
        Files.write(mc.mcDataDir.toPath().resolve("enchanted-crystal-observations.tsv"), probe.rows, StandardCharsets.UTF_8);
    }

    private void run(Atlas glint, Atlas lightmap) throws IOException {
        // Zero the base atlas, not the model: a genuine independent crystal pass still renders.
        // Merely replaying an EQUAL overlay over the base draw cannot pass this test.
        try (Atlas base = load(texture(ore("coal")))) {
            base.fill(0);
            record("coal-isolated", null, () -> draw(coalRenderer, coal));
        }
        for (String ore : CRYSTALS) {
            EntityResourcefulBee bee = BeeRenderProbe.makeBee(mc, ore + "_bee", false);
            RenderResourcefulBee renderer = registered(bee);
            try (Atlas base = load(texture(ore(ore)))) {
                base.fill(0);
                Frame stock = record(ore + "-stock", null, () -> draw(renderer, bee));
                if (ore.equals("diamond")) {
                    EntityResourcefulBee baby = BeeRenderProbe.makeBee(mc, "diamond_bee", true);
                    record("diamond-baby", stock, () -> draw(registered(baby), baby));
                    diamond(bee, renderer, base, glint, lightmap, stock);
                }
            }
        }
    }

    private void diamond(EntityResourcefulBee bee, RenderResourcefulBee renderer, Atlas base, Atlas glint,
                         Atlas lightmap, Frame stock)
            throws IOException {
        Runnable draw = () -> draw(renderer, bee);
        Frame coalBefore = record("coal-before", null, () -> draw(coalRenderer, coal, -SIDE_X, 0));
        record("coal-immediate", coalBefore, () -> {
            draw(renderer, bee, SIDE_X, 0);
            // No raster, program, sampler or lightmap setup between these real entity draws.
            draw(coalRenderer, coal, -SIDE_X, 0);
        });

        // Substitute level 0 in-place, retaining both the resource identity and the texture name.
        // Black glint permits comparison despite the real moving clock; no production knob is used.
        try (Atlas mask = load(texture(ore("diamond") + "_glint"))) {
            glint.fill(0xff000000);
            Frame noGlint = record("diamond-no-glint", stock, draw);
            mask.fill(RED);
            Frame red = record("diamond-substrate-red", noGlint, draw);
            mask.fill(GREEN);
            record("diamond-substrate-green", red, draw);

            mask.fill(RED);
            glint.fill(0xffffffff);
            record("diamond-glint-white", DARK, red, false, Transfer.SHINE, draw);
            glint.fill(0xff000000);

            lightmap.fill(0xff404040);
            try {
                Frame dark = record("diamond-dark", DARK, red, false, Transfer.DARKEN, draw);
                glint.fill(0xffffffff);
                // The additive term must remain bright even when the lightmap reduces the substrate.
                record("diamond-dark-glint", DARK, dark, false, Transfer.SHINE, draw);
            } finally {
                glint.fill(0xff000000);
                lightmap.fill(0xffffffff);
            }
            bee.hurtTime = 5;
            try {
                record("diamond-hurt", DARK, red, false, Transfer.HURT, draw);
            } finally {
                bee.hurtTime = 0;
            }

            // Opaque base and ordinary passes may cover nearer fragments, but must not redraw
            // the crystal material at identical depth. Both use this very same registered renderer.
            base.fill(BLUE);
            record("diamond-opaque-base", red, draw);
            base.fill(0);
            try (Atlas nectar = load(texture("custom_nectar"))) {
                nectar.fill(0xffffffff);
                bee.setHasNectar(true);
                try {
                    record("diamond-ordinary-wet", red, draw);
                } finally {
                    bee.setHasNectar(false);
                }
            }

            // The rear witness is the same posed crystal geometry on the same projection. Only
            // camera-space Z is translated, so its silhouette is the front fixture's silhouette.
            mask.fill(GREEN);
            record("diamond-rear-alone", red, () -> draw(renderer, bee, 0, REAR_Z));
            mask.fill(RED & 0xffffff);
            Frame zero = record("diamond-alpha-zero", DARK, red, true, Transfer.NONE, draw);
            record("diamond-alpha-zero-light", LIGHT, zero, true, Transfer.NONE, draw);
            record("diamond-alpha-zero-occludes", DARK, zero, true, Transfer.NONE, () -> {
                draw.run();
                mask.fill(GREEN);
                draw(renderer, bee, 0, REAR_Z);
            });
            custom(bee);
            asymmetricAtlas(bee);
        } finally {
            glint.restore();
        }
    }

    private void custom(EntityResourcefulBee bee) throws IOException {
        // Use an existing 64x64 asset with a real _angry variant for the custom layer. Both
        // receive conspicuously different colors so a variant selection is observable.
        String texture = "icy/icy_bee";
        BundledDefaults defaults = BundledDefaults.load();
        RenderResourcefulBee neutral = fixture(defaults, texture, false);
        RenderResourcefulBee flags = fixture(defaults, texture, true);
        try (Atlas calm = load(texture(texture)); Atlas angry = load(texture(texture + "_angry"));
             Atlas angryBase = load(texture(ore("diamond") + "_angry"))) {
            calm.fill(RED);
            angry.fill(GREEN);
            angryBase.fill(0);
            Frame white = record("custom-neutral", null, () -> draw(neutral, bee));
            bee.setAnger(120);
            try {
                require(bee.getAnger() > 0, "Invalid angry fixture");
                record("custom-angry", white, () -> draw(neutral, bee));
            } finally {
                bee.setAnger(0);
            }
            bee.setHasNectar(true);
            try {
                require(bee.hasNectar(), "Invalid nectar fixture");
                record("custom-flags-wet", white, () -> draw(flags, bee));
            } finally {
                bee.setHasNectar(false);
            }
            record("custom-flags-dry", white, () -> draw(flags, bee));
        }
    }

    private void asymmetricAtlas(EntityResourcefulBee bee) throws IOException {
        String name = "icy/icy_bee";
        ResourceLocation id = texture(name);
        RenderResourcefulBee renderer = fixture(BundledDefaults.load(), name, false);
        Runnable draw = () -> draw(renderer, bee);
        // Same texel pattern on each atlas, with a period dividing both dimensions. The two
        // independently rescaled axes therefore sample exactly the original absolute texel.
        Frame square;
        try (TextureSwap ignored = new TextureSwap(id, 64, 64)) {
            square = record("uv-square", null, draw);
        }
        try (TextureSwap ignored = new TextureSwap(id, 32, 64)) {
            record("uv-half-width", square, draw);
        }
        try (TextureSwap ignored = new TextureSwap(id, 64, 32)) {
            record("uv-half-height", square, draw);
        }
    }

    private final class TextureSwap implements AutoCloseable {
        private final ResourceLocation id;
        private final TextureManager textures = mc.getTextureManager();
        private final ITextureObject original;
        private final DynamicTexture temporary;

        TextureSwap(ResourceLocation id, int width, int height) {
            this.id = id;
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            textures.bindTexture(id);
            original = textures.getTexture(id);
            temporary = new DynamicTexture(width, height);
            int[] image = temporary.getTextureData();
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int red = x % 8 < 4 ? 200 : 40;
                    int green = y % 8 < 4 ? 200 : 40;
                    image[y * width + x] = 0xff000040 | (red << 16) | (green << 8);
                }
            }
            temporary.updateDynamicTexture();
            require(textures.loadTexture(id, temporary), "Could not install temporary atlas " + id);
        }

        @Override
        public void close() {
            require(textures.loadTexture(id, original), "Could not restore atlas " + id);
            temporary.deleteGlTexture();
        }
    }

    private RenderResourcefulBee fixture(BundledDefaults defaults, String texture, boolean flags) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", "diamond_bee");
        JsonObject raw = defaults.definition(BundledDefaults.Kind.BEE, id).orElseThrow(AssertionError::new);
        JsonObject rendering = raw.getAsJsonObject("resourcefulbees:rendering/v1");
        JsonObject enchanted = rendering.getAsJsonArray("layers").get(0).getAsJsonObject();
        require("ENCHANTED".equals(enchanted.get("layerEffect").getAsString())
                && "crystals".equals(enchanted.get("bone").getAsString()), "Unexpected bundled Diamond descriptor");
        enchanted.addProperty("texture", texture);
        enchanted.addProperty("color", flags ? "#000000" : "#FFFFFF");
        enchanted.addProperty("isPollen", flags);
        // Only an omitted frequency defaults to 0; explicit values must be in [5, 100].
        float pulse = flags ? 12.5F : 0F;
        if (flags) enchanted.addProperty("pulseFrequency", pulse);
        else enchanted.remove("pulseFrequency");
        JsonArray layers = new JsonArray();
        layers.add(enchanted);
        rendering.add("layers", layers);
        BeeDefinition definition = BeeDefinition.decode(defaults, id, raw);
        List<BeeDefinition.Layer> decoded = definition.layers();
        require(decoded.size() == 1, "Custom Diamond fixture lost its enchanted layer during decoding (flags=" + flags + ")");
        BeeDefinition.Layer layer = decoded.get(0);
        require(layer.effect() == BeeDefinition.Layer.Effect.ENCHANTED && "crystals".equals(layer.bone())
                && texture.equals(layer.texture()) && layer.color().rgb() == (flags ? 0 : 0xffffff)
                && layer.pollen() == flags && layer.pulseFrequency() == pulse,
                "Custom Diamond fixture did not decode its authored crystal inputs (flags=" + flags + ")");
        return new RenderResourcefulBee(mc.getRenderManager(), definition);
    }

    private RenderResourcefulBee registered(EntityResourcefulBee bee) {
        Render<EntityResourcefulBee> renderer = mc.getRenderManager().getEntityRenderObject(bee);
        require(renderer instanceof RenderResourcefulBee, "Expected the actual registered bee renderer");
        return (RenderResourcefulBee) renderer;
    }

    private static String ore(String ore) {
        return "ores/" + ore + "/" + ore + "_bee";
    }

    private static ResourceLocation texture(String texture) {
        return new ResourceLocation("resourcefulbees", "textures/entity/" + texture + ".png");
    }

    private Atlas load(ResourceLocation id) {
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        mc.getTextureManager().bindTexture(id);
        require(mc.getTextureManager().getTexture(id) != TextureUtil.MISSING_TEXTURE, "Failed to load fixture texture " + id);
        return new Atlas();
    }

    private static void draw(RenderResourcefulBee renderer, EntityResourcefulBee bee) {
        draw(renderer, bee, 0, 0);
    }

    private static void draw(RenderResourcefulBee renderer, EntityResourcefulBee bee, float x, float z) {
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.translate(x, 0, z);
        GlStateManager.rotate(12, 1, 0, 0);
        GlStateManager.rotate(34, 0, 1, 0);
        try {
            renderer.doRender(bee, 0, 0, 0, 0, PARTIAL);
        } finally {
            GlStateManager.popMatrix();
        }
    }

    private void prepareCaller(boolean strictAlpha, boolean hurt) {
        OpenGlHelper.glUseProgram(0);
        OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
        mc.entityRenderer.enableLightmap();
        if (hurt) {
            // Start from the stock post-hurt lightmap mode. RenderLivingBase normalizes this
            // mode and the third texture's binding even for entities without our material.
            GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
            GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, OpenGlHelper.GL_COMBINE);
        }
        GlStateManager.setActiveTexture(OpenGlHelper.GL_TEXTURE2);
        // Vanilla's hurt cleanup resets this binding to zero. Other rows keep a deliberately
        // different binding on the third unit to detect leaking the material sampler.
        if (hurt) GlStateManager.bindTexture(0);
        else mc.getTextureManager().bindTexture(texture(ore("coal")));
        GlStateManager.disableTexture2D();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 48F, 96F);
        RenderHelper.disableStandardItemLighting();
        GlStateManager.enableTexture2D();
        GlStateManager.color(1F, 1F, 1F, 1F);
        GlStateManager.colorMask(true, true, true, true);
        GlStateManager.enableCull();
        GlStateManager.cullFace(GlStateManager.CullFace.BACK);
        GlStateManager.disableFog();
        GlStateManager.disableRescaleNormal();
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, strictAlpha ? .9F : .1F);
        GlStateManager.enableDepth();
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.depthMask(true);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                GL11.GL_ONE, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
    }

    private Frame record(String name, Frame reference, Runnable draw) throws IOException {
        return record(name, DARK, reference, false, Transfer.NONE, draw);
    }

    private Frame record(String name, int gray, Frame reference, boolean strictAlpha, Transfer transfer, Runnable draw)
            throws IOException {
        prepareCaller(strictAlpha, transfer == Transfer.HURT);
        FloatBuffer depth = BufferUtils.createFloatBuffer(EDGE * EDGE);
        String[] changes = new String[1];
        BufferedImage image = BeeRenderProbe.captureFramebuffer(mc, gray, () -> {
            Map<String, Object> before = state();
            draw.run();
            changes[0] = difference(before, state());
            GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
        });
        Frame frame = new Frame(name, image, depth);
        rows.add(frame.measure(gray, reference, transfer) + "\t" + changes[0]);
        require(ImageIO.write(image, "PNG", frames.resolve(name + ".png").toFile()), "No PNG writer");
        return frame;
    }

    private static Map<String, Object> state() {
        Map<String, Object> state = new LinkedHashMap<>();
        for (int cap : new int[]{GL11.GL_ALPHA_TEST, GL11.GL_BLEND, GL11.GL_CULL_FACE, GL11.GL_DEPTH_TEST,
                GL11.GL_FOG, GL11.GL_LIGHTING, GL11.GL_SCISSOR_TEST, GL11.GL_POLYGON_OFFSET_FILL}) {
            state.put("enabled_" + cap, GL11.glIsEnabled(cap));
        }
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        state.put("active_texture", active);
        state.put("client_active_texture", GL11.glGetInteger(GL13.GL_CLIENT_ACTIVE_TEXTURE));
        state.put("program", GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
        for (int param : new int[]{GL11.GL_ALPHA_TEST_FUNC, GL11.GL_DEPTH_FUNC, GL11.GL_CULL_FACE_MODE, GL11.GL_FRONT_FACE,
                GL11.GL_LIGHT_MODEL_TWO_SIDE, GL11.GL_MATRIX_MODE, GL11.GL_MODELVIEW_STACK_DEPTH, GL11.GL_PROJECTION_STACK_DEPTH,
                GL14.GL_BLEND_EQUATION, GL20.GL_BLEND_EQUATION_ALPHA, GL14.GL_BLEND_SRC_RGB, GL14.GL_BLEND_DST_RGB,
                GL14.GL_BLEND_SRC_ALPHA, GL14.GL_BLEND_DST_ALPHA}) {
            state.put("int_" + param, GL11.glGetInteger(param));
        }
        state.put("alpha_ref", GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF));
        state.put("depth_write", GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        state.put("brightness_x", OpenGlHelper.lastBrightnessX);
        state.put("brightness_y", OpenGlHelper.lastBrightnessY);
        FloatBuffer values = BufferUtils.createFloatBuffer(16);
        state.put("color", vector(values, GL11.GL_CURRENT_COLOR, 4));
        state.put("model_view", vector(values, GL11.GL_MODELVIEW_MATRIX, 16));
        state.put("projection", vector(values, GL11.GL_PROJECTION_MATRIX, 16));
        ByteBuffer colorMask = BufferUtils.createByteBuffer(16);
        GL11.glGetBoolean(GL11.GL_COLOR_WRITEMASK, colorMask);
        state.put("color_write_mask", colorMask.getInt(0));
        try {
            for (int unit : new int[]{OpenGlHelper.defaultTexUnit, OpenGlHelper.lightmapTexUnit, OpenGlHelper.GL_TEXTURE2}) {
                // Inspection uses the native selector, leaving GlStateManager's cache alone.
                OpenGlHelper.setActiveTexture(unit);
                String suffix = "_unit" + (unit - OpenGlHelper.defaultTexUnit);
                state.put("texture_enabled" + suffix, GL11.glIsEnabled(GL11.GL_TEXTURE_2D));
                state.put("texture_env" + suffix, GL11.glGetTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE));
                state.put("texture_matrix" + suffix, vector(values, GL11.GL_TEXTURE_MATRIX, 16));
                state.put("texture_stack" + suffix, GL11.glGetInteger(GL11.GL_TEXTURE_STACK_DEPTH));
                // The renderer normally binds its base (or nectar) on unit 0. The other units are caller-owned.
                if (unit != OpenGlHelper.defaultTexUnit) {
                    state.put("texture_binding" + suffix, GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
                    state.put("texture_coords" + suffix, vector(values, GL11.GL_CURRENT_TEXTURE_COORDS, 4));
                }
            }
        } finally {
            OpenGlHelper.setActiveTexture(active);
        }
        return state;
    }

    private static String vector(FloatBuffer buffer, int param, int size) {
        GL11.glGetFloat(param, buffer);
        StringJoiner result = new StringJoiner(",", "[", "]");
        for (int i = 0; i < size; i++) result.add(Float.toString(buffer.get(i)));
        return result.toString();
    }

    private static String difference(Map<String, Object> before, Map<String, Object> after) {
        StringJoiner delta = new StringJoiner(";").setEmptyValue("none");
        before.forEach((name, value) -> {
            if (!value.equals(after.get(name))) delta.add(name + ":" + value + "->" + after.get(name));
        });
        return delta.toString();
    }

    private enum Transfer {
        NONE, DARKEN, HURT, SHINE;

        boolean matches(int rgb, int old) {
            if (this == NONE) return true;
            for (int shift = 0; shift <= 16; shift += 8) {
                int channel = (old >>> shift) & 255;
                float expected;
                if (this == DARKEN) expected = channel * (64F / 255F);
                else if (this == HURT) expected = channel * (178F / 255F) + (shift == 16 ? 77F : 0F);
                else expected = Math.min(255F, channel + 255F * .75F * .75F);
                if (Math.abs(((rgb >>> shift) & 255) - expected) > 2F) return false;
            }
            return true;
        }
    }

    private static final class Frame {
        final String name;
        final int[] rgb;
        final float[] depth = new float[EDGE * EDGE];

        Frame(String name, BufferedImage image, FloatBuffer readback) {
            this.name = name;
            rgb = image.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE);
            for (int y = 0; y < EDGE; y++) {
                for (int x = 0; x < EDGE; x++) depth[y * EDGE + x] = readback.get((EDGE - 1 - y) * EDGE + x);
            }
        }

        String measure(int gray, Frame ref, Transfer transfer) {
            int covered = 0, depthWrites = 0, rgbDelta = 0, depthDelta = 0, maskDelta = 0;
            int matched = 0, matchedRgbDelta = 0, receded = 0, added = 0, brighter = 0, transferErrors = 0;
            for (int i = 0; i < depth.length; i++) {
                int rgb = this.rgb[i] & 0xffffff;
                boolean written = depth[i] < 1F;
                if (rgb != gray * 0x010101) covered++;
                if (written) depthWrites++;
                if (ref == null) continue;
                float dz = depth[i] - ref.depth[i];
                boolean refWritten = ref.depth[i] < 1F, moved = Math.abs(dz) > DEPTH_EPSILON;
                int old = ref.rgb[i] & 0xffffff;
                int r = (rgb >>> 16) - (old >>> 16), g = ((rgb >>> 8) & 255) - ((old >>> 8) & 255), b = (rgb & 255) - (old & 255);
                boolean different = Math.abs(r) > 2 || Math.abs(g) > 2 || Math.abs(b) > 2;
                if (different) rgbDelta++;
                if (moved) depthDelta++;
                if (written != refWritten) maskDelta++;
                if (refWritten && dz > DEPTH_EPSILON) receded++;
                if (written && !refWritten) added++;
                if (written && refWritten && !moved) {
                    matched++;
                    if (different) matchedRgbDelta++;
                    if (!transfer.matches(rgb, old)) transferErrors++;
                    if (r >= -2 && g >= -2 && b >= -2 && Math.max(r, Math.max(g, b)) >= 32) brighter++;
                }
            }
            return name + "\t" + (ref == null ? "none" : ref.name) + "\t" + covered + "\t" + depthWrites
                    + "\t" + rgbDelta + "\t" + depthDelta + "\t" + maskDelta + "\t" + matched + "\t" + matchedRgbDelta
                    + "\t" + receded + "\t" + added + "\t" + brighter + "\t" + transferErrors;
        }
    }

    /** Temporary GPU-only level-0 override. Never replaces the resource or registers an asset. */
    private static final class Atlas implements AutoCloseable {
        private final int id = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        private final int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        private final int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        private final ByteBuffer saved;

        Atlas() {
            require(id != 0 && width > 0 && height > 0 && width <= 256 && height <= 256, "Invalid fixture atlas");
            saved = BufferUtils.createByteBuffer(width * height * 4);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, saved);
        }

        void fill(int argb) {
            ByteBuffer pixels = BufferUtils.createByteBuffer(saved.capacity());
            for (int i = 0; i < width * height; i++) {
                pixels.put((byte) (argb >>> 16)).put((byte) (argb >>> 8)).put((byte) argb).put((byte) (argb >>> 24));
            }
            pixels.flip();
            upload(pixels);
        }

        private void upload(ByteBuffer pixels) {
            int caller = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, id);
            try {
                GL11.glTexSubImage2D(GL11.GL_TEXTURE_2D, 0, 0, 0, width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            } finally {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, caller);
            }
        }

        void restore() { upload(saved); }

        @Override public void close() { restore(); }
    }
}
