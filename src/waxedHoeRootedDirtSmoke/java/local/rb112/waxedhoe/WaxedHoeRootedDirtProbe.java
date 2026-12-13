package local.rb112.waxedhoe;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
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
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.block.BlockRootedDirt;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = WaxedHoeRootedDirtProbe.MOD, name = "RB Waxed Hoe Rooted Dirt Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = WaxedHoeRootedDirtProbe.MOD, value = Side.CLIENT)
public final class WaxedHoeRootedDirtProbe {
    static final String MOD = "rbwaxedhoesmoke";
    private static final boolean ENABLED = Boolean.getBoolean("resourcefulbees.smoke.waxedHoeRootedDirt");
    private static final String WORLD = "RBWaxedHoeRootedDirt", RESULT = "waxed-hoe-rooted-dirt.tsv";
    private static final String SOIL = "farmers_future_delight:rooted_dirt", ROOTS = "farmers_future_delight:hanging_roots";
    private static final String TOOL = "resourcefulbees:waxed_hoe", LABEL = "RB R60 Rooted Dirt Witness";
    private static final EnumHand HAND = EnumHand.MAIN_HAND;
    private static final StringBuilder ROWS = new StringBuilder();
    private static volatile Trial armed;
    private static Trial pending;
    private static Future<?> prepared;

    private static BlockPos base;
    private static String lease;
    private static long deadline;
    private static int next;
    private static boolean finished;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (lease == null) {
                Path dir = mc.mcDataDir.toPath();
                Path marker = dir.resolve(".rb-waxed-hoe-rooted-dirt");
                if (!(mc.currentScreen instanceof GuiMainMenu) || !Files.isRegularFile(marker)) return;
                lease = new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim();
                check(lease.matches("[0-9a-f]{32}") && !FMLLaunchHandler.isDeobfuscatedEnvironment(), "Expected private stock SRG client");
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                check(ffd != null && "1.7.1".equals(ffd.getVersion()), "Expected loaded FFD 1.7.1");
                check(!Files.exists(dir.resolve("saves").resolve(WORLD)), "Fresh save required");
                ROWS.append("rb-waxed-hoe-rooted-dirt-v1\nruntime\tsrg\tintegrated-local\tsurvival\t").append(lease).append('\n');
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 4;
                deadline = after(180);
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT));
                return;
            }
            Trial t = armed;
            if (t != null && t.error != null) throw t.error;
            check(System.nanoTime() < deadline, "Timeout at click " + next);
            if (mc.player == null || mc.world == null || mc.currentScreen != null || mc.player.ticksExisted < 20) return;
            if (t != null) {
                String server = t.proof;
                if (server == null || !t.matches(mc.world, mc.player, true)) return;
                String row = t.start + '\t' + server + '\t' + state(mc.world, mc.player, t.pos) + '\t' + rootCount(mc.player);
                ROWS.append(row).append('\n');
                System.out.println("[waxed hoe] " + row);
                armed = pending = null;
                if (++next == 3) finish(mc, "PASS WITNESS native-hoe-right-click-and-pickup");
                return;
            }
            if (pending == null) {
                IntegratedServer server = mc.getIntegratedServer();
                check(server != null && mc.player.connection.getNetworkManager().isLocalChannel() && survival(mc.player)
                        && mc.playerController.getCurrentGameType() == GameType.SURVIVAL, "Expected real local overworld survival");
                if (base == null) {
                    BlockPos at = new BlockPos(mc.player);
                    base = new BlockPos((at.getX() & ~15) + 6, 65, (at.getZ() & ~15) + 8);
                }
                Trial setup = new Trial(next, mc.player.getUniqueID(), base);
                pending = setup;
                prepared = server.addScheduledTask(() -> prepare(server, setup));
                deadline = after(30);
                return;
            }
            if (!prepared.isDone()) return;
            prepared.get();
            t = pending;
            if (!mc.player.onGround || !t.matches(mc.world, mc.player, false)
                    || mc.player.getDistanceSq(t.stand.getX() + .5, t.stand.getY(), t.stand.getZ() + .5) > .02
                    || Math.abs(mc.player.rotationPitch - t.pitch) > .01F) return;
            RayTraceResult hit = mc.player.rayTrace(mc.playerController.getBlockReachDistance(), 1F);
            check(hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && t.pos.equals(hit.getBlockPos())
                    && hit.sideHit == t.face, "Native ray missed " + t.stage + ": " + hit);
            String before = state(mc.world, mc.player, t.pos);
            armed = t;
            EnumActionResult result = mc.playerController.processRightClickBlock(mc.player, mc.world, hit.getBlockPos(), hit.sideHit, hit.hitVec, HAND);
            check(t.clientClicks == 1 && result == EnumActionResult.SUCCESS && t.matches(mc.world, mc.player, false),
                    "Wrong client prediction/click: " + result);
            t.start = "action\t" + t.stage + '\t' + id(mc.player.getHeldItem(HAND)) + '\t' + HAND.name() + '\t' + hit.sideHit.name()
                    + '\t' + id(mc.world.getBlockState(t.pos.up()).getBlock()) + '\t' + before + '\t' + result.name()
                    + '\t' + state(mc.world, mc.player, t.pos) + '\t' + t.clientClicks;
        } catch (Exception failure) {
            failure.printStackTrace();
            finish(mc, "FAIL click=" + next + " " + failure + " (" + status(mc) + ")");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void rightClick(PlayerInteractEvent.RightClickBlock event) {
        EntityPlayer player = event.getEntityPlayer();
        Trial t = matching(player, event.getPos());
        if (t == null) return;
        try {
            check(event.getHand() == HAND && event.getFace() == t.face && !event.isCanceled()
                    && event.getUseItem() != Event.Result.DENY && event.getUseBlock() != Event.Result.DENY
                    && t.matches(player.world, player, false), "Unexpected or preempted native RightClickBlock");
            check((player.world.isRemote ? ++t.clientClicks : ++t.serverClicks) == 1, "Duplicate RightClickBlock");
        } catch (RuntimeException failure) { t.error = failure; }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void placement(BlockEvent.PlaceEvent event) {
        EntityPlayer player = event.getPlayer();
        if (player == null || player.world.isRemote) return;
        Trial t = matching(player, event.getPos());
        if (t == null) return;
        try {
            check(!event.isCanceled() && event.getHand() == HAND && t.serverClicks == 1 && ++t.places == 1
                    && SOIL.equals(id(event.getBlockSnapshot().getReplacedBlock().getBlock()))
                    && Blocks.DIRT.getDefaultState().equals(event.getPlacedBlock())
                    && t.held(player, t.index), "Wrong native rooted dirt placement snapshot");
            if (t.veto) {
                event.setCanceled(true);
                t.vetoedAt = player.world.getTotalWorldTime();
            }
        } catch (RuntimeException failure) { t.error = failure; }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void spawned(EntityJoinWorldEvent event) {
        Trial t = armed;
        if (t == null || event.getWorld().isRemote || event.getWorld() != t.player.getServerWorld()
                || !(event.getEntity() instanceof EntityItem)) return;
        EntityItem drop = (EntityItem) event.getEntity();
        ItemStack stack = drop.getItem();
        BlockPos cell = new BlockPos(drop.posX, drop.posY, drop.posZ);
        BlockPos expected = t.pos.offset(t.face);
        if (!ROOTS.equals(id(stack)) && !cell.equals(expected)) return;
        try {
            check(!event.isCanceled() && !t.veto && t.serverClicks == 1 && t.places == 1 && t.drop == null
                    && ROOTS.equals(id(stack)) && stack.getCount() == 1 && cell.equals(expected),
                    "Expected exactly one accepted hanging roots entity in " + expected + "; got " + stack + " at " + cell);
            t.spawn = id(stack) + '\t' + stack.getCount() + '\t' + (cell.getX() - t.pos.getX()) + ','
                    + (cell.getY() - t.pos.getY()) + ',' + (cell.getZ() - t.pos.getZ()) + '\t' + drop.getUniqueID();
            t.spawnedAt = event.getWorld().getTotalWorldTime();
            t.drop = drop;
        } catch (RuntimeException failure) { t.error = failure; }
    }

    @SubscribeEvent public static void picked(PlayerEvent.ItemPickupEvent event) {
        Trial t = armed;
        if (t == null || event.player != t.player || !ROOTS.equals(id(event.getStack()))) return;
        try {
            check(event.getOriginalEntity() == t.drop && t.pickedAt < 0 && event.getStack().getCount() == 1,
                    "Pickup did not consume the same single hanging roots entity");
            t.picked = event.getOriginalEntity().getUniqueID();
            t.pickedAt = t.player.getServerWorld().getTotalWorldTime();
        } catch (RuntimeException failure) { t.error = failure; }
    }

    @SubscribeEvent public static void serverTick(TickEvent.ServerTickEvent event) {
        Trial t = armed;
        if (event.phase != TickEvent.Phase.END || t == null || t.error != null || t.serverClicks != 1 || t.proof != null) return;
        try {
            EntityPlayerMP p = t.player;
            World world = p.getServerWorld();
            long now = world.getTotalWorldTime();
            if (t.veto) {
                if (t.vetoedAt < 0 || now - t.vetoedAt < 30) return;
                check(t.drop == null && t.pickedAt < 0 && t.matches(world, p, true), "Canceled PlaceEvent left side effects");
                t.proof = t.serverClicks + "\t" + t.places + "\t1\t" + state(world, p, t.pos) + "\tnone\t0\t-\t-\t-\t" + rootCount(p);
                return;
            }
            if (t.drop == null) return;
            if (t.pickedAt < 0) {
                // If the drop drifted away, relocate only the player. Vanilla handles collision/pickup.
                if (!t.approached && t.drop.onGround && now - t.spawnedAt >= 25) {
                    check(!t.drop.isDead && world.getEntityByID(t.drop.getEntityId()) == t.drop, "Drop never entered server world");
                    p.connection.setPlayerLocation(t.drop.posX, t.drop.posY, t.drop.posZ, 180F, 0F);
                    t.approached = true;
                }
                return;
            }
            if (now - t.pickedAt < 5) return;
            check(t.drop.isDead && t.matches(world, p, true),
                    "Native till/pickup did not yield ordinary dirt, one wear and one inventory root on the same hoe");
            t.proof = t.serverClicks + "\t" + t.places + "\t0\t" + state(world, p, t.pos) + '\t' + t.spawn
                    + '\t' + t.picked + '\t' + rootCount(p);
        } catch (RuntimeException failure) { t.error = failure; }
    }

    private static void prepare(IntegratedServer server, Trial t) {
        EntityPlayerMP p = server.getPlayerList().getPlayerByUUID(t.owner);
        check(p != null && survival(p) && p.interactionManager.getGameType() == GameType.SURVIVAL, "Expected matching survival server player");
        t.player = p;
        World world = p.getServerWorld();
        if (t.index == 0) {
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            for (int x = -2; x <= 6; x++) for (int z = -2; z <= 2; z++)
                world.setBlockState(t.stand.add(x, -1, z), Blocks.STONE.getDefaultState());
            Item hoe = ForgeRegistries.ITEMS.getValue(new ResourceLocation(TOOL));
            check(hoe != null && TOOL.equals(String.valueOf(hoe.getRegistryName())), "Missing registered waxed hoe");
            Item roots = ForgeRegistries.ITEMS.getValue(new ResourceLocation(ROOTS));
            check(roots != null && ROOTS.equals(String.valueOf(roots.getRegistryName())), "Missing registered FFD hanging roots item");
            check(rootCount(p) == 0 && p.getHeldItem(HAND).isEmpty(), "Expected initially empty hand and no hanging roots");
            // The named hoe is seeded once; normal server slot sync may copy the Java object.
            p.inventory.setInventorySlotContents(p.inventory.currentItem, new ItemStack(hoe).setStackDisplayName(LABEL));
            p.sendContainerToPlayer(p.inventoryContainer);
        }
        Block rooted = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(SOIL));
        check(rooted instanceof BlockRootedDirt && SOIL.equals(id(rooted)), "Missing registered FFD rooted dirt");
        check(world.setBlockState(t.pos, rooted.getDefaultState()), "Could not place native rooted dirt");
        if (t.face == EnumFacing.SOUTH) check(world.setBlockState(t.pos.up(), Blocks.STONE.getDefaultState()), "Missing stone cover");
        check(t.matches(world, p, false), "Wrong server starting block, roots or original hoe");
        p.connection.setPlayerLocation(t.stand.getX() + .5, t.stand.getY(), t.stand.getZ() + .5, 180F, t.pitch);
    }

    private static Trial matching(EntityPlayer player, BlockPos pos) {
        Trial t = armed;
        return t != null && t.owner.equals(player.getUniqueID()) && t.pos.equals(pos) ? t : null;
    }

    private static String state(World world, EntityPlayer p, BlockPos pos) {
        return id(world.getBlockState(pos).getBlock()) + '\t' + p.getHeldItem(HAND).getItemDamage();
    }

    private static String id(Block block) { return String.valueOf(block.getRegistryName()); }
    private static String id(ItemStack stack) { return String.valueOf(stack.getItem().getRegistryName()); }
    private static int rootCount(EntityPlayer p) {
        int count = 0;
        for (ItemStack stack : p.inventory.mainInventory) if (!stack.isEmpty() && ROOTS.equals(id(stack))) count += stack.getCount();
        return count;
    }
    private static boolean survival(EntityPlayer p) { return p.dimension == 0 && !p.isCreative() && !p.isSpectator(); }
    private static long after(int seconds) { return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds); }
    private static void check(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }

    private static String status(Minecraft mc) {
        Trial t = pending;
        if (t == null || mc.player == null || mc.world == null) return "waiting for local integrated survival";
        return t.stage + " screen=" + mc.currentScreen + " feet=" + mc.player.getPositionVector() + " ground=" + mc.player.onGround
                + " pitch=" + mc.player.rotationPitch + " target=" + mc.world.getBlockState(t.pos) + " held=" + mc.player.getHeldItem(HAND)
                + " clicks=" + t.clientClicks + '/' + t.serverClicks + " places=" + t.places + " drop=" + t.drop + " picked=" + t.pickedAt
                + " roots=" + rootCount(mc.player) + " server=" + t.proof;
    }

    private static void finish(Minecraft mc, String verdict) {
        finished = true;
        try {
            Files.write(mc.mcDataDir.toPath().resolve(RESULT), (ROWS.toString() + verdict + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception failure) { failure.printStackTrace(); }
        finally { mc.shutdown(); }
    }

    private static final class Trial {
        final int index;
        final UUID owner;
        final BlockPos stand, pos;
        final EnumFacing face;
        final String stage;
        final float pitch;
        final boolean veto;
        EntityPlayerMP player;
        int clientClicks;
        String start, spawn;
        UUID picked;
        long spawnedAt, vetoedAt = -1;
        boolean approached;
        volatile int serverClicks, places;
        volatile EntityItem drop;
        volatile long pickedAt = -1;
        volatile String proof;
        volatile RuntimeException error;

        Trial(int index, UUID owner, BlockPos base) {
            this.index = index;
            this.owner = owner;
            this.veto = index == 2;
            this.stand = index == 0 ? base : veto ? base.south(2) : base.east(4);
            this.face = index == 1 ? EnumFacing.DOWN : EnumFacing.SOUTH;
            this.pos = face == EnumFacing.DOWN ? stand.up(2) : stand.north().up();
            this.stage = index == 0 ? "covered-side" : veto ? "covered-veto" : "bottom";
            this.pitch = face == EnumFacing.DOWN ? -90F : 4F;
        }

        boolean held(EntityPlayer player, int damage) {
            ItemStack stack = player.getHeldItem(HAND);
            return survival(player) && !stack.isEmpty() && stack.getCount() == 1 && TOOL.equals(id(stack))
                    && LABEL.equals(stack.getDisplayName()) && !stack.isItemEnchanted() && stack.getMaxDamage() == 128
                    && stack.getItemDamage() == damage;
        }

        boolean matches(World world, EntityPlayer player, boolean after) {
            boolean converted = after && !veto;
            int count = index + (converted ? 1 : 0);
            return held(player, count) && rootCount(player) == count
                    && (converted ? Blocks.DIRT.getDefaultState().equals(world.getBlockState(pos))
                                  : SOIL.equals(id(world.getBlockState(pos).getBlock())))
                    && (face == EnumFacing.SOUTH ? Blocks.STONE.equals(world.getBlockState(pos.up()).getBlock())
                                                 : world.isAirBlock(pos.up()) && world.isAirBlock(pos.down()));
        }
    }
}
