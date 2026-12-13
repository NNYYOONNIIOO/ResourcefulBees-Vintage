package local.rb112.beerender;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;

import static local.rb112.beerender.BeeRenderProbe.EDGE;
import static local.rb112.beerender.BeeRenderProbe.require;

/** The registered Coal nectar layer plus codec fixtures with an angry pair and pixels around the classic alpha cutoff. */
final class ColoredLayerProbe {
    static final String ENABLE_PROPERTY = "rb112.beeRenderProbe.coloredLayer";
    static final String DATA_PROPERTY = "rb112.beeRenderProbe.layerData";
    private static final int BACKGROUND = 24;
    private static final float PARTIAL = .25F, SCALE = .0625F;
    private static final String LOW = "rb112_probe/colored_alpha25", HIGH = "rb112_probe/colored_alpha26";
    private static final String ORDER_MASK = "rb112_probe/layer_order";

    static void capture(Minecraft mc, EntityResourcefulBee coal) throws ReflectiveOperationException, IOException {
        Render<EntityResourcefulBee> registered = mc.getRenderManager().getEntityRenderObject(coal);
        require(registered instanceof RenderResourcefulBee, "Missing the registered Coal renderer");
        RenderResourcefulBee stock = (RenderResourcefulBee) registered;
        require(coal.definition().layers().size() == 1 && coal.definition().layers().get(0).pollen()
                && coal.definition().layers().get(0).texture().equals("custom_nectar"), "Wrong registered Coal definition");
        BundledDefaults defaults = BundledDefaults.load();
        RenderResourcefulBee pair = fixture(mc, defaults, coal.definition().id(), "icy/icy_bee");
        RenderResourcefulBee low = fixture(mc, defaults, coal.definition().id(), LOW);
        RenderResourcefulBee high = fixture(mc, defaults, coal.definition().id(), HIGH);
        Method layers = ReflectionHelper.findMethod(RenderLivingBase.class, "renderLayers", "func_177093_a",
                EntityLivingBase.class, float.class, float.class, float.class, float.class, float.class, float.class, float.class);
        Path profile = mc.mcDataDir.toPath();
        Path frames = Files.createDirectory(profile.resolve("colored-layer-frames"));
        List<String> rows = new ArrayList<>();
        rows.add("control\tcovered\tdepth_writes\tdifferent_from_stock\tred_shift\tstate_changes");
        DynamicTexture lightmap = new DynamicTexture(1, 1);
        ResourceLocation lowTexture = registerAlpha(mc, LOW, 25), highTexture = registerAlpha(mc, HIGH, 26);
        BufferedImage stockWet = null;
        try {
            for (String test : new String[]{"stock-wet", "stock-dry", "stock-dark", "stock-hurt", "caller-state",
                    "paired-calm", "paired-angry", "alpha25", "alpha26"}) {
                RenderResourcefulBee renderer = test.startsWith("paired-") ? pair : test.equals("alpha25") ? low
                        : test.equals("alpha26") ? high : stock;
                LayerRenderer<EntityResourcefulBee> layer = onlyLayer(renderer);
                coal.setHasNectar(!test.equals("stock-dry"));
                coal.setAnger(test.equals("paired-angry") ? 400 : 0);
                coal.hurtTime = test.equals("stock-hurt") ? 6 : 0;
                require(coal.hasNectar() == !test.equals("stock-dry") && (coal.getAnger() > 0) == test.equals("paired-angry"),
                        "Could not set real FFD-backed flags: " + test);
                String[] leaks = new String[1];
                int[] depth = new int[1];
                BufferedImage frame = BeeRenderProbe.captureFramebuffer(mc, BACKGROUND, () -> {
                    prepareCaller(mc, lightmap, test);
                    GlStateManager.rotate(180, 0, 1, 0);
                    GlStateManager.scale(-1, -1, 1);
                    GlStateManager.translate(0, -1.501F, 0);
                    ModelBase model = renderer.getMainModel();
                    float age = coal.ticksExisted + PARTIAL;
                    model.isChild = false;
                    model.isRiding = false;
                    model.swingProgress = 0;
                    model.setLivingAnimations(coal, 0, 0, PARTIAL);
                    model.setRotationAngles(0, 0, age, 0, 0, SCALE, coal);
                    Map<String, Object> before = state();
                    if (test.equals("stock-hurt")) {
                        // Use Forge's real hurt/damage combiner around the layer, not a hand-painted red sample.
                        try {
                            layers.invoke(renderer, coal, 0F, 0F, PARTIAL, age, 0F, 0F, SCALE);
                        } catch (ReflectiveOperationException failure) {
                            throw new IllegalStateException("Could not render stock hurt layer", failure);
                        }
                    } else {
                        layer.doRenderLayer(coal, 0, 0, PARTIAL, age, 0, 0, SCALE);
                    }
                    Map<String, Object> after = state();
                    StringJoiner delta = new StringJoiner(",").setEmptyValue("none");
                    before.forEach((name, value) -> {
                        if (!value.equals(after.get(name))) delta.add(name + ":" + value + "->" + after.get(name));
                    });
                    leaks[0] = delta.toString();
                    depth[0] = depthWrites();
                });
                if (stockWet == null) stockWet = frame;
                require(ImageIO.write(frame, "PNG", frames.resolve(test + ".png").toFile()), "No PNG writer");
                rows.add(test + "\t" + measure(frame, stockWet, depth[0]) + "\t" + leaks[0]);
            }
        } finally {
            coal.hurtTime = 0;
            coal.setAnger(0);
            coal.setHasNectar(false);
            mc.entityRenderer.enableLightmap();
            lightmap.deleteGlTexture();
            mc.getTextureManager().deleteTexture(lowTexture);
            mc.getTextureManager().deleteTexture(highTexture);
            RenderHelper.disableStandardItemLighting();
        }
        Files.write(profile.resolve("colored-layer-observations.tsv"), rows, StandardCharsets.UTF_8);
        if (Boolean.getBoolean(DATA_PROPERTY)) captureLayerData(mc, profile);
    }

    private static void captureLayerData(Minecraft mc, Path profile) throws IllegalAccessException, IOException {
        Path frames = Files.createDirectory(profile.resolve("layer-data-frames"));
        List<String> rows = new ArrayList<>();
        rows.add("control\tbee\tdecoded_layers\trenderer_layers\trenderer_tints\tcovered\tpixel_delta");
        ResourceLocation mask = registerAlpha(mc, ORDER_MASK, 128);
        int[] base = null, preDedup = null;
        try {
            for (String test : new String[]{"r79-stock-dry", "r79-invalid", "r80-prededup", "r80-duplicate",
                    "r80-reversed", "r80-alpha-distinct"}) {
                boolean stock = test.equals("r79-stock-dry");
                String path = stock ? "coal_bee" : "rb112_probe_" + test.replace('-', '_') + "_bee";
                EntityResourcefulBee bee = BeeRenderProbe.makeBee(mc, path, false);
                BeeDefinition definition = bee.definition();
                require(definition.id().equals(new ResourceLocation("resourcefulbees", path))
                        && definition.texture().equals("ores/coal/coal_bee") && bee.getAnger() == 0,
                        "Unexpected registered layer-data fixture: " + path);
                Render<EntityResourcefulBee> renderer = mc.getRenderManager().getEntityRenderObject(bee);
                require(renderer instanceof RenderResourcefulBee, "Missing registered fixture renderer: " + path);
                List<?> orderedLayers = ordinaryLayers((RenderResourcefulBee) renderer);
                StringJoiner tints = new StringJoiner(",").setEmptyValue("-");
                for (Object pass : orderedLayers) {
                    // This is the registered renderer's list, not another traversal of the decoder result.
                    BeeDefinition.Layer layer = (BeeDefinition.Layer) ReflectionHelper.findField(pass.getClass(), "layer").get(pass);
                    tints.add(String.format(Locale.ROOT, "%06x", layer.color().rgb()));
                }
                // Draw through the registered doRender path (base plus real ordered RenderLivingBase layers).
                BufferedImage frame = BeeRenderProbe.capture(mc, renderer, bee, BACKGROUND);
                require(ImageIO.write(frame, "PNG", frames.resolve(test + ".png").toFile()), "No PNG writer");
                int[] pixels = frame.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE);
                if (stock) base = pixels;
                boolean explicit = test.equals("r80-prededup");
                int[] reference = test.startsWith("r79-") || explicit ? base : preDedup;
                if (explicit) preDedup = pixels;
                int covered = 0, delta = 0;
                for (int i = 0; i < pixels.length; i++) {
                    if ((pixels[i] & 0xffffff) != BACKGROUND * 0x010101) covered++;
                    if (pixels[i] != reference[i]) delta++;
                }
                rows.add(test + "\t" + definition.id() + "\t" + definition.layers().size() + "\t" + orderedLayers.size()
                        + "\t" + tints + "\t" + covered + "\t" + delta);
            }
        } finally {
            mc.getTextureManager().deleteTexture(mask);
        }
        Files.write(profile.resolve("layer-data-observations.tsv"), rows, StandardCharsets.UTF_8);
    }

    private static RenderResourcefulBee fixture(Minecraft mc, BundledDefaults defaults, ResourceLocation id, String texture) {
        JsonObject raw = defaults.definition(BundledDefaults.Kind.BEE, id).orElseThrow(AssertionError::new);
        raw.getAsJsonObject("resourcefulbees:rendering/v1").getAsJsonArray("layers").get(0).getAsJsonObject()
                .addProperty("texture", texture);
        return new RenderResourcefulBee(mc.getRenderManager(), BeeDefinition.decode(defaults, id, raw));
    }

    private static ResourceLocation registerAlpha(Minecraft mc, String name, int alpha) {
        DynamicTexture dynamic = new DynamicTexture(64, 64);
        Arrays.fill(dynamic.getTextureData(), alpha << 24 | 0xffffff);
        dynamic.updateDynamicTexture();
        ResourceLocation id = new ResourceLocation("resourcefulbees", "textures/entity/" + name + ".png");
        require(mc.getTextureManager().loadTexture(id, dynamic), "Could not stage test-only alpha texture");
        return id;
    }

    @SuppressWarnings("unchecked")
    private static LayerRenderer<EntityResourcefulBee> onlyLayer(RenderResourcefulBee renderer) throws IllegalAccessException {
        List<?> layers = ordinaryLayers(renderer);
        require(layers.size() == 1, "Expected one actual ordinary layer");
        return (LayerRenderer<EntityResourcefulBee>) layers.get(0);
    }

    private static List<?> ordinaryLayers(RenderResourcefulBee renderer) throws IllegalAccessException {
        return (List<?>) ReflectionHelper.findField(RenderLivingBase.class, "layerRenderers", "field_177097_h").get(renderer);
    }

    private static void prepareCaller(Minecraft mc, DynamicTexture lightmap, String test) {
        lightmap.getTextureData()[0] = test.equals("stock-dark") ? 0xff000000 : 0xffffffff;
        mc.entityRenderer.enableLightmap();
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        lightmap.updateDynamicTexture();
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 48F, 96F);
        RenderHelper.disableStandardItemLighting();
        GlStateManager.enableTexture2D();
        GlStateManager.disableFog();
        GlStateManager.disableCull();
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GEQUAL, .1F);
        GlStateManager.enableDepth();
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.depthMask(true);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
        GL14.glBlendEquation(GL14.GL_FUNC_ADD);
        GL11.glClearDepth(1D);
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GlStateManager.color(1F, 1F, 1F, 1F);
        if (test.equals("caller-state")) {
            GlStateManager.enableCull();
            GlStateManager.alphaFunc(GL11.GL_NEVER, .75F);
            GlStateManager.depthFunc(GL11.GL_GREATER);
            GlStateManager.depthMask(false);
            GlStateManager.disableDepth();
            GlStateManager.disableBlend();
            GL14.glBlendEquation(GL14.GL_FUNC_REVERSE_SUBTRACT);
            GlStateManager.color(.25F, .5F, .75F, 1F);
        }
    }

    private static Map<String, Object> state() {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int cap : new int[]{GL11.GL_ALPHA_TEST, GL11.GL_BLEND, GL11.GL_CULL_FACE, GL11.GL_DEPTH_TEST}) {
            result.put("enabled_" + cap, GL11.glIsEnabled(cap));
        }
        for (int param : new int[]{GL11.GL_ALPHA_TEST_FUNC, GL11.GL_DEPTH_FUNC, GL11.GL_LIGHT_MODEL_TWO_SIDE,
                GL14.GL_BLEND_EQUATION, GL14.GL_BLEND_SRC_RGB, GL14.GL_BLEND_DST_RGB,
                GL14.GL_BLEND_SRC_ALPHA, GL14.GL_BLEND_DST_ALPHA}) {
            result.put("int_" + param, GL11.glGetInteger(param));
        }
        result.put("alpha_ref", GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF));
        result.put("depth_write", GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        FloatBuffer color = BufferUtils.createFloatBuffer(16);
        GL11.glGetFloat(GL11.GL_CURRENT_COLOR, color);
        for (int i = 0; i < 4; i++) result.put("rgba_" + i, color.get(i));
        return result;
    }

    private static int depthWrites() {
        FloatBuffer buffer = BufferUtils.createFloatBuffer(EDGE * EDGE);
        GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, buffer);
        int written = 0;
        for (int i = 0; i < buffer.capacity(); i++) if (buffer.get(i) != 1F) written++;
        return written;
    }

    private static String measure(BufferedImage image, BufferedImage reference, int depth) {
        int[] frame = image.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE);
        int[] baseline = reference.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE);
        int covered = 0, different = 0, redShift = 0;
        for (int i = 0; i < frame.length; i++) {
            int p = frame[i] & 0xffffff, b = baseline[i] & 0xffffff;
            if (p != BACKGROUND * 0x010101) covered++;
            if (p != b) different++;
            if (b != BACKGROUND * 0x010101 && (p >>> 16) > (b >>> 16) + 8
                    && ((b >>> 8) & 255) > ((p >>> 8) & 255) + 4 && (b & 255) > (p & 255) + 4) redShift++;
        }
        return covered + "\t" + depth + "\t" + different + "\t" + redShift;
    }
}
