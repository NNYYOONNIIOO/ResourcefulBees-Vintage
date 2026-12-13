package local.rb112.r94honeyoverlay;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.shader.Framebuffer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.RenderBlockOverlayEvent;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.client.event.RenderHandEvent;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.EXTFramebufferObject;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import java.io.FileNotFoundException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Opt-in stock client witness. Never draws a reference or calls an overlay renderer. */
@Mod(modid = HoneyOverlayProbe.ID, name = "RB R94 Honey Overlay Visual Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = HoneyOverlayProbe.ID, value = Side.CLIENT)
public final class HoneyOverlayProbe {
    static final String ID = "rbr94honeyoverlay";
    private static final String WORLD = "rb112-r94-honey-overlay", PREFIX = "rb.r94HoneyOverlay.";
    private static final long SEED = 94051222L;
    private static final int WIDTH = 256, HEIGHT = 192, FRAMES_PER_CASE = 2;
    private static final String RUN = System.getProperty(PREFIX + "run", "");
    private static final boolean ENABLED = Boolean.getBoolean(PREFIX + "enabled");
    private static final String R94 = "41baf547a4f660e8f2b446613fb2b4a866daffd662e2edfe949b213674a04f43";
    private static final String R93 = "8150924ecf51c6439e1e509cf122b110c8e976a9813f1b6b8eae768dc4cdc251";
    private static final String FFD = "6bf5dce03cca58b9e0a448df329a9401f6b4215b639010e700634f2099e31b76";
    private static final String AIR = "minecraft:air", WATER = "minecraft:water";
    private static final String HONEY = "resourcefulbees:honey_fluid_block", CUSTOM = "resourcefulbees:rainbow_honey_fluid_block";
    private static final ResourceLocation ORDINARY_TEXTURE = texture("honey_underwater"), CUSTOM_TEXTURE = texture("custom_honey_underwater");

    private enum Scene {
        DRY("dry", 0, AIR, 0.72, 0), WATER_CONTROL("water", 1, WATER, 0.72, 0),
        ORDINARY("ordinary", 2, HONEY, 0.72, 0), ORDINARY_RISE("ordinary-rise", 2, HONEY, 0.95, 0),
        RAINBOW("custom", 3, CUSTOM, 0.72, 0), RAINBOW_THIRD("custom-third", 3, CUSTOM, 0.72, 1),
        RAINBOW_RETURN("custom-return", 3, CUSTOM, 0.72, 0), RAINBOW_RISE("custom-rise", 3, CUSTOM, 0.95, 0);

        final String label, block;
        final int column, view;
        final double eye;
        Scene(String label, int column, String block, double eye, int view) {
            this.label = label; this.column = column; this.block = block; this.eye = eye; this.view = view;
        }
        ResourceLocation overlay() {
            if (view != 0 || eye > 0.9) return null;
            return block.equals(HONEY) ? ORDINARY_TEXTURE : block.equals(CUSTOM) ? CUSTOM_TEXTURE : null;
        }
    }
    private enum Phase { TITLE, JOIN, SETTLE, CAPTURE, STOP, DONE }
    private static Phase phase = Phase.TITLE;
    private static final Scene[] SCENES = Scene.values();
    private static final JsonObject TRACE = new JsonObject();
    private static final JsonArray ROWS = new JsonArray();
    private static Path evidence;
    private static IntegratedServer server;
    private static World world;
    private static NetworkManager connection;
    private static UUID owner;
    private static Future<Placement> action;
    private static Placement placement;
    private static int nextScene, captures, stableTicks, tick, frame;
    private static Frame active;
    private static Throwable failure;
    private static long deadline;
    private static int witnessedFbo;
    private static volatile boolean saving;
    private static volatile int saves;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || phase == Phase.DONE) return;
        ++tick;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            need(phase == Phase.TITLE || System.nanoTime() < deadline, "deadline: " + phase + " case " + nextScene);
            if (failure != null && phase != Phase.STOP) { stop(mc); return; }
            switch (phase) {
                case TITLE:
                    if (mc.currentScreen instanceof GuiMainMenu) start(mc);
                    break;
                case JOIN:
                    if (mc.player == null || mc.world == null || mc.currentScreen != null || mc.getConnection() == null) break;
                    server = mc.getIntegratedServer();
                    world = mc.world;
                    connection = mc.getConnection().getNetworkManager();
                    owner = mc.player.getUniqueID();
                    need(server != null && !server.getPublic() && connection.isLocalChannel() && connection.isChannelOpen(),
                            "not the private integrated host");
                    TRACE.addProperty("owner", owner.toString());
                    TRACE.addProperty("transport", "integrated-local");
                    advance(mc);
                    break;
                case SETTLE:
                    if (action.isDone()) {
                        placement = action.get();
                        stableTicks = ready(mc) ? stableTicks + 1 : 0;
                        if (stableTicks >= 3) phase = Phase.CAPTURE;
                    }
                    break;
                case CAPTURE:
                    need(active == null, "hand event without matching native HUD post");
                    if (captures == FRAMES_PER_CASE) { ++nextScene; advance(mc); }
                    break;
                case STOP:
                    if (server != null && !server.isServerStopped()) break;
                    if (mc.world != null) mc.world.sendQuittingDisconnectingPacket();
                    mc.loadWorld(null);
                    finish(mc);
                    break;
                default: break;
            }
        } catch (Exception | AssertionError error) {
            failed(error);
            if (evidence == null) phase = Phase.DONE; // Never close or touch an unowned client.
            else if (phase == Phase.STOP) finish(mc);
            else stop(mc);
        }
    }

    @SubscribeEvent public static void renderTick(TickEvent.RenderTickEvent event) {
        if (!ENABLED || phase != Phase.CAPTURE || failure != null) return;
        if (event.phase == TickEvent.Phase.START) ++frame;
        else if (active != null) failed(new IllegalStateException("incomplete same-frame hand/HUD bracket"));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void beforeOverlays(RenderHandEvent event) {
        if (!armed()) return;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            need(active == null && ready(mc) && event.getContext() == mc.renderGlobal && event.getRenderPass() == 2,
                    "expected the one native non-anaglyph world pass");
            active = new Frame(mc, event.getPartialTicks());
            // In Forge 2859 this cancels only hand/item drawing. The native overlays are outside that branch.
            event.setCanceled(true);
        } catch (Exception | AssertionError error) { failed(error); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void nativeOverlay(RenderBlockOverlayEvent event) {
        if (active == null || failure != null) return;
        if (active.frame != frame || event.getPlayer() != Minecraft.getMinecraft().player || event.isCanceled()) {
            failed(new IllegalStateException("foreign or canceled native block/water/fire overlay"));
            return;
        }
        active.overlays.add(event.getOverlayType().name());
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void beforeHud(RenderGameOverlayEvent.Pre event) {
        if (!armed() || event.getType() != RenderGameOverlayEvent.ElementType.ALL) return;
        try {
            Minecraft mc = Minecraft.getMinecraft();
            need(active != null && active.frame == frame && active.after == null && ready(mc)
                    && Float.compare(active.partial, event.getPartialTicks()) == 0,
                    "missing same-frame before/HUD-pre bracket");
            active.after = active.read(mc);
            active.afterTextureUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            active.afterBind = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            ResourceLocation wanted = SCENES[nextScene].overlay();
            active.texture = wanted == null ? "-" : wanted.toString();
            need(wanted == null || mc.getTextureManager().getTexture(wanted) instanceof SimpleTexture,
                    "expected real SimpleTexture loaded by native overlay: " + wanted);
        } catch (Exception | AssertionError error) { failed(error); }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterHud(RenderGameOverlayEvent.Post event) {
        if (!armed() || event.getType() != RenderGameOverlayEvent.ElementType.ALL) return;
        try {
            need(active != null && active.frame == frame && active.after != null, "native HUD post missing pre evidence");
            active.write(SCENES[nextScene], captures);
            active = null;
            ++captures;
        } catch (Exception | AssertionError error) { failed(error); }
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (saving && server != null && event.getWorld() == server.getWorld(0)) ++saves;
    }

    private static void start(Minecraft mc) throws Exception {
        String game = System.getProperty(PREFIX + "game", "");
        Path profile = mc.mcDataDir.toPath().toRealPath(), slot = profile.getParent(), run = slot.getParent();
        Path marker = profile.resolve(".rb-r94-honey-overlay");
        need(RUN.matches("[0-9a-f]{32}") && !game.isEmpty() && profile.equals(Paths.get(game).toAbsolutePath().normalize())
                && profile.endsWith("client") && slot.endsWith("rb-active-instance") && run.endsWith("run")
                && run.getParent().endsWith("forge-validation") && Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)
                && Files.size(marker) == 33 && (RUN + "\n").equals(new String(Files.readAllBytes(marker), StandardCharsets.US_ASCII))
                && freshSaves(profile.resolve("saves")), "not a fresh nonce-owned stock client");
        need(!FMLLaunchHandler.isDeobfuscatedEnvironment() && "14.23.5.2859".equals(ForgeVersion.getVersion())
                && "1.8.0_202".equals(System.getProperty("java.version")) && "64".equals(System.getProperty("sun.arch.data.model")),
                "wrong native Forge/Java host");
        String port = loadedJar(profile, "resourcefulbees", "resourcefulbees-port.jar");
        need(port.equals(R94) || port.equals(R93), "expected sealed R94 or R93");
        need(loadedJar(profile, "farmers_future_delight", "farmers-future-delight-9983436.jar").equals(FFD), "expected official FFD 1.7.1");
        String probe = loadedJar(profile, ID, "rb-r94-honey-overlay-srg.jar");
        Path tmp = run.getParent().resolve("tmp");
        need(tmp.toRealPath().equals(tmp), "redirected validation tmp");
        evidence = Files.createDirectory(tmp.resolve("r94-honey-overlay-live-" + RUN));
        TRACE.addProperty("schema", "rb-r94-honey-overlay/v1");
        TRACE.addProperty("run", RUN);
        TRACE.addProperty("port_sha256", port);
        TRACE.addProperty("ffd_sha256", FFD);
        TRACE.addProperty("probe_sha256", probe);
        TRACE.addProperty("forge", ForgeVersion.getVersion());
        TRACE.addProperty("java", System.getProperty("java.version"));
        TRACE.addProperty("world", WORLD);
        TRACE.addProperty("seed", SEED);
        TRACE.add("frames", ROWS);
        need(mc.gameSettings.resourcePacks.isEmpty() && mc.getResourcePackRepository().getRepositoryEntries().isEmpty(), "use bundled assets only");
        try (IResource unexpected = mc.getResourceManager().getResource(new ResourceLocation("resourcefulbees", "block/honey/honey_underwater"))) {
            throw new IllegalStateException("ordinary bare overlay unexpectedly supplied");
        } catch (FileNotFoundException expected) {
            TRACE.addProperty("ordinary_raw_absent", true);
        }
        TRACE.addProperty("ordinary_png_sha256", resourceHash(mc, ORDINARY_TEXTURE));
        TRACE.addProperty("custom_png_sha256", resourceHash(mc, CUSTOM_TEXTURE));
        mc.gameSettings.pauseOnLostFocus = false;
        mc.gameSettings.renderDistanceChunks = 3;
        mc.gameSettings.viewBobbing = false;
        mc.gameSettings.anaglyph = false;
        mc.gameSettings.hideGUI = false;
        mc.gameSettings.thirdPersonView = 0;
        mc.gameSettings.clouds = 0;
        setPhase(Phase.JOIN, 150);
        mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(SEED, GameType.CREATIVE, false, false, WorldType.FLAT));
    }

    private static void advance(Minecraft mc) {
        if (nextScene == SCENES.length) { stop(mc); return; }
        Scene scene = SCENES[nextScene];
        final boolean build = nextScene == 0;
        mc.gameSettings.thirdPersonView = scene.view;
        active = null;
        stableTicks = captures = 0;
        setPhase(Phase.SETTLE, 20);
        action = server.callFromMainThread(() -> stage(scene, build));
    }

    // Integrated-server thread only. A native position packet moves the local player; no client-side world edits.
    private static BlockPos base;
    private static Placement stage(Scene scene, boolean build) {
        EntityPlayerMP p = server.getPlayerList().getPlayerByUUID(owner);
        need(p != null && p.dimension == 0 && p.isCreative() && !p.isSpectator() && p.inventory.isEmpty(), "not the fixture player");
        WorldServer w = p.getServerWorld();
        need(w.getSeed() == SEED && WORLD.equals(w.getWorldInfo().getWorldName()), "wrong fixture world");
        if (build) {
            BlockPos spawn = new BlockPos(p);
            base = new BlockPos((spawn.getX() & ~15) + 2, 64, (spawn.getZ() & ~15) + 7);
            w.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
            w.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            w.setWorldTime(6000L);
            w.getWorldInfo().setRaining(false);
            for (Scene cell : new Scene[]{Scene.DRY, Scene.WATER_CONTROL, Scene.ORDINARY, Scene.RAINBOW}) {
                BlockPos top = base.east(4 * cell.column);
                Block fluid = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(cell.block));
                need(fluid != null && cell.block.equals(String.valueOf(fluid.getRegistryName())), "missing registry block " + cell.block);
                for (int x = -1; x <= 1; ++x) for (int z = -1; z <= 1; ++z) {
                    w.setBlockState(top.add(x, -2, z), Blocks.QUARTZ_BLOCK.getDefaultState(), 2);
                    for (int y = -1; y <= 0; ++y) {
                        IBlockState state = x == 0 && z == 0 ? fluid.getDefaultState() : Blocks.LOG.getDefaultState();
                        w.setBlockState(top.add(x, y, z), state, 2);
                    }
                }
                w.setBlockState(top.up(), Blocks.AIR.getDefaultState(), 2);
            }
        }
        BlockPos top = base.east(4 * scene.column);
        p.capabilities.isFlying = true;
        p.sendPlayerAbilities();
        p.motionX = p.motionY = p.motionZ = 0;
        p.connection.setPlayerLocation(top.getX() + .5, top.getY() + scene.eye - p.getEyeHeight(), top.getZ() + .5, 0F, 0F);
        double eye = p.posY + p.getEyeHeight() - top.getY();
        need(Math.abs(eye - scene.eye) < .001 && cells(w, top, scene), "server source or eye disagrees: " + scene.label);
        return new Placement(top, w.getTotalWorldTime(), eye);
    }

    private static boolean ready(Minecraft mc) {
        EntityPlayerSP p = mc.player;
        if (p == null || mc.world != world || mc.currentScreen != null || mc.getIntegratedServer() != server
                || mc.getConnection() == null || mc.getConnection().getNetworkManager() != connection || !connection.isChannelOpen()
                || mc.isGamePaused() || p.dimension != 0 || !owner.equals(p.getUniqueID()) || mc.getRenderViewEntity() != p
                || !p.isCreative() || !p.capabilities.isFlying || p.isSpectator() || p.isPlayerSleeping() || p.isBurning()
                || !p.getHeldItemMainhand().isEmpty() || !p.getHeldItemOffhand().isEmpty() || p.hurtTime != 0) return false;
        Scene scene = SCENES[nextScene];
        BlockPos top = placement.top;
        return !mc.gameSettings.hideGUI && !mc.gameSettings.anaglyph && !mc.gameSettings.viewBobbing
                && mc.gameSettings.thirdPersonView == scene.view && p.rotationYaw == 0F && p.rotationPitch == 0F
                && Math.abs(p.posX - (top.getX() + .5)) <= .015 && Math.abs(p.posZ - (top.getZ() + .5)) <= .015
                && Math.abs(p.posY + p.getEyeHeight() - top.getY() - scene.eye) <= .015
                && p.getEntityBoundingBox().minY < top.getY()
                && new BlockPos(p.posX, p.posY + p.getEyeHeight(), p.posZ).equals(top) && cells(world, top, scene);
    }

    private static boolean cells(World w, BlockPos top, Scene scene) {
        return source(w.getBlockState(top), scene.block) && source(w.getBlockState(top.down()), scene.block)
                && source(w.getBlockState(top.up()), AIR);
    }

    private static boolean source(IBlockState state, String name) {
        Block block = state.getBlock();
        return name.equals(String.valueOf(block.getRegistryName())) && block.getMetaFromState(state) == 0;
    }

    private static boolean armed() { return phase == Phase.CAPTURE && captures < FRAMES_PER_CASE && failure == null; }
    private static void setPhase(Phase value, int seconds) {
        phase = value;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }
    private static void failed(Throwable error) {
        if (failure == null) {
            failure = error;
            FMLLog.log.error("[R94 honey overlay] " + phase + " case " + nextScene, error);
        }
    }
    private static void stop(Minecraft mc) {
        active = null;
        setPhase(Phase.STOP, 35);
        if (server == null) server = mc.getIntegratedServer();
        if (server == null) { finish(mc); return; }
        server.addScheduledTask(() -> { saving = true; server.initiateShutdown(); });
    }
    private static void finish(Minecraft mc) {
        phase = Phase.DONE;
        boolean detached = mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning()
                && connection != null && !connection.isChannelOpen();
        TRACE.addProperty("detached", detached);
        TRACE.addProperty("saves", saves);
        TRACE.addProperty("status", failure == null && detached && saves > 0
                && ROWS.size() == SCENES.length * FRAMES_PER_CASE ? "COMPLETE" : "FAIL");
        if (failure != null) TRACE.addProperty("failure", failure.toString());
        try { writeFile("trace.json", (TRACE.toString() + "\n").getBytes(StandardCharsets.UTF_8)); }
        catch (Exception error) { FMLLog.log.error("[R94 honey overlay] Could not write trace", error); }
        finally { mc.shutdown(); }
    }

    private static final class Placement {
        final BlockPos top;
        final long tick;
        final double eye;
        Placement(BlockPos top, long tick, double eye) { this.top = top; this.tick = tick; this.eye = eye; }
    }

    private static final class Frame {
        final int frame = HoneyOverlayProbe.frame;
        final int fbo, width, height, x, y, light, textureUnit, bind;
        final double eye, feet;
        final int sourceMeta;
        final String block, above, below;
        final float partial, projectionX, projectionY;
        final byte[] before;
        final JsonArray overlays = new JsonArray();
        byte[] after;
        int afterTextureUnit, afterBind;
        String texture;

        Frame(Minecraft mc, float partial) {
            this.partial = partial;
            Framebuffer f = mc.getFramebuffer();
            fbo = f.framebufferObject;
            width = mc.displayWidth;
            height = mc.displayHeight;
            need(width == 1024 && height == 768 && fbo > 0, "expected stock 1024x768 game framebuffer");
            x = (width - WIDTH) / 2;
            y = (height - HEIGHT) / 2;
            if (witnessedFbo == 0) {
                witnessedFbo = fbo;
                TRACE.addProperty("gl_vendor", glString(GL11.GL_VENDOR));
                TRACE.addProperty("gl_renderer", glString(GL11.GL_RENDERER));
                TRACE.addProperty("gl_version", glString(GL11.GL_VERSION));
            }
            need(witnessedFbo == fbo, "stock framebuffer was replaced");
            FloatBuffer projection = BufferUtils.createFloatBuffer(16);
            GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, projection);
            for (int i = 0; i < 16; i++) {
                if (i != 0 && i != 5 && i != 10 && i != 11 && i != 14) need(projection.get(i) == 0F, "not centered hand projection");
            }
            projectionX = projection.get(0);
            projectionY = projection.get(5);
            need(projection.get(11) == -1F && projectionX > .4 && projectionX < 5
                    && projectionY > .4 && projectionY < 5, "not stock perspective projection");
            textureUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
            bind = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            int top = placement.top.getY();
            eye = mc.player.posY + mc.player.getEyeHeight() - top;
            feet = mc.player.getEntityBoundingBox().minY - top;
            IBlockState source = world.getBlockState(placement.top);
            sourceMeta = source.getBlock().getMetaFromState(source);
            block = String.valueOf(source.getBlock().getRegistryName());
            above = String.valueOf(world.getBlockState(placement.top.up()).getBlock().getRegistryName());
            below = String.valueOf(world.getBlockState(placement.top.down()).getBlock().getRegistryName());
            light = MathHelper.floor(world.getLightBrightness(placement.top) * 255F);
            before = read(mc);
        }

        byte[] read(Minecraft mc) {
            Framebuffer f = mc.getFramebuffer();
            need(f.framebufferObject == fbo && f.framebufferWidth == width && f.framebufferHeight == height
                    && GL11.glGetInteger(EXTFramebufferObject.GL_FRAMEBUFFER_BINDING_EXT) == fbo
                    && (!(GLContext.getCapabilities().OpenGL30 || GLContext.getCapabilities().GL_ARB_framebuffer_object)
                        || GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) == fbo)
                    && GL11.glGetInteger(GL11.GL_READ_BUFFER) == EXTFramebufferObject.GL_COLOR_ATTACHMENT0_EXT,
                    "not the native game color attachment");
            need(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == 0 && GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH) == 0
                    && GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS) == 0 && GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS) == 0
                    && GL11.glGetError() == GL11.GL_NO_ERROR, "unexpected program, GL pack state or prior GL error");
            ByteBuffer data = BufferUtils.createByteBuffer(WIDTH * HEIGHT * 3); // RGB rows are aligned to 1/2/4/8.
            GL11.glReadPixels(x, y, WIDTH, HEIGHT, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, data);
            need(GL11.glGetError() == GL11.GL_NO_ERROR, "native framebuffer glReadPixels failed");
            byte[] rgb = new byte[data.remaining()];
            data.get(rgb);
            return rgb;
        }

        void write(Scene scene, int ordinal) throws Exception {
            String stem = scene.label + "-" + ordinal;
            writeFile(stem + "-before.rgb", before);
            writeFile(stem + "-after.rgb", after);
            JsonObject row = new JsonObject();
            row.addProperty("case", scene.label);
            row.addProperty("ordinal", ordinal);
            row.addProperty("frame", frame);
            row.addProperty("client_tick", tick);
            row.addProperty("server_tick", placement.tick);
            row.addProperty("fbo", fbo);
            row.add("display", ints(width, height));
            row.add("crop", ints(x, y, WIDTH, HEIGHT));
            row.add("cell", ints(placement.top.getX(), placement.top.getY(), placement.top.getZ()));
            row.addProperty("block", block);
            row.addProperty("source_meta", sourceMeta);
            row.addProperty("above", above);
            row.addProperty("below", below);
            row.addProperty("view", scene.view);
            row.addProperty("eye", eye);
            row.addProperty("server_eye", placement.eye);
            row.addProperty("feet", feet);
            row.addProperty("light", light);
            row.addProperty("projection_x", projectionX);
            row.addProperty("projection_y", projectionY);
            row.add("texture_state_before", ints(textureUnit, bind));
            row.add("texture_state_after", ints(afterTextureUnit, afterBind));
            row.addProperty("texture", texture);
            row.add("vanilla_overlays", overlays);
            row.addProperty("hud_post", true);
            row.addProperty("before_sha256", hex(MessageDigest.getInstance("SHA-256").digest(before)));
            row.addProperty("after_sha256", hex(MessageDigest.getInstance("SHA-256").digest(after)));
            ROWS.add(row);
            FMLLog.log.info("[R94 honey overlay] Collected native pair {} on frame {}", stem, frame);
        }
    }

    private static JsonArray ints(int... values) {
        JsonArray a = new JsonArray();
        for (int v : values) a.add(v);
        return a;
    }
    private static String glString(int key) {
        String value = GL11.glGetString(key);
        need(value != null && !value.trim().isEmpty(), "missing GPU identity");
        return value;
    }
    private static ResourceLocation texture(String stem) {
        return new ResourceLocation("resourcefulbees", "textures/block/honey/" + stem + ".png");
    }
    private static boolean freshSaves(Path saves) throws Exception {
        if (!Files.exists(saves, LinkOption.NOFOLLOW_LINKS)) return true;
        if (!saves.equals(saves.toRealPath()) || !Files.isDirectory(saves)) return false;
        try (java.util.stream.Stream<Path> entries = Files.list(saves)) { return !entries.findAny().isPresent(); }
    }
    private static String loadedJar(Path profile, String id, String name) throws Exception {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        Path expected = profile.resolve("mods").resolve(name);
        need(mod != null && expected.equals(expected.toRealPath()) && expected.equals(mod.getSource().toPath().toRealPath()), "wrong loaded mod: " + id);
        try (InputStream stream = Files.newInputStream(expected)) { return hash(stream); }
    }
    private static String resourceHash(Minecraft mc, ResourceLocation id) throws Exception {
        try (IResource r = mc.getResourceManager().getResource(id)) { return hash(r.getInputStream()); }
    }
    private static String hash(InputStream stream) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        for (int n; (n = stream.read(buf)) != -1;) digest.update(buf, 0, n);
        return hex(digest.digest());
    }
    private static String hex(byte[] raw) {
        StringBuilder s = new StringBuilder(raw.length * 2);
        for (byte b : raw) s.append(String.format(Locale.ROOT, "%02x", b & 255));
        return s.toString();
    }
    private static void writeFile(String name, byte[] content) throws Exception {
        Files.write(evidence.resolve(name), content, StandardOpenOption.CREATE_NEW);
    }
    private static void need(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
}
