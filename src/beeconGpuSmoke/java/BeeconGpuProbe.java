package local.rb112.beecongpu;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbbeecongpuwitness", name = "RB Beecon west-face GPU witness", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = "rbbeecongpuwitness", value = Side.CLIENT)
public final class BeeconGpuProbe {
    private static final String RUN = System.getProperty("rb.beeconGpu.runId", "");
    private static final String WORLD = "RBBeeconGpuWest";
    private static final ResourceLocation BLOCK = new ResourceLocation("resourcefulbees", "ender_beecon");
    private static final String FLUID = "resourcefulbees_honey", STILL = "resourcefulbees:block/honey/honey_still";
    private static final String TILE = "com.teamresourceful.resourcefulbees.beecon.TileBeecon";
    private static final String RENDERER = "com.teamresourceful.resourcefulbees.client.RenderBeecon";
    private static final int EDGE = 160, TILE_SIDE = 16, AMOUNT = 32000, CAPACITY = 64000, META = 3;
    private static final int OTHER_PHASE = 16;
    private static final ByteBuffer PIXELS = BufferUtils.createByteBuffer(TILE_SIDE * TILE_SIDE * 4);
    private static int stage, tick, lastRead = -1, otherTick, observations;
    private static long deadline;
    private static BlockPos at;
    private static Future<?> placed;
    private static int serverAmount;
    private static byte[] other;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || RUN.isEmpty() || stage == 4) return;
        Minecraft mc = Minecraft.getMinecraft();
        ++tick;
        try {
            require(stage == 0 || System.nanoTime() < deadline,
                    "Timed out at stage=" + stage + " phase16_tick=" + otherTick + " atlas_reads=" + observations);
            if (stage == 0 && mc.currentScreen instanceof GuiMainMenu) {
                Path profile = mc.mcDataDir.toPath();
                require(RUN.matches("[a-f0-9]{32}") && Files.isRegularFile(profile.resolve(".rb-beecon-gpu"))
                        && !Files.exists(profile.resolve("saves/" + WORLD)), "Use a fresh staged profile");
                require(OpenGlHelper.isFramebufferEnabled() && mc.gameSettings.mipmapLevels == 0
                        && !mc.gameSettings.anaglyph, "Requires ordinary RGB, an FBO, and fixture mipmap level 0");
                mc.gameSettings.hideGUI = true;
                mc.gameSettings.pauseOnLostFocus = false;
                setStage(1, 140);
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(55032000L, GameType.CREATIVE,
                        false, false, WorldType.FLAT));
            } else if (stage == 1 && mc.world != null && mc.player != null && mc.getIntegratedServer() != null) {
                require(mc.world.isRemote && mc.player.dimension == 0, "Expected overworld integrated client");
                at = mc.player.getPosition().add(3, 2, 0);
                WorldServer world = mc.getIntegratedServer().getWorld(0);
                BlockPos position = at;
                placed = world.addScheduledTask(() -> { serverAmount = place(world, position); });
                setStage(2, 35);
            } else if (stage == 2 && placed.isDone()) {
                placed.get();
                TileEntity tile = mc.world.getTileEntity(at);
                if (tile == null || filled(tile) == null) return; // wait for the real tank update packet
                checkTile(mc.world, at);
                require(filled(tile).amount == AMOUNT && serverAmount == AMOUNT, "Wrong synced fill");
                setStage(3, 35);
                FMLLog.log.info("RB_BEEcon_GPU WORLD_READY {} amount={}", at, serverAmount);
            }
        } catch (Exception | AssertionError | LinkageError e) {
            fail(mc, e);
        }
    }

    @SubscribeEvent public static void worldLast(RenderWorldLastEvent event) {
        if (stage != 3 || tick == lastRead) return;
        lastRead = tick;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            TileEntity tile = checkTile(mc.world, at);
            FluidStack stack = filled(tile);
            require(stack != null && stack.amount == AMOUNT && mc.world.isRemote && mc.getIntegratedServer() != null,
                    "Integrated client lost the actual half-filled tile");
            require(STILL.equals(stack.getFluid().getStill(stack).toString()), "Wrong registered still material");
            TextureMap atlas = mc.getTextureMapBlocks();
            require(mc.getTextureManager().getTexture(TextureMap.LOCATION_BLOCKS_TEXTURE) == atlas,
                    "Wrong live blocks atlas object");
            TextureAtlasSprite sprite = atlas.getAtlasSprite(STILL);
            int id = atlas.getGlTextureId();
            require(id > 0 && STILL.equals(sprite.getIconName()) && sprite.getIconWidth() == TILE_SIDE
                    && sprite.getIconHeight() == TILE_SIDE && sprite.hasAnimationMetadata() && sprite.getFrameCount() == 32,
                    "Missing the actual animated ordinary honey sprite");
            byte[] uploaded = readSprite(id, sprite);
            ++observations;
            if (other == null && Arrays.equals(uploaded, frame(sprite, OTHER_PHASE))) {
                other = uploaded;
                otherTick = tick;
                FMLLog.log.info("RB_BEEcon_GPU ATLAS_PHASE_16 tick={}", tick);
                return;
            }
            if (other == null || !Arrays.equals(uploaded, frame(sprite, 0))) return;
            require(!Arrays.equals(other, uploaded), "Two distinct atlas uploads not observed");
            capture(mc, tile, atlas, sprite, id, uploaded, event.getPartialTicks());
            stage = 4;
            FMLLog.log.info("RB_BEEcon_GPU OBSERVED {}", RUN);
            mc.shutdown();
        } catch (Exception | AssertionError | LinkageError e) {
            fail(mc, e);
        }
    }

    private static int place(WorldServer world, BlockPos at) {
        require(!world.isRemote && world.isBlockLoaded(at) && world.isAirBlock(at) && world.isAirBlock(at.down()),
                "Witness needs an empty loaded location without a lower tank");
        Block block = Block.REGISTRY.getObject(BLOCK);
        require(BLOCK.equals(block.getRegistryName()) && world.setBlockState(at, block.getStateFromMeta(META), 3),
                "Could not place real Beecon");
        TileEntity tile = checkTile(world, at);
        Fluid fluid = FluidRegistry.getFluid(FLUID);
        require(fluid != null && filled(tile) == null, "Expected valid fluid and an empty new tile");
        require(handler(tile).fill(new FluidStack(fluid, AMOUNT), true) == AMOUNT, "Server rejected half fill");
        return filled(tile).amount;
    }

    private static TileEntity checkTile(World world, BlockPos at) {
        IBlockState state = world.getBlockState(at);
        Block block = state.getBlock();
        TileEntity tile = world.getTileEntity(at);
        require(BLOCK.equals(block.getRegistryName()) && block.getMetaFromState(state) == META
                && tile != null && TILE.equals(tile.getClass().getName()) && tile.getWorld() == world && !tile.isInvalid(),
                "Wrong block/tile or beam/sound/water bit");
        return tile;
    }

    private static IFluidHandler handler(TileEntity tile) {
        IFluidHandler tank = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, null);
        require(tank != null, "Tile lost real fluid capability");
        return tank;
    }

    private static FluidStack filled(TileEntity tile) {
        IFluidTankProperties[] properties = handler(tile).getTankProperties();
        require(properties.length == 1 && properties[0].getCapacity() == CAPACITY, "Unexpected actual tank capacity");
        FluidStack stack = properties[0].getContents();
        if (stack != null) require(FLUID.equals(stack.getFluid().getName()), "Unexpected fluid in witness tank");
        return stack;
    }

    private static byte[] frame(TextureAtlasSprite sprite, int index) {
        int[][] levels = sprite.getFrameTextureData(index);
        require(levels.length == 1 && levels[0].length == TILE_SIDE * TILE_SIDE, "Unexpected original sprite level 0");
        byte[] data = new byte[TILE_SIDE * TILE_SIDE * 4];
        for (int i = 0; i < levels[0].length; i++) {
            int argb = levels[0][i], p = i * 4;
            data[p] = (byte) (argb >>> 16);
            data[p + 1] = (byte) (argb >>> 8);
            data[p + 2] = (byte) argb;
            data[p + 3] = (byte) (argb >>> 24);
        }
        return data;
    }

    private static byte[] readSprite(int texture, TextureAtlasSprite sprite) {
        // Attach level zero only to READ. Never clear/draw into this FBO or write to the atlas.
        int previous = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        int fbo = OpenGlHelper.glGenFramebuffers();
        require(fbo > 0, "Cannot allocate temporary atlas read FBO");
        try {
            OpenGlHelper.glBindFramebuffer(OpenGlHelper.GL_FRAMEBUFFER, fbo);
            OpenGlHelper.glFramebufferTexture2D(OpenGlHelper.GL_FRAMEBUFFER, OpenGlHelper.GL_COLOR_ATTACHMENT0,
                    GL11.GL_TEXTURE_2D, texture, 0);
            require(OpenGlHelper.glCheckFramebufferStatus(OpenGlHelper.GL_FRAMEBUFFER) == OpenGlHelper.GL_FRAMEBUFFER_COMPLETE,
                    "Actual atlas level 0 is not framebuffer-readable");
            GL11.glReadBuffer(OpenGlHelper.GL_COLOR_ATTACHMENT0);
            PIXELS.clear();
            GL11.glReadPixels(sprite.getOriginX(), sprite.getOriginY(), TILE_SIDE, TILE_SIDE, GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE, PIXELS);
            glOk("atlas readback");
            byte[] raw = new byte[PIXELS.capacity()];
            PIXELS.get(raw);
            return raw;
        } finally {
            OpenGlHelper.glBindFramebuffer(OpenGlHelper.GL_FRAMEBUFFER, previous);
            OpenGlHelper.glDeleteFramebuffers(fbo);
        }
    }

    private static void capture(Minecraft mc, TileEntity tile, TextureMap atlas, TextureAtlasSprite sprite,
                                int id, byte[] uploaded, float partialTick) throws IOException {
        TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        TileEntitySpecialRenderer<TileEntity> renderer = dispatcher.getRenderer(tile);
        require(dispatcher.world == mc.world && dispatcher.renderEngine == mc.getTextureManager() && !tile.hasFastRenderer()
                && renderer != null && RENDERER.equals(renderer.getClass().getName()), "Missing registered stock Beecon TESR");
        JsonObject proof = new JsonObject();
        proof.addProperty("protocol", "rb112-beecon-gpu/v1");
        proof.addProperty("run_id", RUN);
        proof.addProperty("projection", "west:+z-right:y-up:ortho-v1");
        proof.addProperty("edge", EDGE);
        proof.addProperty("integrated_remote", mc.world.isRemote && mc.getIntegratedServer() != null);
        proof.addProperty("block", BLOCK.toString());
        JsonArray pos = new JsonArray();
        pos.add(at.getX()); pos.add(at.getY()); pos.add(at.getZ());
        proof.add("pos", pos);
        proof.addProperty("metadata", META);
        proof.addProperty("server_mb", serverAmount);
        proof.addProperty("client_mb", filled(tile).amount);
        proof.addProperty("capacity_mb", CAPACITY);
        proof.addProperty("fluid", FLUID);
        proof.addProperty("renderer", renderer.getClass().getName());
        proof.addProperty("gl_vendor", GL11.glGetString(GL11.GL_VENDOR));
        proof.addProperty("gl_renderer", GL11.glGetString(GL11.GL_RENDERER));
        proof.addProperty("gl_version", GL11.glGetString(GL11.GL_VERSION));
        proof.addProperty("sprite", sprite.getIconName());
        proof.addProperty("frame_count", sprite.getFrameCount());
        proof.addProperty("phase16_tick", otherTick);
        proof.addProperty("phase0_tick", tick);
        proof.addProperty("atlas_reads", observations);
        proof.addProperty("sprite_x", sprite.getOriginX());
        proof.addProperty("sprite_y", sprite.getOriginY());
        proof.addProperty("atlas_id", id);

        int previous = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int matrix = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        IntBuffer viewport = BufferUtils.createIntBuffer(16);
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
        int originalTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        Framebuffer fbo = new Framebuffer(EDGE, EDGE, true);
        require(fbo.framebufferObject > 0, "No actual offscreen render target");
        GlStateManager.matrixMode(GL11.GL_TEXTURE);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        GlStateManager.ortho(-.125D, 1.125D, -.375D, .875D, -2D, 2D);
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
        GlStateManager.loadIdentity();
        byte[] raw;
        try {
            GlStateManager.rotate(90F, 0F, 1F, 0F); // look from west: x becomes depth, +z becomes screen right
            mc.entityRenderer.disableLightmap();
            GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
            GlStateManager.enableTexture2D();
            GlStateManager.disableLighting();
            GlStateManager.disableFog();
            GlStateManager.enableCull();
            GlStateManager.cullFace(GlStateManager.CullFace.BACK);
            GL11.glFrontFace(GL11.GL_CCW);
            GL11.glDisable(GL11.GL_SCISSOR_TEST);
            GlStateManager.enableDepth();
            GlStateManager.depthMask(true);
            GlStateManager.depthFunc(GL11.GL_LEQUAL);
            GlStateManager.colorMask(true, true, true, true);
            GlStateManager.enableAlpha();
            GlStateManager.alphaFunc(GL11.GL_GREATER, .1F);
            GlStateManager.disableBlend(); // the stock TESR enables and sets its own blend function
            GlStateManager.color(1F, 1F, 1F, 1F);
            fbo.setFramebufferColor(32F / 255F, 48F / 255F, 64F / 255F, 1F);
            fbo.framebufferClear();
            fbo.bindFramebuffer(true);
            GlStateManager.bindTexture(0);
            proof.addProperty("binding_before", GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D));
            glOk("before real Beecon TESR");
            dispatcher.render(tile, 0D, 0D, 0D, partialTick, -1, 1F);
            int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            require(bound == id && id == atlas.getGlTextureId()
                    && GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE) == OpenGlHelper.defaultTexUnit,
                    "The TESR did not bind this blocks atlas on the active primary unit");
            proof.addProperty("binding_after", bound);
            proof.addProperty("atlas_width", GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH));
            proof.addProperty("atlas_height", GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT));
            proof.addProperty("mag_filter", GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER));
            proof.addProperty("max_level", GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL));
            ByteBuffer pixels = BufferUtils.createByteBuffer(EDGE * EDGE * 3);
            GL11.glReadBuffer(OpenGlHelper.GL_COLOR_ATTACHMENT0);
            GL11.glReadPixels(0, 0, EDGE, EDGE, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, pixels);
            glOk("production TESR framebuffer RGB readback");
            raw = new byte[pixels.capacity()];
            pixels.get(raw);
            require(Arrays.equals(uploaded, readSprite(bound, sprite)), "Atlas phase moved across the production draw");
        } finally {
            GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_PROJECTION);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(GL11.GL_TEXTURE);
            GlStateManager.popMatrix();
            GlStateManager.matrixMode(matrix);
            fbo.deleteFramebuffer();
            OpenGlHelper.glBindFramebuffer(OpenGlHelper.GL_FRAMEBUFFER, previous);
            GlStateManager.viewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
            GlStateManager.bindTexture(originalTexture);
            GlStateManager.setActiveTexture(active);
        }
        Path profile = mc.mcDataDir.toPath();
        Files.write(profile.resolve("west.rgb"), raw, StandardOpenOption.CREATE_NEW);
        Files.write(profile.resolve("atlas-phase00.rgba"), uploaded, StandardOpenOption.CREATE_NEW);
        Files.write(profile.resolve("atlas-phase16.rgba"), other, StandardOpenOption.CREATE_NEW);
        Files.write(profile.resolve("witness.json"), (proof.toString() + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW);
    }

    private static void glOk(String stage) {
        int error = GL11.glGetError();
        require(error == GL11.GL_NO_ERROR, stage + " GL error 0x" + Integer.toHexString(error));
    }

    private static void setStage(int value, int seconds) {
        stage = value;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }

    private static void fail(Minecraft mc, Throwable e) {
        FMLLog.log.error("RB_BEEcon_GPU FAILED stage=" + stage + " phase16_tick=" + otherTick + " atlas_reads=" + observations, e);
        stage = 4;
        mc.shutdown();
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
