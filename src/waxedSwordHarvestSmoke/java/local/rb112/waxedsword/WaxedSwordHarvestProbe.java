package local.rb112.waxedsword;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.block.BlockBamboo;

@Mod(modid = WaxedSwordHarvestProbe.MOD, name = "RB Waxed Sword Harvest Probe", version = "2",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = WaxedSwordHarvestProbe.MOD, value = Side.CLIENT)
public final class WaxedSwordHarvestProbe {
    static final String MOD = "rbwaxedswordharvestsmoke";
    private static final boolean ENABLED = Boolean.getBoolean("resourcefulbees.smoke.waxedSwordHarvest");
    private static final String WORLD = "RBWaxedSwordHarvest", RESULT = "waxed-sword-harvest.tsv";
    private static final String BAMBOO = "farmers_future_delight:bamboo", TOOL = "resourcefulbees:waxed_sword";
    private static final String NAME = "RB Bamboo Sword Witness";
    private static final int SETTLE_TICKS = 40;
    private static final EnumFacing FACE = EnumFacing.SOUTH;
    private static final EnumHand HAND = EnumHand.MAIN_HAND;
    private static final StringBuilder ROWS = new StringBuilder();
    private static volatile Trial armed;
    private static Trial pending;
    private static Future<?> prepared;
    private static BlockPos base;
    private static long deadline;
    private static int next;
    private static boolean launched, finished;

    @SubscribeEvent
    public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !ENABLED || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!launched) {
                Path dir = mc.mcDataDir.toPath();
                Path marker = dir.resolve(".rb-waxed-sword-harvest");
                if (!(mc.currentScreen instanceof GuiMainMenu) || !Files.isRegularFile(marker)) return;
                launched = true;
                String nonce = new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim();
                check(nonce.matches("[0-9a-f]{32}") && !FMLLaunchHandler.isDeobfuscatedEnvironment(), "Expected leased stock SRG client");
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                check(ffd != null && "1.7.1".equals(ffd.getVersion()), "Expected loaded FFD 1.7.1");
                check(!Files.exists(dir.resolve("saves").resolve(WORLD)), "Expected a fresh survival save");
                ROWS.append("rb-waxed-sword-harvest-v2\nruntime\tsrg\tintegrated-local\tsurvival\t").append(nonce).append('\n');
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 4;
                deadline = after(180);
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT));
                return;
            }
            Trial trial = pending;
            if (trial != null && trial.error != null) throw trial.error;
            check(System.nanoTime() < deadline, "Timed out: " + status(mc));
            if (mc.world == null || mc.player == null || mc.currentScreen != null || mc.player.ticksExisted < 20) return;
            if (trial == armed && trial != null) {
                String server = trial.proof;
                if (server == null || !trial.endBlock(mc.world)) return;
                int endWear = wear(mc.player);
                if (!trial.veto && endWear != 2) return; // Wait for the normal server inventory update, if needed.
                // A canceled 1.12 break always needs block correction; don't synthesize a held-slot update.
                // Record the actual client wear, which may still differ from the server on the control.
                String row = trial.immediate + '\t' + server + '\t' + state(mc.world, trial.pos) + '\t' + endWear;
                ROWS.append(row).append('\n');
                System.out.println("[waxed sword] " + row);
                armed = pending = null;
                if (++next == 2) finish(mc, "PASS WITNESS native-sword-break-and-veto");
                return;
            }
            if (trial == null) {
                IntegratedServer server = mc.getIntegratedServer();
                check(server != null && mc.player.connection.getNetworkManager().isLocalChannel()
                        && mc.playerController.getCurrentGameType() == GameType.SURVIVAL, "Expected local integrated survival");
                if (base == null) {
                    BlockPos at = new BlockPos(mc.player);
                    base = new BlockPos((at.getX() & ~15) + 5, 65, (at.getZ() & ~15) + 10);
                }
                Trial setup = new Trial(mc.player.getUniqueID(), base, next == 1);
                pending = setup;
                prepared = server.addScheduledTask(() -> prepare(server, setup));
                deadline = after(35);
                return;
            }
            if (!prepared.isDone()) return;
            prepared.get();
            if (!mc.player.onGround || mc.player.getDistanceSq(trial.stand.getX() + .5, trial.stand.getY(), trial.stand.getZ() + .5) > .02
                    || !trial.bamboo.equals(mc.world.getBlockState(trial.pos)) || !ready(mc.player, trial.before)) return;
            RayTraceResult hit = mc.player.rayTrace(mc.playerController.getBlockReachDistance(), 1F);
            check(hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && trial.pos.equals(hit.getBlockPos())
                    && hit.sideHit == FACE, "Native ray missed offset bamboo: " + hit);
            check(!mc.playerController.getIsHittingBlock(), "Stale client dig");
            String before = state(mc.world, trial.pos);
            armed = trial;
            check(mc.playerController.clickBlock(hit.getBlockPos(), hit.sideHit) && !mc.playerController.getIsHittingBlock()
                    && trial.clientClicks == 1 && mc.world.isAirBlock(trial.pos), "Expected one native instant-break prediction");
            trial.immediate = "action\t" + trial.stage + '\t' + id(mc.player.getHeldItem(HAND).getItem()) + '\t' + HAND.name() + '\t'
                    + hit.sideHit.name() + '\t' + before + '\t' + trial.before + '\t' + state(mc.world, trial.pos) + '\t'
                    + wear(mc.player) + '\t' + trial.clientClicks;
            System.out.println("[waxed sword immediate] " + trial.immediate);
        } catch (Exception failure) {
            failure.printStackTrace();
            finish(mc, "FAIL step=" + next + " " + failure + " (" + status(mc) + ")");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void leftClick(PlayerInteractEvent.LeftClickBlock event) {
        EntityPlayer player = event.getEntityPlayer();
        Trial trial = matches(player, event.getPos());
        if (trial == null) return;
        try {
            check(event.getHand() == HAND && event.getFace() == FACE && !event.isCanceled()
                    && event.getUseItem() != Event.Result.DENY && event.getUseBlock() != Event.Result.DENY
                    && ready(player, trial.before) && trial.bamboo.equals(player.world.getBlockState(trial.pos)), "Unexpected native LeftClickBlock");
            check((player.world.isRemote ? ++trial.clientClicks : ++trial.serverClicks) == 1, "Duplicate LeftClickBlock");
        } catch (RuntimeException failure) { trial.error = failure; }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void breakEvent(BlockEvent.BreakEvent event) {
        Trial trial = matches(event.getPlayer(), event.getPos());
        if (trial == null) return;
        try {
            check(!event.getWorld().isRemote && !event.isCanceled() && trial.bamboo.equals(event.getState())
                    && trial.serverClicks == 1 && ready(event.getPlayer(), trial.before) && ++trial.breaks == 1,
                    "Expected a single, not already canceled server BreakEvent on the unspent sword");
            if (trial.veto) event.setCanceled(true);
            trial.canceled = event.isCanceled();
            trial.breakAt = event.getWorld().getTotalWorldTime();
        } catch (RuntimeException failure) { trial.error = failure; }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void entityJoined(EntityJoinWorldEvent event) {
        Trial trial = armed;
        if (trial == null || event.getWorld() != trial.server.getServerWorld() || !(event.getEntity() instanceof EntityItem)) return;
        EntityItem drop = (EntityItem) event.getEntity();
        // Entity#getPosition adds 0.5 to y before flooring; that misclassifies stock upper-half spawns.
        Vec3d offset = dropOffset(drop, trial.pos);
        if (!inside(offset, 0, 1, 0, 1)) return;
        try {
            check(inside(offset, .25, .75, .25, .75) && !trial.veto && trial.breakAt >= 0 && !event.isCanceled()
                    && ++trial.spawns == 1 && bambooDrop(drop),
                    "Unexpected bamboo spawn: " + drop.getItem() + " offset=" + offset + " veto=" + trial.veto);
            trial.spawn = drop.getUniqueID();
            trial.spawnOffset = offset;
        } catch (RuntimeException failure) { trial.error = failure; }
    }

    @SubscribeEvent
    public static void serverTick(TickEvent.ServerTickEvent event) {
        Trial trial = armed;
        if (event.phase != TickEvent.Phase.END || trial == null || trial.breakAt < 0 || trial.proof != null || trial.error != null) return;
        try {
            WorldServer world = trial.server.getServerWorld();
            long elapsed = world.getTotalWorldTime() - trial.breakAt;
            if (elapsed < SETTLE_TICKS) return;
            check(elapsed == SETTLE_TICKS, "Missed exact server observation tick: " + elapsed);
            check(trial.endBlock(world) && ready(trial.server, 2) && trial.canceled == trial.veto
                    && trial.serverClicks == 1 && trial.breaks == 1, "Wrong server state after accepted/canceled break");
            List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(trial.pos).grow(1.5, 1.0, 1.5));
            String itemResult = "none\t0\t-\t-", offsets = "-\t-";
            if (trial.veto) {
                check(trial.spawns == 0 && drops.isEmpty(), "Canceled break emitted a drop");
            } else {
                check(trial.spawns == 1 && trial.spawn != null && trial.spawnOffset != null && drops.size() == 1,
                        "Expected one lasting real bamboo drop: spawns=" + trial.spawns + " spawn=" + trial.spawn + " live=" + drops);
                EntityItem kept = drops.get(0);
                Vec3d end = dropOffset(kept, trial.pos);
                check(!kept.isDead && bambooDrop(kept) && trial.spawn.equals(kept.getUniqueID()) && inside(end, -1.5, 2.5, -1, 2),
                        "Wrong surviving bamboo entity: " + kept.getItem() + " offset=" + end);
                itemResult = id(kept.getItem().getItem()) + '\t' + kept.getItem().getCount() + '\t' + trial.spawn + '\t' + kept.getUniqueID();
                offsets = csv(trial.spawnOffset) + '\t' + csv(end);
            }
            trial.proof = trial.serverClicks + "\t" + trial.breaks + '\t' + (trial.canceled ? 1 : 0) + '\t' + state(world, trial.pos)
                    + '\t' + wear(trial.server) + '\t' + trial.spawns + '\t' + itemResult + '\t' + elapsed + '\t' + offsets;
        } catch (RuntimeException failure) { trial.error = failure; }
    }

    private static void prepare(IntegratedServer server, Trial trial) {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(trial.owner);
        check(player != null && player.dimension == 0 && player.interactionManager.getGameType() == GameType.SURVIVAL, "Missing same survival server player");
        trial.server = player;
        WorldServer world = player.getServerWorld();
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        for (int x = -1; x <= 1; x++) for (int z = -4; z <= 1; z++) {
            world.setBlockState(trial.stand.add(x, -1, z), Blocks.STONE.getDefaultState());
        }
        world.setBlockState(trial.pos.down(), Blocks.DIRT.getDefaultState());
        Block bamboo = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(BAMBOO));
        check(bamboo instanceof BlockBamboo && BAMBOO.equals(String.valueOf(bamboo.getRegistryName()))
                && world.isAirBlock(trial.pos) && world.isAirBlock(trial.pos.up()) && bamboo.canPlaceBlockAt(world, trial.pos),
                "Missing genuine supported FFD bamboo location");
        trial.bamboo = bamboo.getDefaultState();
        check(world.setBlockState(trial.pos, trial.bamboo) && trial.bamboo.getBlockHardness(world, trial.pos) > 0F,
                "Missing freshly planted nonzero-hardness bamboo");
        if (!trial.veto) {
            Item sword = ForgeRegistries.ITEMS.getValue(new ResourceLocation(TOOL));
            check(sword instanceof ItemSword && TOOL.equals(id(sword)), "Missing registered waxed sword");
            player.inventory.setInventorySlotContents(player.inventory.currentItem, new ItemStack(sword).setStackDisplayName(NAME));
            player.sendContainerToPlayer(player.inventoryContainer);
        }
        check(ready(player, trial.before) && trial.bamboo.getPlayerRelativeBlockHardness(player, world, trial.pos) == 1F,
                "Wrong original sword or FFD native instant-break eligibility");
        double x = trial.stand.getX() + .5, y = trial.stand.getY(), z = trial.stand.getZ() + .5;
        // FFD offsets bamboo in XZ; aim at the real selection box, then require a native player ray.
        Vec3d aim = trial.bamboo.getBoundingBox(world, trial.pos).getCenter().add(new Vec3d(trial.pos));
        double dx = aim.x - x, dz = aim.z - z;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) -Math.toDegrees(Math.atan2(aim.y - y - player.getEyeHeight(), Math.hypot(dx, dz)));
        player.connection.setPlayerLocation(x, y, z, yaw, pitch);
    }

    private static Trial matches(EntityPlayer player, BlockPos pos) {
        Trial trial = armed;
        return trial != null && trial.owner.equals(player.getUniqueID()) && trial.pos.equals(pos) ? trial : null;
    }

    private static Vec3d dropOffset(EntityItem drop, BlockPos pos) {
        return new Vec3d(drop.posX - pos.getX(), drop.posY - pos.getY(), drop.posZ - pos.getZ());
    }

    private static boolean inside(Vec3d offset, double minXZ, double maxXZ, double minY, double maxY) {
        return offset.x >= minXZ && offset.x < maxXZ && offset.y >= minY && offset.y < maxY
                && offset.z >= minXZ && offset.z < maxXZ;
    }

    private static String csv(Vec3d offset) { return offset.x + "," + offset.y + "," + offset.z; }

    private static boolean bambooDrop(EntityItem entity) {
        ItemStack stack = entity.getItem();
        return !stack.isEmpty() && stack.getCount() == 1 && BAMBOO.equals(id(stack.getItem()));
    }

    private static int wear(EntityPlayer player) {
        ItemStack stack = player.getHeldItem(HAND);
        if (player.dimension != 0 || player.isCreative() || player.isSpectator() || stack.isEmpty() || stack.getCount() != 1
                || !TOOL.equals(id(stack.getItem())) || !stack.hasDisplayName() || !NAME.equals(stack.getDisplayName())
                || stack.isItemEnchanted() || stack.getMaxDamage() != 128) return -1;
        return stack.getItemDamage();
    }

    private static boolean ready(EntityPlayer player, int expected) { return wear(player) == expected; }
    private static String id(Item item) { return String.valueOf(item.getRegistryName()); }
    private static String state(World world, BlockPos pos) { return String.valueOf(world.getBlockState(pos).getBlock().getRegistryName()); }
    private static long after(int seconds) { return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds); }
    private static void check(boolean condition, String message) { if (!condition) throw new IllegalStateException(message); }

    private static String status(Minecraft mc) {
        Trial trial = pending;
        if (mc.player == null || mc.world == null || trial == null) return "waiting for integrated survival";
        return trial.stage + " screen=" + mc.currentScreen + " feet=" + mc.player.getPositionVector() + " grounded=" + mc.player.onGround
                + " target=" + mc.world.getBlockState(trial.pos) + " wear=" + wear(mc.player) + " clientClick=" + trial.immediate
                + " spawns=" + trial.spawns + " spawnOffset=" + trial.spawnOffset + " server=" + trial.proof;
    }

    private static void finish(Minecraft mc, String verdict) {
        finished = true;
        try {
            Files.write(mc.mcDataDir.toPath().resolve(RESULT), (ROWS.toString() + verdict + '\n').getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) { failure.printStackTrace(); }
        finally { mc.shutdown(); }
    }

    private static final class Trial {
        final UUID owner;
        final BlockPos stand, pos;
        final boolean veto;
        final int before;
        final String stage;
        EntityPlayerMP server;
        IBlockState bamboo;
        int clientClicks, serverClicks, breaks, spawns;
        long breakAt = -1;
        boolean canceled;
        UUID spawn;
        Vec3d spawnOffset;
        String immediate;
        volatile String proof;
        volatile RuntimeException error;

        Trial(UUID owner, BlockPos base, boolean veto) {
            this.owner = owner;
            this.veto = veto;
            this.stage = veto ? "forge-veto" : "accepted";
            this.before = veto ? 2 : 0;
            this.stand = veto ? base.east(6) : base;
            this.pos = stand.north(3);
        }

        boolean endBlock(World world) {
            return veto ? bamboo.equals(world.getBlockState(pos)) : world.isAirBlock(pos);
        }
    }
}
