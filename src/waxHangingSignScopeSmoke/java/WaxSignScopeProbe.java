package local.rb112.waxsignscope;

import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.opengl.GL11;
import xy177.farmersfuturedelight.common.FFDSignText;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbwaxsignscopewitness", name = "RB wax sign scoped RGB witness", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = "rbwaxsignscopewitness", value = Side.CLIENT)
public final class WaxSignScopeProbe {
    private static final String RUN = System.getProperty("rb.waxSignScope.run", "");
    private static final String WORLD = "RBWaxSignScope";
    private static final String MARKER = ".rb-wax-sign-scope";
    private static final String SCHEMA = "rb-wax-sign-scope-v1";
    private static final String RENDERER = "com.teamresourceful.resourcefulbees.client.RenderWaxedHangingSign";
    private static final String TILE = "com.teamresourceful.resourcefulbees.hive.BlockWaxedHangingSign$Tile";
    private static final ResourceLocation SIGN = new ResourceLocation("resourcefulbees", "waxed_wall_hanging_sign");
    private static final String FFD_ITEM = "farmers_future_delight:spyglass";
    private static final int RANGE = 24;
    private static final StringBuilder TRACE = new StringBuilder();
    private enum Phase { MENU, LOAD, IDLE, USE, RELEASE, STOP, DONE }
    private static Phase phase = Phase.MENU;
    private static Path profile;
    private static long deadline;
    private static volatile IntegratedServer server;
    private static volatile UUID owner;
    private static volatile boolean stopping;
    private static volatile int saves;
    private static volatile ServerPose serverPose;
    private static BlockPos at;
    private static Future<?> queued;
    private static Throwable failure;
    private static boolean back;
    private static int counter;
    private static int actionAfterServerTick = -1;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (RUN.isEmpty() || phase == Phase.DONE || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(phase == Phase.MENU || System.nanoTime() <= deadline, "Timed out at " + phase + " back=" + back);
            if (phase == Phase.MENU && mc.currentScreen instanceof GuiMainMenu) {
                profile = checkLease(mc);
                require(FFDItems.SPYGLASS != null && FFD_ITEM.equals(String.valueOf(FFDItems.SPYGLASS.getRegistryName()))
                        && Item.REGISTRY.getObject(new ResourceLocation(FFD_ITEM)) == FFDItems.SPYGLASS
                        && FFDItems.SPYGLASS.getClass().getName().equals("xy177.farmersfuturedelight.common.item.ItemSpyglass"),
                        "Pinned FFD did not register its native spyglass");
                row(SCHEMA, RUN);
                mc.gameSettings.thirdPersonView = 0;
                mc.gameSettings.pauseOnLostFocus = false;
                next(Phase.LOAD, 140);
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(2459031L, GameType.CREATIVE,
                        false, false, WorldType.FLAT));
            } else if (phase == Phase.LOAD && mc.world != null && mc.player != null && mc.currentScreen == null
                    && mc.getIntegratedServer() != null) {
                require(mc.player.dimension == 0 && mc.world.isRemote, "Expected the local Overworld client");
                server = mc.getIntegratedServer();
                at = mc.player.getPosition().up(3);
                owner = mc.player.getUniqueID();
                row("sign", at.getX(), at.getY(), at.getZ(), SIGN, "north", "FRONT", "ff0000", "BACK", "00ffff");
                move(false, true);
            } else if (phase == Phase.STOP) {
                awaitStop(mc);
            }
        } catch (Exception | AssertionError | LinkageError e) {
            fail(mc, e);
        }
    }

    // Reads the integrated server's player on its own thread, never by inspecting multiplayer client state twice.
    @SubscribeEvent public static void serverTick(TickEvent.ServerTickEvent event) {
        IntegratedServer live = server;
        UUID uuid = owner;
        if (event.phase != TickEvent.Phase.END || live == null || uuid == null || stopping) return;
        EntityPlayerMP p = live.getPlayerList().getPlayerByUUID(uuid);
        if (p != null && p.dimension == 0) serverPose = new ServerPose(p, ++counter);
    }

    @SubscribeEvent public static void render(RenderWorldLastEvent event) {
        if (phase != Phase.IDLE && phase != Phase.USE && phase != Phase.RELEASE) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!ready() || mc.player == null || mc.world == null || mc.currentScreen != null || !atPose(mc.player, back)) return;
            TileEntitySign sign = syncedSign(mc.world);
            if (sign == null) return;
            boolean use = phase == Phase.USE;
            ServerPose snap = serverPose;
            if (snap == null || !snap.at(back) || !snap.held || snap.tick <= actionAfterServerTick
                    || (use ? snap.used <= 0 || !snap.usingSpyglass : snap.active) || !spyglass(mc.player.getHeldItemMainhand())
                    || (use ? used(mc.player) <= 0 || !usingSpyglass(mc.player) : mc.player.isHandActive())) return;
            require(mc.getRenderViewEntity() == mc.player && mc.gameSettings.thirdPersonView == 0
                    && mc.gameSettings.keyBindUseItem.isKeyDown() == use, "Wrong native camera/use-key state");
            double d2 = mc.player.getDistanceSqToCenter(at);
            require(d2 > 576D && d2 < 581D, "Expected actual camera at 24 blocks, outside <16 policy");
            TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
            TileEntitySpecialRenderer<TileEntitySign> renderer = dispatcher.getRenderer(sign);
            require(renderer != null && RENDERER.equals(renderer.getClass().getName())
                    && dispatcher.getFontRenderer() == mc.fontRenderer, "Not the registered production TESR and live font");
            if (phase == Phase.IDLE && !back) {
                row("gl", gl(GL11.GL_VENDOR), gl(GL11.GL_RENDERER), gl(GL11.GL_VERSION));
                row("tesr", RENDERER, FFD_ITEM);
            }
            String face = back ? "back" : "front";
            String step = phase.name().toLowerCase(Locale.ROOT);
            String file = face + '-' + step + ".rgb";
            byte[] rgb = null;
            try {
                rgb = FaceFramebuffer.read(dispatcher, sign, back, event.getPartialTicks());
            } catch (IllegalStateException unavailable) {
                // Preserve the cheaper native use/release witness, but never fill in or pass an unavailable GPU frame.
                FMLLog.log.warn("[wax sign scope] RGB unavailable for " + file + ": " + unavailable.getMessage());
            }
            if (rgb != null) write(file, rgb);
            row("frame", face, step, file, snap.tick, use ? "main" : "inactive", used(mc.player), snap.used,
                    mc.player.posX, mc.player.posY, mc.player.posZ, MathHelper.wrapDegrees(mc.player.rotationYaw), mc.player.rotationPitch,
                    d2, rgb != null ? "rgb" : "unavailable");
            if (phase == Phase.IDLE) {
                actionAfterServerTick = snap.tick;
                KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), true);
                // Controller sends the native use packet and invokes the real FFD item's right-click on this client.
                require(mc.playerController.processRightClick(mc.player, mc.world, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS
                        && usingSpyglass(mc.player), "Native FFD use did not enter active main hand");
                row("action", face, "processRightClick", snap.tick, "SUCCESS");
                next(Phase.USE, 20);
            } else if (phase == Phase.USE) {
                actionAfterServerTick = snap.tick;
                KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
                mc.playerController.onStoppedUsingItem(mc.player); // Native RELEASE_USE_ITEM and stop callback.
                require(!mc.player.isHandActive(), "Client did not release the real spyglass");
                row("action", face, "onStoppedUsingItem", snap.tick, "inactive");
                next(Phase.RELEASE, 20);
            } else if (!back) {
                actionAfterServerTick = snap.tick;
                move(true, false);
            } else {
                stop(mc, null);
            }
        } catch (Exception | AssertionError | LinkageError e) {
            fail(mc, e);
        }
    }

    private static void move(boolean other, boolean place) {
        back = other;
        queued = server.addScheduledTask(() -> {
            EntityPlayerMP p = server.getPlayerList().getPlayerByUUID(owner);
            WorldServer world = server.getWorld(0);
            require(p != null && p.getServerWorld() == world && !p.isHandActive() && p.inventory.currentItem == 0,
                    "Unexpected fresh integrated player");
            BlockPos point = at.add(0, 0, other ? RANGE : -RANGE);
            if (place) {
                require(p.getHeldItemMainhand().isEmpty(), "Fresh main hand is not empty");
                Block block = Block.REGISTRY.getObject(SIGN);
                require(block != null && SIGN.equals(block.getRegistryName()) && world.isAirBlock(at), "Missing or occupied sign");
                world.setBlockState(at.east(), Blocks.STONE.getDefaultState(), 3);
                IBlockState state = block.getDefaultState().withProperty(BlockHorizontal.FACING, EnumFacing.NORTH);
                require(world.setBlockState(at, state, 3), "Could not place pipeline's production wall sign");
                TileEntitySign sign = (TileEntitySign) world.getTileEntity(at);
                require(sign != null && TILE.equals(sign.getClass().getName()), "Wrong server sign tile");
                sign.signText[0] = new TextComponentString("FRONT");
                FFDSignText.setBackText(sign, new ITextComponent[] {new TextComponentString("BACK"),
                        new TextComponentString(""), new TextComponentString(""), new TextComponentString("")});
                require(FFDSignText.applyDye(sign, EnumDyeColor.RED, false) && FFDSignText.applyDye(sign, EnumDyeColor.CYAN, true)
                        && FFDSignText.setGlowing(sign, true, false) && FFDSignText.setGlowing(sign, true, true),
                        "Could not set independent visible data on the actual server tile");
                sign.markDirty();
                world.notifyBlockUpdate(at, state, state, 3);
                p.inventory.setInventorySlotContents(0, new ItemStack(FFDItems.SPYGLASS));
                p.inventoryContainer.detectAndSendChanges();
            }
            world.setBlockState(point.down(2), Blocks.STONE.getDefaultState(), 3);
            p.connection.setPlayerLocation(point.getX() + .5D, point.getY() - 1D, point.getZ() + .5D,
                    other ? 180F : 0F, .3F);
        });
        next(Phase.IDLE, 35);
    }

    private static TileEntitySign syncedSign(WorldClient world) {
        IBlockState state = world.getBlockState(at);
        if (!SIGN.equals(state.getBlock().getRegistryName()) || state.getValue(BlockHorizontal.FACING) != EnumFacing.NORTH) return null;
        TileEntity tile = world.getTileEntity(at);
        if (tile == null || !TILE.equals(tile.getClass().getName()) || tile.getWorld() != world) return null;
        TileEntitySign sign = (TileEntitySign) tile;
        if (!"FRONT".equals(sign.signText[0].getUnformattedText())
                || !"BACK".equals(FFDSignText.getBackText(sign)[0].getUnformattedText())
                || FFDSignText.getTextColor(sign, false) != 0xFF0000 || FFDSignText.getTextColor(sign, true) != 0x00FFFF
                || !FFDSignText.isGlowing(sign, false) || !FFDSignText.isGlowing(sign, true)) return null;
        return sign;
    }

    private static boolean spyglass(ItemStack stack) { return !stack.isEmpty() && stack.getItem() == FFDItems.SPYGLASS; }
    private static boolean usingSpyglass(EntityPlayer p) {
        return p.isHandActive() && p.getActiveHand() == EnumHand.MAIN_HAND && spyglass(p.getActiveItemStack());
    }
    private static int used(EntityPlayer p) { return p.isHandActive() ? p.getItemInUseMaxCount() : 0; }
    private static boolean atPose(EntityPlayer p, boolean other) { return atPose(p.posX, p.posY, p.posZ, p.rotationYaw, p.rotationPitch, other); }
    private static boolean atPose(double x, double y, double z, float yaw, float pitch, boolean other) {
        return Math.abs(x - (at.getX() + .5D)) < .02D && Math.abs(y - (at.getY() - 1D)) < .02D
                && Math.abs(z - (at.getZ() + .5D + (other ? RANGE : -RANGE))) < .02D
                && Math.abs(MathHelper.wrapDegrees(yaw - (other ? 180F : 0F))) < .1F && Math.abs(pitch - .3F) < .1F;
    }
    private static final class ServerPose {
        final double x, y, z;
        final float yaw, pitch;
        final int tick, used;
        final boolean held, active, usingSpyglass;
        ServerPose(EntityPlayerMP p, int tick) {
            this.x = p.posX; this.y = p.posY; this.z = p.posZ; this.yaw = p.rotationYaw; this.pitch = p.rotationPitch;
            this.tick = tick; this.used = used(p);
            this.held = spyglass(p.getHeldItemMainhand()); this.active = p.isHandActive(); this.usingSpyglass = usingSpyglass(p);
        }
        boolean at(boolean other) { return atPose(x, y, z, yaw, pitch, other); }
    }

    private static Path checkLease(Minecraft mc) throws Exception {
        Path dir = mc.mcDataDir.toPath().toRealPath();
        require(RUN.matches("[0-9a-f]{32}") && !FMLLaunchHandler.isDeobfuscatedEnvironment()
                && dir.equals(Paths.get(System.getProperty("rb.waxSignScope.game", "")).toRealPath())
                && "client".equals(dir.getFileName().toString()) && "rb-active-instance".equals(dir.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(dir.resolve(MARKER)), StandardCharsets.US_ASCII))
                && !Files.exists(dir.resolve("saves").resolve(WORLD)), "Not a fresh owned stock SRG slot");
        return dir;
    }
    private static boolean ready() throws Exception {
        if (queued == null || !queued.isDone()) return false;
        queued.get();
        return true;
    }
    private static void next(Phase next, int seconds) {
        phase = next;
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
    }
    private static void fail(Minecraft mc, Throwable e) {
        FMLLog.log.error("[wax sign scope] " + phase + " back=" + back, e);
        if (profile == null) { phase = Phase.DONE; mc.shutdown(); }
        else if (phase == Phase.STOP) finish(mc, false, e);
        else stop(mc, e);
    }
    private static void stop(Minecraft mc, Throwable error) {
        failure = error;
        next(Phase.STOP, 45);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
        if (mc.player != null && mc.player.isHandActive() && mc.playerController != null)
            mc.playerController.onStoppedUsingItem(mc.player);
        if (server == null) { finish(mc, false, error); return; }
        mc.displayGuiScreen(null);
        queued = server.addScheduledTask(() -> { stopping = true; server.initiateShutdown(); });
    }
    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        if (stopping && server != null && event.getWorld() == server.getWorld(0)) saves++;
    }
    private static void awaitStop(Minecraft mc) throws Exception {
        if (!ready() || !server.isServerStopped()) return;
        if (mc.world != null || mc.getIntegratedServer() != null) mc.loadWorld(null);
        mc.displayGuiScreen(new GuiMainMenu());
        boolean detached = mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning();
        row("close", saves, detached ? "detached" : "attached");
        finish(mc, detached && saves > 0, failure);
    }
    private static void finish(Minecraft mc, boolean saved, Throwable error) {
        phase = Phase.DONE;
        try {
            write("actions.tsv", TRACE.toString().getBytes(StandardCharsets.UTF_8));
            String verdict = saved && error == null ? "COMPLETE\t" + RUN : "FAIL\t" + RUN + "\t" + error;
            write("result.txt", (verdict + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) { FMLLog.log.error("Could not retain the sign-scope trace", e); }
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
    private static String gl(int key) {
        String s = GL11.glGetString(key);
        require(s != null && !s.trim().isEmpty() && !s.matches("(?s).*[\t\r\n].*"), "Invalid GL identity");
        return s;
    }
    static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
}
