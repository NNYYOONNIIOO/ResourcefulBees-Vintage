package local.rb112.beerender.shadow;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Exercises the stock shadow pass on two network-tracked bees, not a replacement renderer. */
@Mod(modid = BeeWorldShadowProbe.ID, name = "Bee World Shadow Probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = BeeWorldShadowProbe.ID, value = Side.CLIENT)
public final class BeeWorldShadowProbe {
    static final String ID = "rb112beeworldshadowprobe";
    private static final String RUN = System.getProperty("rb112.beeWorldShadow.runId", "");
    private static final String WORLD = "bee-world-shadow-fixture";
    private static final String[] TYPES = {"resourcefulbees:courier_bee", "farmers_future_delight:bee"};
    private static final String[] RENDERERS = {"com.teamresourceful.resourcefulbees.client.RenderResourcefulBee",
            "xy177.farmersfuturedelight.client.render.RenderBee"};
    private static final int EDGE = 192, MATTE = 204;
    private static final double HEIGHT = .75D;
    private static final boolean[] OPTIONS = {false, true, false};
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static FutureTask<Lane[]> placement;
    private static boolean started, finished;
    private static String waiting = "for the main menu";

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || finished || RUN.isEmpty()) return;
        Minecraft mc = Minecraft.getMinecraft();
        Path profile = mc.mcDataDir.toPath();
        try {
            require(Files.isRegularFile(profile.resolve(".bee-world-shadow-fixture")), "Use the designated slot");
            require(System.nanoTime() - DEADLINE < 0, "Timed out " + waiting);
            if (!started && mc.currentScreen instanceof GuiMainMenu) {
                require(!Files.exists(profile.resolve("saves").resolve(WORLD)), "Need a fresh flat world");
                started = true;
                waiting = "for the integrated connection";
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(55L, GameType.CREATIVE, false, false, WorldType.FLAT));
                return;
            }
            if (started && placement == null && inWorld(mc)) {
                MinecraftServer server = mc.getIntegratedServer();
                require(server != null && mc.world.isRemote, "The probe requires a real integrated connection");
                UUID player = mc.player.getUniqueID();
                placement = new FutureTask<>(() -> place(server, player));
                server.addScheduledTask(placement);
                waiting = "for placement on the integrated server thread";
            }
        } catch (Throwable failure) {
            fail(mc, failure);
        }
    }

    @SubscribeEvent public static void render(TickEvent.RenderTickEvent event) {
        // The normal scene has already rendered, so RenderGlobal has cached the actual camera,
        // world and GameSettings in RenderManager. Capture all six draws in this one frame.
        if (event.phase != TickEvent.Phase.END || finished || placement == null || !placement.isDone()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (!inWorld(mc)) return;
        try {
            Lane[] lanes = placement.get(1, TimeUnit.SECONDS);
            Entity[] bees = new Entity[lanes.length];
            for (int i = 0; i < lanes.length; ++i) {
                Lane lane = lanes[i];
                Entity bee = mc.world.getEntityByID(lane.id);
                waiting = "for tracked " + TYPES[i] + " #" + lane.id + " above " + lane.floor;
                if (bee == null || bee.ticksExisted < 3 || !lane.matches(bee)) return;
                require(bee instanceof EntityLiving && bee.isEntityAlive() && !bee.isInvisible()
                        && !((EntityLiving) bee).isChild() && !bee.canRenderOnFire()
                        && lane.uuid.equals(bee.getUniqueID())
                        && new ResourceLocation(TYPES[i]).equals(EntityList.getKey(bee)), "Wrong tracked bee in lane " + i);
                waiting = "for lit client quartz under " + TYPES[i] + " at " + lane.floor;
                if (!brightFloor(mc, lane.floor)) return;
                bees[i] = bee;
            }
            waiting = "during GPU capture";
            writeCapture(mc, mc.mcDataDir.toPath(), lanes, bees);
            FMLLog.log.info("Bee world shadow capture written: {}", RUN);
            finished = true;
            mc.shutdown();
        } catch (Throwable failure) {
            fail(mc, failure);
        }
    }

    private static boolean inWorld(Minecraft mc) {
        return mc.world != null && mc.player != null && mc.currentScreen == null && !mc.isGamePaused();
    }

    private static void fail(Minecraft mc, Throwable failure) {
        finished = true;
        FMLLog.log.error("Bee world shadow witness failed " + waiting, failure);
        mc.shutdown();
    }

    private static Lane[] place(MinecraftServer server, UUID id) {
        EntityPlayerMP host = server.getPlayerList().getPlayerByUUID(id);
        require(host != null, "No server player for the client");
        WorldServer world = host.getServerWorld();
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.setWorldTime(6000);
        Lane[] lanes = new Lane[TYPES.length];
        for (int i = 0; i < lanes.length; ++i) {
            BlockPos floor = host.getPosition().add(i == 0 ? -3 : 3, 4, 3);
            for (int x = -1; x <= 1; ++x) for (int z = -1; z <= 1; ++z) {
                BlockPos block = floor.add(x, 0, z);
                require(world.setBlockState(block, Blocks.QUARTZ_BLOCK.getDefaultState(), 3), "Could not place floor: " + block);
            }
            Entity entity = EntityList.createEntityByIDFromName(new ResourceLocation(TYPES[i]), world);
            require(entity instanceof EntityLiving, "Could not create " + TYPES[i]);
            EntityLiving bee = (EntityLiving) entity;
            bee.setNoAI(true);
            bee.setNoGravity(true);
            bee.setLocationAndAngles(floor.getX() + .5D, floor.getY() + 1D + HEIGHT, floor.getZ() + .5D, 0F, 0F);
            require(world.spawnEntity(bee), "Could not spawn " + TYPES[i]);
            lanes[i] = new Lane(floor, bee.getEntityId(), bee.getUniqueID());
        }
        return lanes;
    }

    private static boolean brightFloor(Minecraft mc, BlockPos center) {
        for (int x = -1; x <= 1; ++x) for (int z = -1; z <= 1; ++z) {
            BlockPos floor = center.add(x, 0, z);
            if (mc.world.getBlockState(floor).getBlock() != Blocks.QUARTZ_BLOCK
                    || !mc.world.isAirBlock(floor.up()) || mc.world.getLightFromNeighbors(floor.up()) < 10) return false;
        }
        return true;
    }

    private static void writeCapture(Minecraft mc, Path profile, Lane[] lanes, Entity[] bees) throws IOException {
        RenderManager manager = mc.getRenderManager();
        require(OpenGlHelper.isFramebufferEnabled() && !mc.gameSettings.anaglyph, "Need RGB framebuffer support");
        boolean originalShadows = mc.gameSettings.entityShadows;
        require(manager.options == mc.gameSettings && originalShadows && manager.isRenderShadow(),
                "Start from the actual world render cache with entity shadows enabled");
        JsonObject witness = new JsonObject();
        witness.addProperty("protocol", "rb112-bee-world-shadow/v1");
        witness.addProperty("run_id", RUN);
        witness.addProperty("gpu", GL11.glGetString(GL11.GL_RENDERER));
        witness.addProperty("integrated_remote", mc.getIntegratedServer() != null && mc.world.isRemote);
        witness.addProperty("edge", EDGE);
        witness.addProperty("matte", MATTE);
        JsonArray rows = new JsonArray();
        witness.add("lanes", rows);
        BufferedImage contact = new BufferedImage(EDGE * OPTIONS.length, EDGE * lanes.length, BufferedImage.TYPE_INT_RGB);
        try (OutputStream raw = Files.newOutputStream(profile.resolve("frames.rgb"), StandardOpenOption.CREATE_NEW)) {
            for (int i = 0; i < lanes.length; ++i) {
                Lane lane = lanes[i];
                Entity bee = bees[i];
                Render<?> renderer = manager.getEntityRenderObject(bee);
                require(renderer != null && RENDERERS[i].equals(renderer.getClass().getName()), "Wrong live renderer for " + TYPES[i]);
                double distance2 = manager.getDistanceToCamera(bee.posX, bee.posY, bee.posZ);
                require(distance2 >= 0D && distance2 < 100D, "Too far from the real render camera: " + distance2);
                JsonObject row = new JsonObject();
                row.addProperty("type", TYPES[i]);
                row.addProperty("renderer", renderer.getClass().getName());
                row.addProperty("entity_id", bee.getEntityId());
                row.addProperty("uuid", bee.getUniqueID().toString());
                row.addProperty("floor", lane.floor.getX() + "," + lane.floor.getY() + "," + lane.floor.getZ());
                row.addProperty("client_tick", bee.ticksExisted);
                row.addProperty("height", bee.posY - lane.floor.getY() - 1D);
                row.addProperty("distance2", distance2);
                row.addProperty("light", mc.world.getLightFromNeighbors(lane.floor.up()));
                row.addProperty("manager_shadows", manager.isRenderShadow());
                JsonArray options = new JsonArray();
                row.add("options", options);
                for (int j = 0; j < OPTIONS.length; ++j) {
                    mc.gameSettings.entityShadows = OPTIONS[j];
                    options.add(mc.gameSettings.entityShadows);
                    byte[] frame = draw(mc, manager, bee, lane.floor);
                    raw.write(frame);
                    for (int y = 0; y < EDGE; ++y) for (int x = 0; x < EDGE; ++x) {
                        int p = 3 * (y * EDGE + x);
                        contact.setRGB(j * EDGE + x, i * EDGE + y,
                                (frame[p] & 255) << 16 | (frame[p + 1] & 255) << 8 | (frame[p + 2] & 255));
                    }
                }
                rows.add(row);
            }
        } finally {
            mc.gameSettings.entityShadows = originalShadows;
        }
        require(ImageIO.write(contact, "PNG", profile.resolve("contact.png").toFile()), "No PNG writer");
        Files.write(profile.resolve("result.json"), witness.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static byte[] draw(Minecraft mc, RenderManager manager, Entity bee, BlockPos floor) {
        require(manager.isRenderShadow(), "A previous draw disabled the shadow pass");
        Framebuffer fbo = new Framebuffer(EDGE, EDGE, true);
        require(fbo.framebufferObject > 0, "Could not create an actual framebuffer");
        GL11.glDisable(GL11.GL_SCISSOR_TEST);
        GlStateManager.colorMask(true, true, true, true);
        GlStateManager.depthMask(true);
        fbo.setFramebufferColor(MATTE / 255F, MATTE / 255F, MATTE / 255F, 1F);
        fbo.framebufferClear();
        fbo.bindFramebuffer(true);
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.ortho(-1.25D, 1.25D, -.9D, 1.55D, -8D, 8D);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        try {
            GlStateManager.rotate(47F, 1F, 0F, 0F);
            mc.entityRenderer.disableLightmap();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.enableTexture2D();
            GlStateManager.disableLighting();
            GlStateManager.disableFog();
            GlStateManager.disableBlend();
            GlStateManager.enableDepth();
            GlStateManager.depthFunc(GL11.GL_LEQUAL);
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
            GlStateManager.color(1F, 1F, 1F, 1F);
            // Last boolean suppresses debug hitboxes only. Vanilla calls doRenderShadowAndFire
            // in its regular non-outline pass, using its actual options and camera/world cache.
            manager.renderEntity(bee, 0D, bee.posY - floor.getY() - 1D, 0D, 0F, 1F, true);
            ByteBuffer pixels = BufferUtils.createByteBuffer(4 * EDGE * EDGE);
            GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            require(GL11.glGetError() == GL11.GL_NO_ERROR, "GPU readback failed after registered world render");
            byte[] frame = new byte[3 * EDGE * EDGE];
            for (int y = 0; y < EDGE; ++y) for (int x = 0; x < EDGE; ++x) {
                int src = 4 * ((EDGE - 1 - y) * EDGE + x), dst = 3 * (y * EDGE + x);
                for (int c = 0; c < 3; ++c) frame[dst + c] = pixels.get(src + c);
            }
            return frame;
        } finally {
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            fbo.deleteFramebuffer();
            mc.getFramebuffer().bindFramebuffer(true);
        }
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException(reason);
    }

    private static final class Lane {
        final BlockPos floor;
        final int id;
        final UUID uuid;

        Lane(BlockPos floor, int id, UUID uuid) {
            this.floor = floor;
            this.id = id;
            this.uuid = uuid;
        }

        boolean matches(Entity bee) {
            return Math.abs(bee.posX - (floor.getX() + .5D)) < .01D && Math.abs(bee.posZ - (floor.getZ() + .5D)) < .01D
                    && Math.abs(bee.posY - (floor.getY() + 1D + HEIGHT)) < .01D;
        }
    }
}
