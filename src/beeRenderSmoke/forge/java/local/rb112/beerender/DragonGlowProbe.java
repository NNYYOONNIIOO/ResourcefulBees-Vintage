package local.rb112.beerender;

import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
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
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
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

/** Compare only the registered Dragon glow pass, not the base or nectar draw. */
final class DragonGlowProbe {
    static final String ENABLE_PROPERTY = "rb112.beeRenderProbe.dragonGlow";
    private static final int BACKGROUND = 24;
    private static final float PARTIAL = .25F, SCALE = .0625F;

    static void capture(Minecraft mc, EntityResourcefulBee bee) throws IOException, IllegalAccessException {
        Render<EntityResourcefulBee> registered = mc.getRenderManager().getEntityRenderObject(bee);
        require(registered instanceof RenderResourcefulBee, "Missing actual registered Dragon renderer");
        RenderResourcefulBee renderer = (RenderResourcefulBee) registered;
        LayerRenderer<EntityResourcefulBee> glow = registeredGlow(renderer, bee);
        Path directory = Files.createDirectory(mc.mcDataDir.toPath().resolve("dragon-glow-frames"));
        List<String> rows = new ArrayList<>();
        rows.add("control\tcovered_pixels\tpurple_pixels\tdifferent_from_white\tdepth_writes\tstate_changes");
        BufferedImage white = null;
        DynamicTexture lightmap = new DynamicTexture(1, 1);
        try {
            for (String control : new String[]{"white-unlit", "dark-unlit", "white-lit"}) {
                boolean dark = control.equals("dark-unlit"), lit = control.equals("white-lit");
                String[] changes = new String[1];
                int[] depthWrites = new int[1];
                BufferedImage frame = BeeRenderProbe.captureFramebuffer(mc, BACKGROUND, () -> {
                    lightmap.getTextureData()[0] = dark ? 0xff000000 : 0xffffffff;
                    prepareCaller(mc, lightmap, lit);
                    // RenderLivingBase's neutral adult transform (Dragon size is 1).
                    GlStateManager.rotate(180, 0, 1, 0);
                    GlStateManager.scale(-1, -1, 1);
                    GlStateManager.translate(0, -1.501F, 0);
                    ModelBase model = renderer.getMainModel();
                    float age = bee.ticksExisted + PARTIAL;
                    model.isChild = false;
                    model.isRiding = false;
                    model.swingProgress = 0;
                    model.setLivingAnimations(bee, 0, 0, PARTIAL);
                    model.setRotationAngles(0, 0, age, 0, 0, SCALE, bee);

                    Map<String, Object> before = callerState();
                    require(before.get("lighting").equals(lit) && before.get("lightmap").equals(true)
                                    && before.get("lightmap_binding").equals(lightmap.getGlTextureId())
                                    && before.get("active_texture").equals(OpenGlHelper.defaultTexUnit),
                            "Dragon control did not establish the intended GL lighting: " + before);
                    glow.doRenderLayer(bee, 0, 0, PARTIAL, age, 0, 0, SCALE);
                    Map<String, Object> after = callerState();
                    StringJoiner delta = new StringJoiner(",").setEmptyValue("none");
                    before.forEach((name, value) -> {
                        if (!value.equals(after.get(name))) delta.add(name + ":" + value + "->" + after.get(name));
                    });
                    // Record violations without aborting the capture so old builds still yield evidence.
                    changes[0] = delta.toString();
                    depthWrites[0] = countDepthWrites();
                });
                require(ImageIO.write(frame, "PNG", directory.resolve(control + ".png").toFile()), "No PNG writer");
                if (white == null) white = frame;
                rows.add(control + "\t" + measure(frame, white) + "\t" + depthWrites[0] + "\t" + changes[0]);
            }
        } finally {
            mc.entityRenderer.enableLightmap(); // Rebind the client's own lightmap before releasing ours.
            lightmap.deleteGlTexture();
            RenderHelper.disableStandardItemLighting();
        }
        Files.write(mc.mcDataDir.toPath().resolve("dragon-glow-observations.tsv"), rows, StandardCharsets.UTF_8);
    }

    @SuppressWarnings("unchecked")
    private static LayerRenderer<EntityResourcefulBee> registeredGlow(RenderResourcefulBee renderer, EntityResourcefulBee bee)
            throws IllegalAccessException {
        List<?> registered = (List<?>) ReflectionHelper.findField(RenderLivingBase.class,
                "layerRenderers", "field_177097_h").get(renderer);
        List<BeeDefinition.Layer> definitions = bee.definition().layers();
        require(registered.size() == definitions.size(), "Could not pair Dragon render layers with its bundled definition");
        LayerRenderer<EntityResourcefulBee> result = null;
        for (int i = 0; i < definitions.size(); i++) {
            BeeDefinition.Layer layer = definitions.get(i);
            if (layer.effect() != BeeDefinition.Layer.Effect.GLOW) continue;
            require(result == null && !layer.pollen() && layer.texture().equals("dragon/dragon_bee_emissive")
                            && registered.get(i) instanceof LayerRenderer,
                    "Expected one ordinary Dragon glow layer using the original mask");
            result = (LayerRenderer<EntityResourcefulBee>) registered.get(i);
        }
        require(result != null, "Missing registered Dragon glow layer");
        return result;
    }

    private static void prepareCaller(Minecraft mc, DynamicTexture lightmap, boolean lit) {
        mc.entityRenderer.enableLightmap();
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        lightmap.updateDynamicTexture();
        GL11.glTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, 48F, 96F);
        if (lit) RenderHelper.enableStandardItemLighting();
        else RenderHelper.disableStandardItemLighting();
        GlStateManager.enableTexture2D();
        GlStateManager.enableRescaleNormal();
        GlStateManager.disableFog();
        GlStateManager.enableAlpha();
        GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
        GlStateManager.enableDepth();
        GlStateManager.depthFunc(GL11.GL_LEQUAL);
        GlStateManager.depthMask(true);
        GL11.glClearDepth(1D);
        GL11.glClear(GL11.GL_DEPTH_BUFFER_BIT);
        GlStateManager.color(1, 1, 1, 1);
    }

    private static Map<String, Object> callerState() {
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("lighting", GL11.glIsEnabled(GL11.GL_LIGHTING));
        state.put("light0", GL11.glIsEnabled(GL11.GL_LIGHT0));
        state.put("light1", GL11.glIsEnabled(GL11.GL_LIGHT1));
        state.put("color_material", GL11.glIsEnabled(GL11.GL_COLOR_MATERIAL));
        state.put("alpha_test", GL11.glIsEnabled(GL11.GL_ALPHA_TEST));
        state.put("alpha_func", GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC));
        state.put("alpha_ref", GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF));
        state.put("depth_test", GL11.glIsEnabled(GL11.GL_DEPTH_TEST));
        state.put("depth_mask", GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK));
        state.put("depth_func", GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
        state.put("blend", GL11.glIsEnabled(GL11.GL_BLEND));
        state.put("blend_src_rgb", GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB));
        state.put("blend_dst_rgb", GL11.glGetInteger(GL14.GL_BLEND_DST_RGB));
        state.put("blend_src_alpha", GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA));
        state.put("blend_dst_alpha", GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA));
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        state.put("active_texture", active);
        // Observe the native unit without mutating GlStateManager's cached unit.
        OpenGlHelper.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        try {
            state.put("lightmap", GL11.glIsEnabled(GL11.GL_TEXTURE_2D));
            state.put("lightmap_binding", GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
        } finally {
            OpenGlHelper.setActiveTexture(active);
        }
        state.put("lightmap_x", OpenGlHelper.lastBrightnessX);
        state.put("lightmap_y", OpenGlHelper.lastBrightnessY);
        return state;
    }

    private static int countDepthWrites() {
        FloatBuffer depth = BufferUtils.createFloatBuffer(EDGE * EDGE);
        GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_DEPTH_COMPONENT, GL11.GL_FLOAT, depth);
        int written = 0;
        for (int i = 0; i < depth.capacity(); i++) if (depth.get(i) != 1F) written++;
        return written;
    }

    private static String measure(BufferedImage frame, BufferedImage white) {
        int[] rgb = frame.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE);
        int[] reference = white.getRGB(0, 0, EDGE, EDGE, null, 0, EDGE);
        int covered = 0, purple = 0, different = 0;
        for (int i = 0; i < rgb.length; i++) {
            int r = rgb[i] >>> 16 & 255, g = rgb[i] >>> 8 & 255, b = rgb[i] & 255;
            if ((rgb[i] & 0xffffff) != BACKGROUND * 0x010101) covered++;
            if (r > g + 12 && b > g + 12) purple++;
            if (rgb[i] != reference[i]) different++;
        }
        return covered + "\t" + purple + "\t" + different;
    }
}
