package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.texture.ITickableTextureObject;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.ResourcePackRepository;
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
import org.lwjgl.opengl.GL13;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Reads back the real GL texture bound by the registered world/preview renderer. */
@Mod(modid = BeeperAnimationProbe.ID, name = "Beeper Animation Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = BeeperAnimationProbe.ID, value = Side.CLIENT)
public final class BeeperAnimationProbe {
    static final String ID = "rb112beeperanimationprobe";
    private static final String WORLD = "beeper-animation-fixture", PACK = "beeper-still.zip";
    private static final String RUN = System.getProperty("rb112.beeperAnimation.runId", "");
    private static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "beeper_bee");
    private static final ResourceLocation CALM = new ResourceLocation("resourcefulbees", "textures/entity/creeper/creeper_bee.png");
    private static final ResourceLocation ANGRY = new ResourceLocation("resourcefulbees", "textures/entity/creeper/creeper_bee_angry.png");
    private static final int EDGE = 224, ROW = EDGE + 20, GRAY = 24, MATTE = GRAY * 0x010101;
    private static final int TOTAL = 10;
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static boolean launched, finished;
    private static int elapsed = -1, stage;
    private static EntityResourcefulBee world, preview;
    private static RenderResourcefulBee renderer;
    private static ITextureObject initialAngry;
    private static BufferedImage contact;
    private static final JsonArray SAMPLES = new JsonArray();

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished || RUN.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        Path root = mc.mcDataDir.toPath();
        try {
            require(Files.isRegularFile(root.resolve(".beeper-animation-fixture")), "Use the designated probe slot");
            require(System.nanoTime() - DEADLINE < 0, "Timed out waiting for the Beeper world/texture ticks");
            if (!launched && mc.currentScreen instanceof GuiMainMenu) {
                require(!Files.exists(root.resolve("saves").resolve(WORLD)), "Beeper requires a fresh save");
                launched = true;
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(53, GameType.CREATIVE, false, false, WorldType.FLAT));
                return;
            }
            if (!launched || mc.world == null || mc.player == null || mc.currentScreen != null || mc.isGamePaused()) return;
            // Vanilla calls TextureManager.tick earlier in this unpaused client tick. Do not drive it here.
            int tick = ++elapsed;
            if (stage == 0) {
                if (tick == 0) {
                    setup(mc);
                    sample(mc, "calm-before", 0, false);
                    sample(mc, "bundled", 0, true);
                } else if (tick == 5 || tick == 10 || tick == 20) {
                    sample(mc, "bundled", tick, true);
                }
                if (tick == 20) {
                    reload(mc, true);
                    stage = 1;
                    elapsed = 0;
                    sample(mc, "static", 0, true);
                }
            } else if (stage == 1 && tick == 10) {
                sample(mc, "static", tick, true);
                reload(mc, false);
                stage = 2;
                elapsed = 0;
                sample(mc, "restored", 0, true);
            } else if (stage == 2 && tick == 10) {
                sample(mc, "restored", tick, true);
                sample(mc, "calm-after", tick, false);
                finish(mc, root);
            }
        } catch (Throwable failure) {
            FMLLog.log.error("Beeper animation witness failed after stage {} / tick {}", stage, elapsed, failure);
            finished = true;
            mc.shutdown();
        }
    }

    private static void setup(Minecraft mc) {
        require(OpenGlHelper.isFramebufferEnabled() && !mc.gameSettings.anaglyph, "Require ordinary RGBA framebuffer support");
        world = bee(mc);
        preview = bee(mc);
        GuiEntityPreview.prepare(preview);
        preview.ticksExisted = world.ticksExisted;
        Render<EntityResourcefulBee> actual = mc.getRenderManager().getEntityRenderObject(world);
        require(actual instanceof RenderResourcefulBee && actual == mc.getRenderManager().<EntityResourcefulBee>getEntityRenderObject(preview),
                "No common registered Beeper world/preview renderer");
        renderer = (RenderResourcefulBee) actual;
        contact = new BufferedImage(160 + 2 * EDGE, TOTAL * ROW, BufferedImage.TYPE_INT_RGB);
    }

    private static EntityResourcefulBee bee(Minecraft mc) {
        Entity entity = EntityList.createEntityByIDFromName(SPECIES, mc.world);
        require(entity instanceof EntityResourcefulBee, "Unregistered " + SPECIES);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.setLocationAndAngles(mc.player.posX, mc.player.posY + 2, mc.player.posZ, 0F, 0F);
        bee.setGrowingAge(0);
        bee.setNoAI(true);
        bee.ticksExisted = 120;
        return bee;
    }

    private static void reload(Minecraft mc, boolean enable) {
        ResourcePackRepository repository = mc.getResourcePackRepository();
        repository.updateRepositoryEntriesAll();
        List<ResourcePackRepository.Entry> found = repository.getRepositoryEntriesAll().stream()
                .filter(entry -> PACK.equals(entry.getResourcePackName())).collect(Collectors.toList());
        require(found.size() == 1, "Static control resource pack is missing or duplicated");
        repository.setRepositories(enable ? found : Collections.emptyList());
        mc.refreshResources();
    }

    private static void sample(Minecraft mc, String phase, int tick, boolean angry) throws IOException {
        ResourceLocation texture = angry ? ANGRY : CALM;
        world.setAnger(angry ? 400 : 0);
        preview.setAnger(world.getAnger());
        require(world.getAnger() == (angry ? 400 : 0) && preview.getAnger() == world.getAnger(), "Fixture lost the requested anger");
        RenderManager manager = mc.getRenderManager();
        BufferedImage scene = mesh(mc, () -> manager.renderEntity(world, 0, 0, 0, 0F, .25F, true));
        BufferedImage gui = mesh(mc, () -> renderer.renderPreview(preview, .25F));
        ITextureObject object = mc.getTextureManager().getTexture(texture);
        require(object != null, "Actual draw did not load " + texture);
        if (angry && initialAngry == null) initialAngry = object;
        BufferedImage atlas = readAtlas(object);

        JsonObject row = new JsonObject();
        row.addProperty("phase", phase);
        row.addProperty("tick", tick);
        row.addProperty("atlas_width", atlas.getWidth());
        row.addProperty("atlas_height", atlas.getHeight());
        row.addProperty("atlas_argb", digest(atlas));
        row.addProperty("tickable", object instanceof ITickableTextureObject);
        row.addProperty("same_angry_object", object == initialAngry);
        row.addProperty("world_argb", digest(scene));
        row.addProperty("world_pixels", covered(scene));
        row.addProperty("preview_argb", digest(gui));
        row.addProperty("preview_pixels", covered(gui));
        try (IResource resource = mc.getResourceManager().getResource(texture)) {
            row.addProperty("pack", resource.getResourcePackName());
        }

        int y = SAMPLES.size() * ROW;
        Graphics2D graphics = contact.createGraphics();
        try {
            graphics.setColor(new Color(MATTE));
            graphics.fillRect(0, y, contact.getWidth(), ROW);
            graphics.setColor(Color.WHITE);
            graphics.drawString(phase + " / " + tick, 4, y + 14);
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            graphics.drawImage(atlas, 4, y + 20, 144, Math.min(EDGE, 144 * atlas.getHeight() / atlas.getWidth()), null);
            graphics.drawImage(scene, 160, y + 20, null);
            graphics.drawImage(gui, 160 + EDGE, y + 20, null);
        } finally {
            graphics.dispose();
        }
        SAMPLES.add(row);
    }

    private static BufferedImage mesh(Minecraft mc, Runnable draw) {
        Framebuffer fbo = new Framebuffer(EDGE, EDGE, true);
        require(fbo.framebufferObject > 0, "Could not create real offscreen framebuffer");
        RenderManager manager = mc.getRenderManager();
        boolean shadows = manager.isRenderShadow();
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        fbo.setFramebufferColor(GRAY / 255F, GRAY / 255F, GRAY / 255F, 1F);
        fbo.framebufferClear();
        fbo.bindFramebuffer(true);
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.ortho(-1, 1, -.85, 1.15, -8, 8);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        try {
            manager.setRenderShadow(false);
            GlStateManager.rotate(12, 1, 0, 0);
            GlStateManager.rotate(34, 0, 1, 0);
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
            draw.run();
            ByteBuffer pixels = BufferUtils.createByteBuffer(4 * EDGE * EDGE);
            GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            require(GL11.glGetError() == GL11.GL_NO_ERROR, "OpenGL framebuffer error during registered render");
            BufferedImage image = decode(pixels, EDGE, EDGE, true);
            require((image.getRGB(1, 1) & 0xffffff) == MATTE && covered(image) > 0, "Empty or clipped Beeper render");
            return image;
        } finally {
            manager.setRenderShadow(shadows);
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            fbo.deleteFramebuffer();
            mc.getFramebuffer().bindFramebuffer(true);
        }
    }

    private static BufferedImage readAtlas(ITextureObject object) {
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        int previous = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GlStateManager.bindTexture(object.getGlTextureId());
            int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            require(width > 0 && width <= 128 && height > 0 && height <= 128, "Unexpected atlas dimensions " + width + "x" + height);
            ByteBuffer pixels = BufferUtils.createByteBuffer(4 * width * height);
            GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            require(GL11.glGetError() == GL11.GL_NO_ERROR, "GL error reading the actual bound atlas");
            return decode(pixels, width, height, false);
        } finally {
            GlStateManager.bindTexture(previous);
            GlStateManager.setActiveTexture(active);
        }
    }

    private static BufferedImage decode(ByteBuffer rgba, int width, int height, boolean flip) {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
            int i = 4 * ((flip ? height - 1 - y : y) * width + x);
            int alpha = flip ? 255 : rgba.get(i + 3) & 255;
            image.setRGB(x, y, alpha << 24 | (rgba.get(i) & 255) << 16 | (rgba.get(i + 1) & 255) << 8 | rgba.get(i + 2) & 255);
        }
        return image;
    }

    private static String digest(BufferedImage image) {
        ByteBuffer bytes = ByteBuffer.allocate(4 * image.getWidth() * image.getHeight());
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) bytes.putInt(image.getRGB(x, y));
        try {
            StringBuilder result = new StringBuilder(64);
            for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes.array())) result.append(String.format("%02x", b & 255));
            return result.toString();
        } catch (NoSuchAlgorithmException failure) {
            throw new AssertionError(failure);
        }
    }

    private static int covered(BufferedImage image) {
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) for (int x = 0; x < image.getWidth(); x++) {
            if ((image.getRGB(x, y) & 0xffffff) != MATTE) ++count;
        }
        return count;
    }

    private static void finish(Minecraft mc, Path root) throws IOException {
        require(SAMPLES.size() == TOTAL, "Beeper sample count changed");
        JsonObject witness = new JsonObject();
        witness.addProperty("run_id", RUN);
        witness.addProperty("gpu", GL11.glGetString(GL11.GL_RENDERER));
        witness.add("samples", SAMPLES);
        require(ImageIO.write(contact, "PNG", root.resolve("contact.png").toFile()), "No contact sheet encoder");
        Files.write(root.resolve("result.json"), witness.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        finished = true;
        mc.shutdown();
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
