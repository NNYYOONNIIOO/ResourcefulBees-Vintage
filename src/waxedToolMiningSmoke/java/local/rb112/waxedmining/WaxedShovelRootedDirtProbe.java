package local.rb112.waxedmining;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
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
import xy177.farmersfuturedelight.common.block.BlockRootedDirt;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

@Mod(modid = WaxedShovelRootedDirtProbe.MOD, name = "RB Waxed Shovel Rooted Dirt Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
@Mod.EventBusSubscriber(modid = WaxedShovelRootedDirtProbe.MOD, value = Side.CLIENT)
public final class WaxedShovelRootedDirtProbe {
    static final String MOD = "rbwaxedshovelsmoke";
    private static final boolean ENABLED = Boolean.getBoolean("resourcefulbees.smoke.waxedShovelRootedDirt");
    private static final String WORLD = "RBWaxedShovelRootedDirt", RESULT = "waxed-shovel-rooted-dirt.tsv";
    private static final String ROOT = "farmers_future_delight:rooted_dirt", PATH = "minecraft:grass_path";
    private static final String WAXED = "resourcefulbees:waxed_shovel", IRON = "minecraft:iron_shovel";
    private static final EnumHand HAND = EnumHand.MAIN_HAND;
    private static final EnumFacing FACE = EnumFacing.SOUTH;
    private static final String[] STAGES = {"clear", "repeat", "covered", "vanilla", "veto"};
    private static final StringBuilder ROWS = new StringBuilder();
    private static volatile Trial armed;
    private static Trial pending;
    private static Future<?> prepared;
    private static BlockPos stand;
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
                Path marker = dir.resolve(".rb-waxed-shovel-rooted-dirt");
                if (!(mc.currentScreen instanceof GuiMainMenu) || !Files.isRegularFile(marker)) return;
                lease = new String(Files.readAllBytes(marker), StandardCharsets.UTF_8).trim();
                check(lease.matches("[0-9a-f]{32}") && !FMLLaunchHandler.isDeobfuscatedEnvironment(), "Expected private stock SRG client");
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                check(ffd != null && "1.7.1".equals(ffd.getVersion()), "Expected loaded FFD 1.7.1");
                check(!Files.exists(dir.resolve("saves").resolve(WORLD)), "Fresh save required");
                ROWS.append("rb-waxed-shovel-rooted-dirt-v1\nruntime\tsrg\tintegrated-local\tsurvival\t").append(lease).append('\n');
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 4;
                deadline = after(180);
                mc.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT));
                return;
            }
            Trial trial = armed;
            if (trial != null && trial.error != null) throw trial.error;
            check(System.nanoTime() < deadline, "Timeout at " + STAGES[next] + " (" + status(mc) + ")");
            if (mc.player == null || mc.world == null || mc.currentScreen != null || mc.player.ticksExisted < 20) return;
            if (trial != null) {
                State server = trial.after;
                if (server == null || !server.matches(mc.world, mc.player, trial)) return;
                State client = state(mc.world, mc.player, trial);
                String row = trial.row(client, server);
                ROWS.append(row).append('\n');
                System.out.println("[waxed shovel] " + row);
                armed = null;
                pending = null;
                if (++next == STAGES.length) finish(mc, "PASS WITNESS native-shovel-right-click");
                return;
            }
            if (pending == null) {
                IntegratedServer server = mc.getIntegratedServer();
                check(server != null && mc.player.connection.getNetworkManager().isLocalChannel() && survival(mc.player)
                        && mc.playerController.getCurrentGameType() == GameType.SURVIVAL, "Expected real local overworld survival");
                if (stand == null) {
                    BlockPos at = new BlockPos(mc.player);
                    stand = new BlockPos((at.getX() & ~15) + 8, 65, (at.getZ() & ~15) + 9);
                }
                Trial setup = new Trial(next, mc.player.getUniqueID(), stand.north(2).up());
                pending = setup;
                prepared = server.addScheduledTask(() -> prepare(server, setup));
                deadline = after(25);
                return;
            }
            if (!prepared.isDone()) return;
            prepared.get();
            trial = pending;
            if (!mc.player.onGround || !trial.before.matches(mc.world, mc.player, trial)
                    || mc.player.getDistanceSq(stand.getX() + .5, stand.getY(), stand.getZ() + .5) > .02) return;
            RayTraceResult hit = mc.player.rayTrace(mc.playerController.getBlockReachDistance(), 1F);
            check(hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && trial.pos.equals(hit.getBlockPos())
                    && hit.sideHit == FACE, "Native side ray missed " + STAGES[next] + ": " + hit);
            armed = trial;
            trial.prediction = mc.playerController.processRightClickBlock(mc.player, mc.world, hit.getBlockPos(), hit.sideHit, hit.hitVec, HAND);
            check(trial.clientClicks == 1, "Missing client RightClickBlock");
            trial.immediate = state(mc.world, mc.player, trial);
            check(trial.before.matches(mc.world, mc.player, trial), "Client predicted a block or durability change");
        } catch (Exception e) {
            e.printStackTrace();
            finish(mc, "FAIL stage=" + next + " " + e + " (" + status(mc) + ")");
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void rightClick(PlayerInteractEvent.RightClickBlock event) {
        EntityPlayer player = event.getEntityPlayer();
        Trial trial = matching(player, event.getPos());
        if (trial == null) return;
        try {
            check(survival(player) && event.getHand() == HAND && event.getFace() == FACE && !event.isCanceled()
                    && event.getUseItem() != Event.Result.DENY && event.getUseBlock() != Event.Result.DENY
                    && trial.before.matches(player.world, player, trial), "Unexpected or preempted native RightClickBlock");
            check((player.world.isRemote ? ++trial.clientClicks : ++trial.serverClicks) == 1, "Duplicate RightClickBlock");
        } catch (RuntimeException e) { trial.error = e; }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void placement(BlockEvent.PlaceEvent event) {
        EntityPlayer player = event.getPlayer();
        if (player == null || player.world.isRemote) return;
        Trial trial = matching(player, event.getPos());
        if (trial == null) return;
        try {
            check(!event.isCanceled() && event.getHand() == HAND && trial.serverClicks == 1 && ++trial.places == 1
                    && ROOT.equals(id(event.getBlockSnapshot().getReplacedBlock().getBlock())) && PATH.equals(id(event.getPlacedBlock().getBlock()))
                    && trial.held(player) && player.getHeldItem(HAND).getItemDamage() == trial.before.damage,
                    "Wrong or preempted rooted dirt placement snapshot");
            if (trial.index == 4) {
                event.setCanceled(true);
                trial.vetoes++;
            }
        } catch (RuntimeException e) { trial.error = e; }
    }

    @SubscribeEvent public static void serverTick(TickEvent.ServerTickEvent event) {
        Trial trial = armed;
        if (event.phase != TickEvent.Phase.END || trial == null || trial.error != null || trial.serverClicks != 1
                || trial.after != null || ++trial.serverTicks < 3) return;
        try {
            EntityPlayerMP player = trial.serverPlayer;
            State observed = state(player.getServerWorld(), player, trial);
            check(survival(player) && observed.above.equals(trial.before.above), "Server observation left the survival fixture");
            trial.after = observed;
        } catch (RuntimeException e) { trial.error = e; }
    }

    private static void prepare(IntegratedServer server, Trial trial) {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(trial.owner);
        check(player != null && survival(player) && player.interactionManager.getGameType() == GameType.SURVIVAL,
                "Expected matching survival server player");
        World world = player.getServerWorld();
        if (trial.index == 0) {
            for (int z = -2; z <= 1; z++) world.setBlockState(stand.add(0, -1, z), Blocks.STONE.getDefaultState());
            world.setBlockState(trial.pos.down(), Blocks.STONE.getDefaultState());
            player.connection.setPlayerLocation(stand.getX() + .5, stand.getY(), stand.getZ() + .5, 180F, 4F);
        }
        if (trial.index != 1) { // Keep both the block and the very same stack for the second click.
            Block rooted = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(ROOT));
            check(rooted instanceof BlockRootedDirt && ROOT.equals(id(rooted)), "Missing enabled FFD rooted dirt");
            world.setBlockState(trial.pos, rooted.getDefaultState());
            world.setBlockState(trial.pos.up(), (trial.index == 2 ? Blocks.STONE : Blocks.AIR).getDefaultState());
            Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(trial.tool));
            check(item != null && trial.tool.equals(String.valueOf(item.getRegistryName())), "Missing held test shovel");
            player.inventory.setInventorySlotContents(player.inventory.currentItem, new ItemStack(item).setStackDisplayName(trial.label));
            player.sendContainerToPlayer(player.inventoryContainer);
        }
        trial.serverPlayer = player;
        trial.before = state(world, player, trial);
        if (trial.index != 1) check(ROOT.equals(trial.before.block) && trial.before.damage == 0, "Fixture failed to seed the fresh state");
        check(trial.before.above.equals(trial.index == 2 ? "minecraft:stone" : "minecraft:air"), "Fixture cover mismatch");
    }

    private static Trial matching(EntityPlayer p, BlockPos pos) {
        Trial trial = armed;
        return trial != null && trial.pos.equals(pos) && trial.owner.equals(p.getUniqueID()) ? trial : null;
    }

    private static State state(World world, EntityPlayer p, Trial trial) {
        check(trial.held(p), "Lost the exact named shovel or tool count");
        return new State(id(world.getBlockState(trial.pos).getBlock()), id(world.getBlockState(trial.pos.up()).getBlock()),
                p.getHeldItem(HAND).getItemDamage());
    }

    private static String id(Block block) { return String.valueOf(block.getRegistryName()); }
    private static boolean survival(EntityPlayer p) { return p.dimension == 0 && !p.isCreative() && !p.isSpectator(); }
    private static long after(int seconds) { return System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds); }
    private static void check(boolean good, String message) { if (!good) throw new IllegalStateException(message); }

    private static String status(Minecraft mc) {
        Trial trial = pending;
        if (trial == null || mc.player == null || mc.world == null) return "waiting for private integrated survival";
        return "screen=" + mc.currentScreen + " onGround=" + mc.player.onGround + " pos=" + mc.player.getPositionVector()
                + " held=" + mc.player.getHeldItem(HAND) + " target=" + mc.world.getBlockState(trial.pos)
                + " above=" + mc.world.getBlockState(trial.pos.up()) + " clicks=" + trial.clientClicks + "/" + trial.serverClicks
                + " placement/veto=" + trial.places + "/" + trial.vetoes + " server=" + trial.after;
    }

    private static void finish(Minecraft mc, String verdict) {
        finished = true;
        try {
            Files.write(mc.mcDataDir.toPath().resolve(RESULT), (ROWS.toString() + verdict + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE_NEW);
        } catch (Exception e) { e.printStackTrace(); }
        finally { mc.shutdown(); }
    }

    private static final class Trial {
        final int index;
        final UUID owner;
        final BlockPos pos;
        final String tool, label;
        EntityPlayerMP serverPlayer;
        State before, immediate;
        EnumActionResult prediction;
        int clientClicks, serverTicks;
        volatile int serverClicks, places, vetoes;
        volatile State after;
        volatile RuntimeException error;

        Trial(int index, UUID owner, BlockPos pos) {
            this.index = index;
            this.owner = owner;
            this.pos = pos;
            tool = index == 3 ? IRON : WAXED;
            label = "RB Rooted Dirt Witness " + (index == 1 ? 0 : index);
        }

        boolean held(EntityPlayer p) {
            ItemStack stack = p.getHeldItem(HAND);
            return !stack.isEmpty() && stack.getCount() == 1 && tool.equals(String.valueOf(stack.getItem().getRegistryName()))
                    && label.equals(stack.getDisplayName()) && !stack.isItemEnchanted();
        }

        String row(State client, State server) {
            return "action\t" + STAGES[index] + "\t" + tool + "\t" + HAND.name() + "\t" + FACE.name() + "\t" + before.above
                    + "\t" + before.block + "\t" + before.damage + "\t" + prediction.name()
                    + "\t" + immediate.block + "\t" + immediate.damage + "\t" + client.block + "\t" + client.damage
                    + "\t" + server.block + "\t" + server.damage + "\t" + clientClicks + "\t" + serverClicks + "\t" + places + "\t" + vetoes;
        }
    }

    private static final class State {
        final String block, above;
        final int damage;
        State(String block, String above, int damage) { this.block = block; this.above = above; this.damage = damage; }
        boolean matches(World world, EntityPlayer p, Trial trial) {
            return trial.held(p) && damage == p.getHeldItem(HAND).getItemDamage()
                    && block.equals(id(world.getBlockState(trial.pos).getBlock()))
                    && above.equals(id(world.getBlockState(trial.pos.up()).getBlock()));
        }
        @Override public String toString() { return block + "/" + damage + "/" + above; }
    }
}
