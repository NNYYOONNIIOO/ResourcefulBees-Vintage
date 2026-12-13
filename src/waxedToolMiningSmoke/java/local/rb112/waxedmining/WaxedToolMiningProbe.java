package local.rb112.waxedmining;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = WaxedToolMiningProbe.MOD, name = "RB Waxed Tool Mining Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = WaxedToolMiningProbe.MOD, value = Side.CLIENT)
public final class WaxedToolMiningProbe {
    static final String MOD = "rbwaxedminingsmoke";
    private static final String WORLD = "RBWaxedToolMining";
    private static final String RESULT = "waxed-tool-mining.tsv";
    private static final boolean ENABLED = Boolean.getBoolean("resourcefulbees.smoke.waxedToolMining");
    private static final int META = 1; // DOWN; the four FFD registry IDs encode the two upper face bits.
    private static final int CASES = 9;
    private static final StringBuilder ROWS = new StringBuilder();
    private static volatile Trial armed;
    private static Trial pending;
    private static Future<?> prepared;
    private static BlockPos stand;
    private static String lease;
    private static long deadline;
    private static Field damage, digging;
    private static int index;
    private static boolean finished;

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (lease == null) {
                Path root = mc.mcDataDir.toPath();
                Path marker = root.resolve(".rb-waxed-tool-mining");
                if (!(mc.currentScreen instanceof GuiMainMenu) || !Files.isRegularFile(marker)) return;
                String nonce = new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim();
                check(nonce.matches("[0-9a-f]{32}"), "Invalid private run marker");
                lease = nonce;
                check(!FMLLaunchHandler.isDeobfuscatedEnvironment(), "Stock SRG client required");
                check(!Files.exists(root.resolve("saves").resolve(WORLD)), "Fresh save required");
                damage = field(PlayerControllerMP.class, "field_78770_f"); // curBlockDamageMP
                digging = field(PlayerInteractionManager.class, "field_73088_d"); // isDestroyingBlock
                mc.gameSettings.pauseOnLostFocus = false;
                ROWS.append("rb-waxed-tool-mining-v1\nruntime\tsrg\tintegrated-local\tsurvival\t").append(lease).append('\n');
                deadline = after(180);
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9983436L, GameType.SURVIVAL,
                        false, false, WorldType.FLAT));
                return;
            }
            Trial running = armed;
            if (running != null && running.problem != null) throw running.problem;
            check(System.nanoTime() < deadline, "Timeout at sample " + index + " (" + status(mc) + ")");
            if (running != null) {
                if (!running.settled) return;
                check(mc.world != null && running.state(mc.world.getBlockState(running.pos)), "Client vein changed after abort");
                String row = running.row();
                ROWS.append(row).append('\n');
                System.out.println("[waxed mining] " + row);
                armed = null;
                pending = null;
                if (++index == CASES) finish(mc, "PASS WITNESS native-dig-aborted");
                return;
            }
            if (mc.world == null || mc.player == null || mc.currentScreen != null || mc.player.ticksExisted < 20) return;
            if (pending == null) {
                IntegratedServer server = mc.getIntegratedServer();
                check(server != null && mc.player.connection.getNetworkManager().isLocalChannel() && mc.player.dimension == 0
                        && mc.playerController.getCurrentGameType() == GameType.SURVIVAL, "Expected real local overworld survival");
                if (stand == null) {
                    BlockPos at = new BlockPos(mc.player);
                    stand = new BlockPos((at.getX() & ~15) + 8, 65, (at.getZ() & ~15) + 9);
                }
                Trial next = new Trial(index, mc.player.getUniqueID(), stand.north(2));
                pending = next;
                prepared = server.addScheduledTask(() -> prepare(server, next));
                deadline = after(25);
                return;
            }
            if (!prepared.isDone()) return;
            prepared.get();
            Trial trial = pending;
            if (!grounded(mc.player) || !trial.held(mc.player) || !trial.state(mc.world.getBlockState(trial.pos))
                    || mc.player.getDistanceSq(stand.getX() + .5, stand.getY(), stand.getZ() + .5) > .02) return;
            RayTraceResult hit = mc.player.rayTrace(mc.playerController.getBlockReachDistance(), 1F);
            check(hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && trial.pos.equals(hit.getBlockPos())
                    && hit.sideHit == EnumFacing.UP, "Native ray missed the down face of " + trial.vein + ": " + hit);
            armed = trial;
            PlayerControllerMP controller = mc.playerController;
            check(!controller.getIsHittingBlock(), "Stale client dig");
            try {
                check(controller.clickBlock(trial.pos, hit.sideHit) && controller.getIsHittingBlock() && trial.client.samples > 0
                        && damage.getFloat(controller) == 0F, "No native START with zero initial damage");
                int initial = trial.client.samples;
                check(controller.onPlayerDamageBlock(trial.pos, hit.sideHit) && controller.getIsHittingBlock()
                        && trial.client.samples > initial, "No native continuation/BreakSpeed");
                trial.progress = damage.getFloat(controller);
                check(trial.progress > 0F && trial.progress < 1F && near(trial.progress, trial.client.used / 6F),
                        "Client controller ignored measured BreakSpeed: " + trial.progress);
                check(trial.state(mc.world.getBlockState(trial.pos)), "Client broke the test vein");
            } finally {
                controller.resetBlockRemoving(); // native ABORT; never send STOP, complete a break or test a drop.
            }
            check(!controller.getIsHittingBlock(), "Native abort left the controller digging");
            trial.aborted = true;
        } catch (Throwable failure) {
            failure.printStackTrace();
            finish(mc, "FAIL sample=" + index + " " + failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void leftClick(PlayerInteractEvent.LeftClickBlock event) {
        EntityPlayer player = event.getEntityPlayer();
        Trial trial = match(player, event.getPos());
        if (trial == null) return;
        try {
            check(!event.isCanceled() && event.getFace() == EnumFacing.UP && trial.held(player)
                    && event.getUseItem() != Event.Result.DENY && event.getUseBlock() != Event.Result.DENY, "Wrong DRY vein click");
            trial.trace(player).clicks++;
        } catch (RuntimeException error) {
            trial.problem = error;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void breakSpeed(PlayerEvent.BreakSpeed event) {
        EntityPlayer player = event.getEntityPlayer();
        Trial trial = match(player, event.getPos());
        if (trial == null) return;
        float raw = event.getOriginalSpeed(), previous = event.getNewSpeed();
        float used = trial.boost ? 2F : Math.min(raw, 3F);
        // Cap stock fast digs below the instant-break threshold on both sides, even in an invalid sample.
        event.setNewSpeed(used > 0F && used <= 3F ? used : 1F);
        try {
            check(!event.isCanceled() && near(raw, previous) && grounded(player) && trial.held(player)
                    && trial.state(event.getState()) && Float.isFinite(raw) && raw > 0F,
                    "Invalid BreakSpeed context, remote=" + player.world.isRemote + ", raw=" + raw + ", previous=" + previous);
            trial.trace(player).sample(event.getState(), raw, used);
        } catch (RuntimeException error) {
            trial.problem = error;
        }
    }

    @SubscribeEvent
    public static void serverTick(TickEvent.ServerTickEvent event) {
        Trial trial = armed;
        if (event.phase != TickEvent.Phase.END || trial == null || !trial.aborted || trial.settled || trial.server.samples == 0) return;
        try {
            EntityPlayerMP p = trial.serverPlayer;
            check(trial.state(p.getServerWorld().getBlockState(trial.pos)), "Server broke or replaced the test vein");
            if (digging.getBoolean(p.interactionManager)) return; // wait for the real ABORT to reach the game thread
            check(trial.server.clicks == 1 && trial.client.clicks == 1 && trial.client.samples >= 2
                    && near(trial.server.raw, trial.client.raw) && near(trial.server.used, trial.client.used), "Client/server dig disagreement");
            trial.settled = true;
        } catch (Exception error) {
            trial.problem = new IllegalStateException("Server observation failed", error);
        }
    }

    private static void prepare(IntegratedServer server, Trial trial) {
        EntityPlayerMP p = server.getPlayerList().getPlayerByUUID(trial.owner);
        check(p != null && p.dimension == 0 && p.interactionManager.getGameType() == GameType.SURVIVAL,
                "Expected the same real survival server player");
        WorldServer world = p.getServerWorld();
        if (trial.first) {
            // All targets lie inside the player's starting chunk. The upper face bits have solid W/E supports.
            for (int x = -1; x <= 1; x++) for (int z = -3; z <= 1; z++) {
                world.setBlockState(stand.add(x, -1, z), Blocks.STONE.getDefaultState());
            }
            world.setBlockState(trial.pos.west(), Blocks.STONE.getDefaultState());
            world.setBlockState(trial.pos.east(), Blocks.STONE.getDefaultState());
            p.connection.setPlayerLocation(stand.getX() + .5, stand.getY(), stand.getZ() + .5, 180F, 38F);
        }
        Block block = ForgeRegistries.BLOCKS.getValue(trial.vein);
        check(block instanceof BlockSculkVein, "Missing registered FFD vein " + trial.vein);
        world.setBlockState(trial.pos, block.getStateFromMeta(META));
        check(trial.state(world.getBlockState(trial.pos)), "World lost the packed FFD faces: " + trial.vein);
        Item item = ForgeRegistries.ITEMS.getValue(trial.tool);
        check(item != null && trial.tool.equals(item.getRegistryName()), "Missing registered waxed tool " + trial.tool);
        p.inventory.setInventorySlotContents(p.inventory.currentItem, new ItemStack(item));
        p.sendContainerToPlayer(p.inventoryContainer);
        trial.serverPlayer = p;
    }

    private static Trial match(EntityPlayer p, BlockPos pos) {
        Trial trial = armed;
        return trial != null && trial.pos.equals(pos) && trial.owner.equals(p.getUniqueID()) ? trial : null;
    }

    private static boolean grounded(EntityPlayer p) {
        return p.onGround && !p.isInWater() && !p.isCreative() && !p.isSpectator() && p.getActivePotionEffects().isEmpty();
    }

    private static boolean near(float a, float b) { return Math.abs(a - b) < .00001F; }
    private static long after(int seconds) { return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds); }
    private static void check(boolean yes, String message) { if (!yes) throw new IllegalStateException(message); }

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static String status(Minecraft mc) {
        if (mc.player == null || pending == null) return "waiting for integrated survival";
        return "screen=" + mc.currentScreen + " grounded=" + grounded(mc.player) + " held=" + mc.player.getHeldItemMainhand()
                + " vein=" + mc.world.getBlockState(pending.pos) + " client/server samples=" + pending.client.samples + "/" + pending.server.samples
                + " client/server clicks=" + pending.client.clicks + "/" + pending.server.clicks + " abort=" + pending.aborted;
    }

    private static void finish(Minecraft mc, String verdict) {
        finished = true;
        try {
            Files.write(mc.mcDataDir.toPath().resolve(RESULT), (ROWS.toString() + verdict + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception error) {
            error.printStackTrace();
        } finally {
            mc.shutdown();
        }
    }

    private static final class Trial {
        final UUID owner;
        final BlockPos pos;
        final ResourceLocation vein, tool;
        final boolean first, boost;
        final int mask;
        final Trace client = new Trace(), server = new Trace();
        EntityPlayerMP serverPlayer;
        float progress;
        volatile boolean aborted, settled;
        volatile RuntimeException problem;

        Trial(int i, UUID owner, BlockPos pos) {
            this.owner = owner;
            this.pos = pos;
            first = i == 0;
            boost = i == 8;
            int variant = boost ? 0 : i / 2;
            vein = new ResourceLocation("farmers_future_delight", "sculk_vein" + (variant == 0 ? "" : "_" + variant));
            tool = new ResourceLocation("resourcefulbees", (boost || i % 2 == 0) ? "waxed_axe" : "waxed_hoe");
            mask = (variant << 4) | META;
        }

        boolean held(EntityPlayer p) {
            ItemStack stack = p.getHeldItemMainhand();
            return !stack.isEmpty() && stack.getCount() == 1 && stack.getItemDamage() == 0 && tool.equals(stack.getItem().getRegistryName());
        }

        boolean state(IBlockState state) {
            Block block = state.getBlock();
            return block instanceof BlockSculkVein && vein.equals(block.getRegistryName())
                    && block.getMetaFromState(state) == META && BlockSculkVein.mask(state) == mask;
        }

        Trace trace(EntityPlayer p) { return p.world.isRemote ? client : server; }

        String row() {
            return "sample\t" + vein + "\t" + client.meta + "\t" + client.mask + "\t" + server.meta + "\t" + server.mask
                    + "\t" + tool + "\t" + (boost ? "boost" : "cap") + "\t" + client.raw + "\t" + server.raw
                    + "\t" + client.used + "\t" + server.used + "\t" + progress + "\t" + client.samples + "\t" + server.samples
                    + "\t" + client.clicks + "\t" + server.clicks + "\tintact";
        }
    }

    private static final class Trace {
        int clicks, samples, meta, mask;
        float raw, used;

        void sample(IBlockState state, float raw, float used) {
            if (samples > 0) check(near(this.raw, raw) && near(this.used, used), "Speed changed within the native dig");
            this.meta = state.getBlock().getMetaFromState(state);
            this.mask = BlockSculkVein.mask(state);
            this.raw = raw;
            this.used = used;
            samples++;
        }
    }
}
