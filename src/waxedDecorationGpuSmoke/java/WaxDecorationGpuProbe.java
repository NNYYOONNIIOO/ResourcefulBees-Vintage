package local.rb112.waxgpu;

import net.minecraft.block.Block;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleDigging;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GLContext;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Queue;
import java.util.Set;
import java.util.TreeSet;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Native destroy-event particles and the normal survival-inventory color buffer. No render replacement. */
@Mod(modid = "rbwaxdecogpu", name = "RB wax decoration GPU witness", version = "1",
        clientSideOnly = true, acceptableRemoteVersions = "*", dependencies = "required-after:resourcefulbees")
@Mod.EventBusSubscriber(modid = "rbwaxdecogpu", value = Side.CLIENT)
public final class WaxDecorationGpuProbe {
    private static final String WORLD = "rb112-wax-gpu", SCHEMA = "rb112-wax-decoration-gpu-v1";
    private static final String DOOR = "resourcefulbees:waxed_trapdoor", FENCE = "resourcefulbees:waxed_fence";
    private static final String SPRITE = "resourcefulbees:block/waxed_trapdoor";
    private static final String RUN = System.getProperty("rb.waxGpu.run", "");
    private static final boolean ENABLED = Boolean.getBoolean("rb.waxGpu.probe");
    private static final StringBuilder TRACE = new StringBuilder();
    private enum Phase { MENU, JOIN, PLACED, PARTICLES, EMPTY, FILLED, CLEARED, STOP, DONE }
    private static Phase phase = Phase.MENU;
    private static long deadline;
    private static Path profile;
    private static Future<?> action;
    private static volatile IntegratedServer closing;
    private static volatile boolean stopping;
    private static volatile int saves;
    private static Throwable failure;
    private static BlockPos pos;
    private static IBlockState installed;
    private static Item fence;
    private static Field layers, sourcePos, sourceState, texture;
    private static GuiInventory gui;
    private static int slotId = -1;
    private static int[] captureBounds;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || phase == Phase.DONE || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (phase != Phase.MENU) require(System.nanoTime() < deadline, "Timed out: " + phase);
            switch (phase) {
                case MENU:
                    if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                    profile = checkLease(mc);
                    row(SCHEMA, RUN);
                    next(Phase.JOIN, 150);
                    mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(98174325L, GameType.SURVIVAL,
                            false, false, WorldType.FLAT));
                    break;
                case JOIN:
                    if (mc.player != null && mc.world != null && mc.player.ticksExisted > 20) place(mc);
                    break;
                case PLACED:
                    if (ready() && mc.world.getBlockState(pos).equals(installed)) destroy(mc);
                    break;
                case PARTICLES:
                    if (ready() && mc.world.getBlockState(pos).getBlock() == Blocks.AIR) observeParticles(mc);
                    break;
                case STOP: awaitStop(mc); break;
                default: break; // The three GUI phases advance on completed vanilla renders, not on ticks.
            }
        } catch (Throwable error) { fail(mc, error); }
    }

    private static void place(Minecraft mc) throws Exception {
        IntegratedServer server = mc.getIntegratedServer();
        require(server != null && mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel()
                && !mc.player.isCreative() && !mc.player.isSpectator() && mc.player.dimension == 0,
                "Not an integrated survival client");
        Block trap = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(DOOR));
        fence = ForgeRegistries.ITEMS.getValue(new ResourceLocation(FENCE));
        require(trap instanceof BlockTrapDoor && trap.getRegistryName().toString().equals(DOOR)
                && fence != null && fence.getRegistryName().toString().equals(FENCE), "Wrong registered wax items");
        installed = trap.getDefaultState().withProperty(BlockTrapDoor.OPEN, false)
                .withProperty(BlockTrapDoor.HALF, BlockTrapDoor.DoorHalf.BOTTOM)
                .withProperty(BlockTrapDoor.FACING, EnumFacing.NORTH);
        // Read only: actual queued terrain particles, their source and their selected texture object.
        layers = field(ParticleManager.class, "field_78876_b", "fxLayers");
        sourcePos = field(ParticleDigging.class, "field_181019_az", "sourcePos");
        sourceState = field(ParticleDigging.class, "field_174847_a", "sourceState");
        texture = field(Particle.class, "field_187119_C", "particleTexture");
        pos = new BlockPos(mc.player).add(2, 1, 0);
        UUID uuid = mc.player.getUniqueID();
        action = server.addScheduledTask(() -> {
            EntityPlayerMP owner = owner(server, uuid);
            WorldServer world = owner.getServerWorld();
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            require(owner.inventory.isEmpty() && world.isBlockLoaded(pos) && world.isAirBlock(pos)
                    && world.setBlockState(pos, installed, 3) && world.getBlockState(pos).equals(installed),
                    "Could not place the exact waxed trapdoor in server air");
        });
        next(Phase.PLACED, 25);
    }

    private static void destroy(Minecraft mc) throws Exception {
        require(particles(mc, null, null) == 0, "Uncontrolled trapdoor particles before the server action");
        row("placed", "integrated-local", "survival", DOOR, "north_bottom_closed", pos.getX(), pos.getY(), pos.getZ(), 0);
        IntegratedServer server = mc.getIntegratedServer();
        action = server.addScheduledTask(() -> {
            WorldServer world = server.getWorld(0);
            // This enters vanilla World.playEvent(2001) and removes the block on the server.
            // No client particle constructor, queue insertion, texture override, or manual effect packet.
            require(world.getBlockState(pos).equals(installed) && world.destroyBlock(pos, false)
                    && world.isAirBlock(pos), "Native destroyBlock did not remove the server trapdoor");
        });
        next(Phase.PARTICLES, 15);
    }

    private static void observeParticles(Minecraft mc) throws Exception {
        TextureAtlasSprite expected = mc.getTextureMapBlocks().getAtlasSprite(SPRITE);
        int[] matching = new int[1];
        Set<String> observed = new TreeSet<>();
        int seen = particles(mc, matching, observed);
        if (seen == 0) return;
        row("particles", "world_destroy", "client_air", seen, matching[0], String.join(",", observed),
                expected.getOriginX(), expected.getOriginY(), expected.getIconWidth(), expected.getIconHeight());
        require(seen == 64 && matching[0] == seen && SPRITE.equals(expected.getIconName())
                && expected != mc.getTextureMapBlocks().getMissingSprite()
                && expected.getIconWidth() == 16 && expected.getIconHeight() == 16,
                "Actual destroy particles did not all select the 16x16 waxed trapdoor sprite");
        gui = new GuiInventory(mc.player);
        mc.displayGuiScreen(gui);
        next(Phase.EMPTY, 25);
    }

    private static int particles(Minecraft mc, int[] matching, Set<String> observed) throws Exception {
        int found = 0;
        Queue<?>[][] queues = (Queue<?>[][]) layers.get(mc.effectRenderer);
        TextureAtlasSprite expected = mc.getTextureMapBlocks().getAtlasSprite(SPRITE);
        for (int layer = 0; layer < queues.length; layer++) for (Queue<?> queue : queues[layer]) {
            for (Object p : queue) if (p.getClass() == ParticleDigging.class && pos.equals(sourcePos.get(p))) {
                found++;
                if (matching != null) {
                    TextureAtlasSprite seen = (TextureAtlasSprite) texture.get(p);
                    observed.add(seen == null ? "null" : seen.getIconName());
                    if (layer == 1 && installed.equals(sourceState.get(p)) && seen == expected) matching[0]++;
                }
            }
        }
        return found;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void afterInventoryDraw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (!ENABLED || (phase != Phase.EMPTY && phase != Phase.FILLED && phase != Phase.CLEARED)
                || event.getGui() != gui) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!ready()) return;
            require(mc.currentScreen == gui && gui.getClass() == GuiInventory.class && mc.player != null
                    && gui.inventorySlots == mc.player.inventoryContainer && mc.player.inventory.getItemStack().isEmpty(),
                    "Not the same native survival inventory with an empty cursor");
            if (slotId < 0) slotId = gui.getSlotUnderMouse() == gui.inventorySlots.getSlot(9) ? 17 : 9;
            Slot slot = gui.inventorySlots.getSlot(slotId);
            require(slot.inventory == mc.player.inventory && slot.getSlotIndex() == slotId, "Wrong native inventory slot");
            if (gui.getSlotUnderMouse() == slot) return; // Avoid the hover overlay, never move the OS cursor.
            ItemStack stack = slot.getStack();
            boolean filled = phase == Phase.FILLED;
            if (!(filled ? stack.getItem() == fence && stack.getCount() == 1 : stack.isEmpty())) return;
            String label = phase == Phase.EMPTY ? "empty" : filled ? "fence" : "cleared";
            capture(mc, slot, label, filled);
            if (phase == Phase.CLEARED) stop(mc, null);
            else changeSlot(mc, phase == Phase.EMPTY);
        } catch (Throwable error) { fail(mc, error); }
    }

    private static void capture(Minecraft mc, Slot slot, String label, boolean filled) throws Exception {
        int scale = new ScaledResolution(mc).getScaleFactor();
        int edge = 16 * scale;
        int x = (gui.getGuiLeft() + slot.xPos) * scale;
        int y = mc.displayHeight - (gui.getGuiTop() + slot.yPos) * scale - edge;
        int[] bounds = {x, y, edge, mc.displayWidth, mc.displayHeight, mc.getFramebuffer().framebufferObject};
        require(scale == 2 && x >= 0 && y >= 0 && x + edge <= mc.displayWidth && y + edge <= mc.displayHeight,
                "Unexpected on-screen GUI slot bounds");
        require(GLContext.getCapabilities().OpenGL30 && OpenGlHelper.isFramebufferEnabled() && bounds[5] > 0
                && mc.getFramebuffer().framebufferWidth == mc.displayWidth && mc.getFramebuffer().framebufferHeight == mc.displayHeight
                && GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING) == bounds[5]
                && GL11.glGetInteger(GL11.GL_READ_BUFFER) == GL30.GL_COLOR_ATTACHMENT0,
                "Vanilla inventory is not drawing into the expected live game color attachment");
        if (captureBounds == null) {
            captureBounds = bounds;
            row("opengl", glString(GL11.GL_VENDOR), glString(GL11.GL_RENDERER), glString(GL11.GL_VERSION));
        }
        require(Arrays.equals(bounds, captureBounds), "Frame crop or framebuffer changed during the inventory proof");
        require(GL11.glGetInteger(GL11.GL_PACK_ROW_LENGTH) == 0 && GL11.glGetInteger(GL11.GL_PACK_SKIP_ROWS) == 0
                && GL11.glGetInteger(GL11.GL_PACK_SKIP_PIXELS) == 0 && GL11.glGetError() == GL11.GL_NO_ERROR,
                "Unexpected GL pack state or pending error before readback");
        ByteBuffer buffer = BufferUtils.createByteBuffer(edge * edge * 3);
        GL11.glReadPixels(x, y, edge, edge, GL11.GL_RGB, GL11.GL_UNSIGNED_BYTE, buffer);
        require(GL11.glGetError() == GL11.GL_NO_ERROR, "GUI glReadPixels failed");
        byte[] rgb = new byte[buffer.remaining()];
        buffer.get(rgb);
        write("inventory-" + label + ".rgb", rgb);
        row("frame", label, slotId, filled ? FENCE : "-", filled ? 1 : 0, x, y, edge, bounds[3], bounds[4], bounds[5]);
    }

    private static void changeSlot(Minecraft mc, boolean fill) {
        IntegratedServer server = mc.getIntegratedServer();
        UUID uuid = mc.player.getUniqueID();
        int index = slotId;
        action = server.addScheduledTask(() -> {
            EntityPlayerMP player = owner(server, uuid);
            ItemStack old = player.inventory.getStackInSlot(index);
            require(player.openContainer == player.inventoryContainer && (fill ? old.isEmpty()
                    : old.getItem() == fence && old.getCount() == 1), "Wrong server inventory before the action");
            player.inventory.setInventorySlotContents(index, fill ? new ItemStack(fence) : ItemStack.EMPTY);
            player.inventoryContainer.detectAndSendChanges(); // Server container packet; no client-side slot edit.
        });
        next(fill ? Phase.FILLED : Phase.CLEARED, 25);
    }

    private static EntityPlayerMP owner(IntegratedServer server, UUID uuid) {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(uuid);
        require(player != null && player.getServerWorld() == server.getWorld(0)
                && player.interactionManager.getGameType() == GameType.SURVIVAL, "Wrong integrated server player");
        return player;
    }
    private static Field field(Class<?> cls, String srg, String named) throws Exception {
        Field f;
        try { f = cls.getDeclaredField(srg); } catch (NoSuchFieldException ignored) { f = cls.getDeclaredField(named); }
        f.setAccessible(true);
        return f;
    }
    private static boolean ready() throws Exception {
        if (action == null || !action.isDone()) return false;
        action.get();
        return true;
    }
    private static String glString(int key) {
        String s = GL11.glGetString(key);
        require(s != null && !s.trim().isEmpty() && !s.matches("(?s).*[\\t\\r\\n].*"), "Invalid GL identity");
        return s;
    }
    private static Path checkLease(Minecraft mc) throws Exception {
        Path dir = mc.mcDataDir.toPath().toRealPath();
        require(!FMLLaunchHandler.isDeobfuscatedEnvironment() && RUN.matches("[0-9a-f]{32}")
                && dir.equals(Paths.get(System.getProperty("rb.waxGpu.game", "")).toRealPath())
                && "client".equals(dir.getFileName().toString()) && "rb-active-instance".equals(dir.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(dir.resolve(".rb-wax-gpu")), StandardCharsets.US_ASCII))
                && !Files.exists(dir.resolve("saves").resolve(WORLD)), "Not a fresh owned stock SRG client");
        return dir;
    }
    private static void next(Phase value, int seconds) {
        phase = value;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }
    private static void fail(Minecraft mc, Throwable error) {
        FMLLog.log.error("[wax GPU] " + phase, error);
        if (profile == null) { phase = Phase.DONE; return; }
        if (phase != Phase.STOP) stop(mc, error);
        else if (closing == null || closing.isServerStopped()) finish(mc, false, error);
    }
    private static void stop(Minecraft mc, Throwable error) {
        failure = error;
        next(Phase.STOP, 45);
        closing = mc.getIntegratedServer();
        if (closing == null) { finish(mc, false, failure); return; }
        mc.displayGuiScreen(null);
        action = closing.addScheduledTask(() -> { stopping = true; closing.initiateShutdown(); });
    }
    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (stopping && closing != null && event.getWorld() == closing.getWorld(0)) saves++;
    }
    private static void awaitStop(Minecraft mc) throws Exception {
        if (!ready() || !closing.isServerStopped()) return;
        if (mc.world != null || mc.getIntegratedServer() != null) mc.loadWorld(null);
        mc.displayGuiScreen(new GuiMainMenu());
        require(mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning(), "Client did not detach");
        row("close", saves, "detached");
        finish(mc, saves > 0, failure);
    }
    private static void finish(Minecraft mc, boolean saved, Throwable error) {
        phase = Phase.DONE;
        try {
            write("wax-gpu-actions.tsv", TRACE.toString().getBytes(StandardCharsets.UTF_8));
            String verdict = saved && error == null ? "COMPLETE\t" + RUN : "FAIL\t" + RUN + "\t" + error;
            write("wax-gpu-result.txt", (verdict + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { FMLLog.log.error("Could not preserve wax GPU trace", e); }
        mc.shutdown();
    }
    private static void write(String file, byte[] raw) throws Exception {
        Files.write(profile.resolve(file), raw, StandardOpenOption.CREATE_NEW);
    }
    private static void row(Object... fields) {
        StringJoiner line = new StringJoiner("\t");
        for (Object field : fields) line.add(field.toString());
        TRACE.append(line).append('\n');
    }
    private static void require(boolean condition, String details) { if (!condition) throw new IllegalStateException(details); }
}
