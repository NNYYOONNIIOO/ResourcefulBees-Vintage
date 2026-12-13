package local.rb112.beerender;

import com.teamresourceful.resourcefulbees.client.BeeDisplayMatrix;
import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Draw registered Resourceful Bees through the actual Forge renderer, not a model replica. */
@Mod(modid = BeeRenderProbe.ID, name = "Bee Render Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = BeeRenderProbe.ID, value = Side.CLIENT)
public final class BeeRenderProbe {
    static final String ID = "rb112beerenderprobe";
    static final String FLOWER_MOSS_PROPERTY = "rb112.beeRenderProbe.flowerMoss";
    private static final String WORLD = "bee-render-fixture";
    static final int EDGE = 512;
    private static final int DARK = 24, LIGHT = 224;
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static boolean launched, finished;
    private static BeeDisplayPlan displayPlan;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() - DEADLINE < 0, "Timed out waiting for the private client");
            if (!launched && mc.currentScreen instanceof GuiMainMenu) {
                Path path = mc.mcDataDir.toPath();
                require(!Files.exists(path.resolve("saves").resolve(WORLD)) && !Files.exists(path.resolve("eula.txt")), "Use a fresh profile");
                if (Boolean.getBoolean(BeeDisplayMatrix.ENABLE_PROPERTY)) {
                    displayPlan = BeeDisplayMatrix.preflight(path);
                }
                launched = true;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
            }
        } catch (Throwable failure) {
            fail(mc, failure);
        }
    }

    @SubscribeEvent public static void frame(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !launched || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.world == null || mc.player == null || mc.currentScreen != null) return;
        finished = true;
        try {
            require(OpenGlHelper.isFramebufferEnabled(), "The stock client must have real framebuffer support");
            if (Boolean.getBoolean(AngryResourcePackProbe.ENABLE_PROPERTY)) {
                AngryResourcePackProbe.capture(mc);
                result(mc, "CAPTURED RB112 ANGRY RESOURCE PACK " + GL11.glGetString(GL11.GL_RENDERER));
                mc.shutdown();
                return;
            }
            if (displayPlan != null) {
                BeeDisplayMatrix.capture(mc, displayPlan);
                result(mc, "CAPTURED RB112 BEE DISPLAY MATRIX " + GL11.glGetString(GL11.GL_RENDERER));
                mc.shutdown();
                return;
            }
            Path directory = Files.createDirectory(mc.mcDataDir.toPath().resolve("bee-render-frames"));
            List<String> rows = new ArrayList<>();
            rows.add("bee\tlife\twidth\theight\tcovered_dark\tcovered_light\ttransmitting\talpha190");
            for (String species : new String[]{"icy_bee", "coal_bee"}) {
                for (boolean baby : new boolean[]{false, true}) {
                    String life = baby ? "baby" : "adult";
                    EntityResourcefulBee bee = makeBee(mc, species, baby);
                    Render<EntityResourcefulBee> renderer = mc.getRenderManager().getEntityRenderObject(bee);
                    require(renderer instanceof RenderResourcefulBee, "Missing actual registered renderer for " + species);
                    BufferedImage dark = capture(mc, renderer, bee, DARK);
                    BufferedImage light = capture(mc, renderer, bee, LIGHT);
                    String prefix = species + "-" + life;
                    require(ImageIO.write(dark, "PNG", directory.resolve(prefix + "-dark.png").toFile()), "No PNG writer");
                    require(ImageIO.write(light, "PNG", directory.resolve(prefix + "-light.png").toFile()), "No PNG writer");
                    String result = measure(dark, light);
                    rows.add(species + "\t" + life + "\t" + result);
                    FMLLog.log.info("[bee render] {} {} {}", species, life, result);
                }
            }
            Files.write(mc.mcDataDir.toPath().resolve("bee-render-observations.tsv"), rows, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            if (Boolean.getBoolean(FLOWER_MOSS_PROPERTY)) {
                Path moss = Files.createDirectory(mc.mcDataDir.toPath().resolve("flower-moss-frames"));
                for (String species : new String[]{"brown_mushroom_bee", "red_mushroom_bee", "crimson_fungus_bee",
                        "warped_fungus_bee", "dungeon_bee"}) {
                    EntityResourcefulBee bee = makeBee(mc, species, false);
                    Render<EntityResourcefulBee> renderer = mc.getRenderManager().getEntityRenderObject(bee);
                    require(renderer instanceof RenderResourcefulBee, "Missing actual registered renderer for " + species);
                    BufferedImage frame = capture(mc, renderer, bee, DARK);
                    require(ImageIO.write(frame, "PNG", moss.resolve(species + ".png").toFile()), "No PNG writer");
                }
            }
            if (Boolean.getBoolean(DragonGlowProbe.ENABLE_PROPERTY)) {
                DragonGlowProbe.capture(mc, makeBee(mc, "dragon_bee", false));
            }
            if (Boolean.getBoolean(ColoredLayerProbe.ENABLE_PROPERTY)) {
                ColoredLayerProbe.capture(mc, makeBee(mc, "coal_bee", false));
            }
            if (Boolean.getBoolean(EnchantedCrystalProbe.ENABLE_PROPERTY)) {
                EnchantedCrystalProbe.capture(mc);
            }
            result(mc, "CAPTURED RB112 BEE RENDER " + GL11.glGetString(GL11.GL_RENDERER));
            mc.shutdown();
        } catch (Throwable failure) {
            fail(mc, failure);
        }
    }

    public static EntityResourcefulBee makeBee(Minecraft mc, String path, boolean baby) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", path);
        Entity entity = EntityList.createEntityByIDFromName(id, mc.world);
        require(entity instanceof EntityResourcefulBee, "Missing bee " + id);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        // Independent render-only instances, never inserted into the fixture world. Each comparison
        // sees the same first fly pose and cannot inherit the first-render controller of another bee.
        bee.setPosition(mc.player.posX, mc.player.posY + 2, mc.player.posZ);
        bee.setGrowingAge(baby ? -24000 : 0);
        bee.setNoAI(true);
        bee.ticksExisted = 120;
        require(bee.isChild() == baby && bee.isAIDisabled() && !bee.hasNectar(), "Invalid neutral bee fixture " + id);
        return bee;
    }

    static BufferedImage capture(Minecraft mc, Render<EntityResourcefulBee> renderer, EntityResourcefulBee bee, int gray) {
        return captureFramebuffer(mc, gray, () -> {
            GlStateManager.enableDepth();
            GlStateManager.depthMask(true);
            // RenderLivingBase re-enables the lightmap when it returns, even when the caller
            // was drawing a GUI. Do not allow its previous-frame brightness to enter just one
            // of the two background renders: this fixture tests base texture alpha, not lighting.
            mc.entityRenderer.disableLightmap();
            GlStateManager.enableTexture2D();
            GlStateManager.disableLighting();
            GlStateManager.disableFog();
            boolean blendIn = gray == LIGHT;
            if (blendIn) GlStateManager.enableBlend();
            else GlStateManager.disableBlend();
            // Keep the baseline opaque over both backgrounds, but exercise enable-state restoration
            // for both callers when the production renderer scopes its own blend parameters.
            GlStateManager.tryBlendFuncSeparate(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO);
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
            GlStateManager.color(1, 1, 1, 1);
            RenderManager manager = mc.getRenderManager();
            boolean shadows = manager.isRenderShadow();
            manager.setRenderShadow(false);
            try {
                renderer.doRender(bee, 0, 0, 0, 0, .25F);
            } finally {
                manager.setRenderShadow(shadows);
            }
            require(GL11.glIsEnabled(GL11.GL_BLEND) == blendIn
                            && GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB) == GL11.GL_ONE
                            && GL11.glGetInteger(GL14.GL_BLEND_DST_RGB) == GL11.GL_ZERO
                            && GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA) == GL11.GL_ONE
                            && GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA) == GL11.GL_ZERO,
                    "Renderer leaked blend state to the caller");
        });
    }

    public static BufferedImage captureFramebuffer(Minecraft mc, int gray, Runnable draw) {
        Framebuffer target = new Framebuffer(EDGE, EDGE, true);
        require(target.framebufferObject > 0, "Off-screen target creation failed");
        float component = gray / 255F;
        target.setFramebufferColor(component, component, component, 1F);
        target.framebufferClear();
        target.bindFramebuffer(true);
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.ortho(-1, 1, -.85, 1.15, -8, 8);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        try {
            GlStateManager.rotate(12, 1, 0, 0);
            GlStateManager.rotate(34, 0, 1, 0);
            draw.run();
            int error = GL11.glGetError();
            require(error == GL11.GL_NO_ERROR, "OpenGL renderer error " + error);
            ByteBuffer rgba = BufferUtils.createByteBuffer(4 * EDGE * EDGE);
            GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, rgba);
            BufferedImage image = new BufferedImage(EDGE, EDGE, BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < EDGE; y++) {
                for (int x = 0; x < EDGE; x++) {
                    int offset = ((EDGE - 1 - y) * EDGE + x) * 4;
                    image.setRGB(x, y, ((rgba.get(offset) & 255) << 16) | ((rgba.get(offset + 1) & 255) << 8)
                            | (rgba.get(offset + 2) & 255));
                }
            }
            require((image.getRGB(1, 1) & 0xffffff) == gray * 0x010101, "Unexpected clear color or framebuffer read target");
            return image;
        } finally {
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            target.deleteFramebuffer();
            mc.getFramebuffer().bindFramebuffer(true);
        }
    }

    private static String measure(BufferedImage dark, BufferedImage light) {
        int lowX = EDGE, lowY = EDGE, highX = -1, highY = -1, darkCovered = 0, lightCovered = 0, transmitting = 0, alpha190 = 0;
        for (int y = 0; y < EDGE; y++) {
            for (int x = 0; x < EDGE; x++) {
                int a = dark.getRGB(x, y) & 0xffffff, b = light.getRGB(x, y) & 0xffffff;
                boolean da = a != DARK * 0x010101, lb = b != LIGHT * 0x010101;
                darkCovered += da ? 1 : 0;
                lightCovered += lb ? 1 : 0;
                if (da || lb) {
                    lowX = Math.min(lowX, x); lowY = Math.min(lowY, y);
                    highX = Math.max(highX, x); highY = Math.max(highY, y);
                }
                // Unchanged background transmits 100%, opaque geometry transmits 0%. Require
                // genuine intermediate transmission in all three channels at the same pixel.
                if (da && lb && intermediate(a, b, 16) && intermediate(a, b, 8) && intermediate(a, b, 0)) {
                    transmitting++;
                    // Alpha 190 is the most common non-binary alpha in the original Icy asset.
                    if (alpha190(a, b, 16) && alpha190(a, b, 8) && alpha190(a, b, 0)) alpha190++;
                }
            }
        }
        require(darkCovered > 400 && lightCovered > 400 && lowX >= 4 && lowY >= 4 && highX < EDGE - 4 && highY < EDGE - 4,
                "Missing or clipped bee pixels (dark=" + darkCovered + ", light=" + lightCovered + "): " + lowX + "," + lowY + " to " + highX + "," + highY);
        return (highX - lowX + 1) + "\t" + (highY - lowY + 1) + "\t" + darkCovered + "\t" + lightCovered + "\t" + transmitting + "\t" + alpha190;
    }

    private static boolean intermediate(int dark, int light, int shift) {
        int delta = ((light >>> shift) & 255) - ((dark >>> shift) & 255);
        return delta > 5 && delta < LIGHT - DARK - 5;
    }

    private static boolean alpha190(int dark, int light, int shift) {
        int delta = ((light >>> shift) & 255) - ((dark >>> shift) & 255);
        return Math.abs(delta - (LIGHT - DARK) * (255 - 190) / 255F) <= 2F;
    }

    private static void result(Minecraft mc, String msg) throws IOException {
        Files.write(mc.mcDataDir.toPath().resolve("bee-render-result.txt"), (msg + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    public static void require(boolean test, String message) {
        if (!test) throw new AssertionError(message);
    }

    private static void fail(Minecraft mc, Throwable failure) {
        finished = true;
        FMLLog.log.error("Bee render probe failed", failure);
        String diagnosis = failure instanceof BeeDisplayPlan.InvalidPlan ? failure.getMessage() : failure.toString();
        try { result(mc, "FAIL: " + diagnosis); } catch (IOException error) { FMLLog.log.error("Cannot write result", error); }
        mc.shutdown();
    }
}
