package local.rb112.centrifugebucket;

import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Stock integrated-client witness. Setup uses live tile NBT; the two clicks use vanilla block-use transport. */
@Mod(modid = CentrifugeBucketProbe.ID, name = "Centrifuge empty bucket probe", version = "1", clientSideOnly = true,
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = CentrifugeBucketProbe.ID, value = Side.CLIENT)
public final class CentrifugeBucketProbe {
    public static final String ID = "rb_centrifuge_bucket_probe";
    private static final boolean ENABLED = Boolean.getBoolean("rb.centrifugeBucket.probe");
    private static final String RUN = System.getProperty("rb.centrifugeBucket.run", "");
    private static final String SCHEMA = "rb-centrifuge-bucket-actions-v1";
    private static final String WORLD = "rb112-centrifuge-bucket";
    private static final String HONEY = Boolean.getBoolean("rb.centrifugeBucket.legacy") ? "resourcefulbees_honey" : "honey", RAINBOW = "resourcefulbees_rainbow_honey";
    private static final BlockPos STAND = new BlockPos(8, 65, 8), PIPE = new BlockPos(8, 65, 11);
    private static final Trial[] TRIALS = {
            new Trial("mixed", new BlockPos(11, 65, 8), EnumFacing.WEST, 100, RAINBOW, 1000),
            new Trial("split", new BlockPos(5, 65, 8), EnumFacing.EAST, 500, HONEY, 500)
    };
    private static final StringBuilder TRACE = new StringBuilder();
    private static volatile Attempt attempt;
    private static long started, entered;
    private static int phase, trial;
    private static boolean owned, finished;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            if (!owned) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                checkProfile(mc);
                owned = true;
                started = entered = System.nanoTime();
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                require(ffd != null && "1.7.1".equals(ffd.getVersion()), "wrong loaded FFD version");
                TRACE.append(SCHEMA).append('\t').append(RUN).append('\n');
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT).enableCommands());
                return;
            }
            long now = System.nanoTime();
            require(now - started < TimeUnit.SECONDS.toNanos(185)
                    && now - entered < TimeUnit.SECONDS.toNanos(phase == 0 ? 115 : 22), "timeout at phase " + phase + ", trial " + trial);
            if (mc.world == null || mc.player == null || mc.currentScreen != null || mc.player.ticksExisted <= 30) return;
            if (phase == 0) {
                server(mc, () -> { seed(serverPlayer(mc)); return null; });
                next(1);
            } else if (phase == 1) {
                Trial current = TRIALS[trial];
                if (!(mc.world.getBlockState(current.pos).getBlock() == CentrifugeContent.CENTRIFUGE
                        && mc.player.getHeldItemMainhand().getItem() == Items.BUCKET
                        && mc.player.getHeldItemMainhand().getCount() == 1
                        && mc.player.getDistanceSq(STAND.getX() + .5, STAND.getY(), STAND.getZ() + .5) < .04)) return;
                Attempt armed = new Attempt(current, mc.player.getUniqueID());
                attempt = armed;
                use(mc, current);
                next(2);
            } else if (phase == 2) {
                Attempt armed = attempt;
                Outcome sampled = server(mc, () -> clickResult(serverPlayer(mc), armed));
                ItemStack visible = mc.player.getHeldItemMainhand();
                if (sampled == null || visible.isEmpty() || visible.getItem() != sampled.item || visible.getCount() != sampled.count) return;
                TRACE.append(sampled.fields).append('\t').append(visible.getItem().getRegistryName())
                        .append('\t').append(visible.getCount()).append('\n');
                attempt = null;
                if (++trial == TRIALS.length) next(3);
                else {
                    server(mc, () -> { giveEmptyBucket(serverPlayer(mc)); return null; });
                    next(1);
                }
            } else if (phase == 3) {
                TRACE.append(server(mc, () -> pipe(serverPlayer(mc).getServerWorld())));
                finish(mc, null);
            }
        } catch (Throwable failure) { finish(mc, failure); }
    }

    // Observation only: the actual network packet and production interaction run unmodified.
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void serverClick(PlayerInteractEvent.RightClickBlock event) {
        if (!ENABLED || event.getWorld().isRemote) return;
        Attempt run = attempt;
        if (run == null || !run.player.equals(event.getEntityPlayer().getUniqueID())) return;
        run.count++;
        if (run.count != 1 || !event.getPos().equals(run.trial.pos) || event.getFace() != run.trial.face
                || event.getHand() != EnumHand.MAIN_HAND || event.isCanceled() || event.getUseBlock() == Event.Result.DENY
                || event.getItemStack().getItem() != Items.BUCKET || event.getItemStack().getCount() != 1) {
            run.invalid = true;
            return;
        }
        run.clicked = event.getWorld().getTotalWorldTime();
    }

    private static void checkProfile(Minecraft mc) throws IOException {
        Path profile = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty("rb.centrifugeBucket.game", "");
        require(RUN.matches("[0-9a-f]{32}") && !expected.isEmpty() && profile.equals(new File(expected).toPath().toRealPath())
                && "client".equals(profile.getFileName().toString()) && "rb-active-instance".equals(profile.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(profile.resolve(".rb-centrifuge-bucket-fixture")), StandardCharsets.US_ASCII))
                && !Files.exists(profile.resolve("saves").resolve(WORLD)), "expected freshly leased centrifuge profile");
    }

    private static void seed(EntityPlayerMP player) {
        WorldServer world = player.getServerWorld();
        require(!player.isCreative() && !player.isSpectator(), "use a survival player");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.setWorldTime(6000);
        world.setBlockState(STAND.down(), Blocks.STONE.getDefaultState());
        player.connection.setPlayerLocation(STAND.getX() + .5, STAND.getY(), STAND.getZ() + .5, -90F, 18F);
        for (Trial current : TRIALS) place(world, current.pos, current.first, current.secondFluid, current.second);
        place(world, PIPE, 500, HONEY, 1500);
        require(world.setBlockState(PIPE.east(), HoneyPotContent.POT.getDefaultState()), "cannot place the pipe receiver");
        giveEmptyBucket(player);
    }

    private static void place(WorldServer world, BlockPos pos, int first, String fluid, int second) {
        require(world.setBlockState(pos, CentrifugeContent.CENTRIFUGE.getDefaultState()), "cannot place centrifuge " + pos);
        TileCentrifuge tile = (TileCentrifuge) world.getTileEntity(pos);
        NBTTagCompound save = tile.writeToNBT(new NBTTagCompound());
        NBTTagCompound fluids = save.getCompoundTag("fluids");
        fluids.setTag("tank0", new FluidStack(FluidRegistry.getFluid(HONEY), first).writeToNBT(new NBTTagCompound()));
        fluids.setTag("tank1", new FluidStack(FluidRegistry.getFluid(fluid), second).writeToNBT(new NBTTagCompound()));
        tile.readFromNBT(save);
        tile.markDirty();
        IFluidHandler handler = port(world, pos, EnumFacing.NORTH);
        require(amount(handler, 0) == first && amount(handler, 1) == second
                && HONEY.equals(contents(handler, 0).getFluid().getName()) && fluid.equals(contents(handler, 1).getFluid().getName()),
                "seed did not reach live tanks at " + pos);
    }

    private static void giveEmptyBucket(EntityPlayerMP player) {
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.BUCKET));
        player.inventoryContainer.detectAndSendChanges();
    }

    private static void use(Minecraft mc, Trial current) {
        require(!mc.player.isCreative() && !mc.player.isSneaking(), "native click needs non-sneaking survival");
        Vec3d eye = mc.player.getPositionEyes(1F);
        Vec3d delta = new Vec3d(current.pos).addVector(.5, .6, .5).subtract(eye);
        mc.player.rotationYaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90);
        mc.player.rotationPitch = (float) -Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z)));
        RayTraceResult hit = mc.player.rayTrace(mc.playerController.getBlockReachDistance(), 1F);
        require(hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && current.pos.equals(hit.getBlockPos()) && hit.sideHit == current.face,
                "vanilla ray missed " + current.name + ": " + hit);
        // SUCCESS here is stock client prediction, NOT server acceptance of the fill.
        require(mc.playerController.processRightClickBlock(mc.player, mc.world, hit.getBlockPos(), hit.sideHit, hit.hitVec,
                EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS, "unexpected native client action result");
    }

    private static Outcome clickResult(EntityPlayerMP player, Attempt run) {
        require(!run.invalid && run.count <= 1, "duplicate, denied, or mismatched server right-click");
        WorldServer world = player.getServerWorld();
        long tick = world.getTotalWorldTime();
        if (run.count == 0 || tick < run.clicked + 2) return null;
        IFluidHandler handler = port(world, run.trial.pos, run.trial.face);
        ItemStack held = player.getHeldItemMainhand();
        require(!held.isEmpty() && held.getCount() == 1 && !player.isCreative(), "server did not retain or replace exactly one bucket");
        IFluidHandler container = FluidUtil.getFluidHandler(held);
        require(container != null, "result had no Forge fluid capability: " + held);
        FluidStack dose = container.drain(1000, false);
        String outFluid = dose == null ? "-" : dose.getFluid().getName();
        return new Outcome(held.getItem(), held.getCount(), fields(run.trial.name, run.clicked, tick, run.trial.face.getName(), "minecraft:bucket", 1,
                run.trial.first, run.trial.second, held.getItem().getRegistryName(), held.getCount(), amount(handler, 0), amount(handler, 1),
                outFluid, dose == null ? 0 : dose.amount));
    }

    private static String pipe(WorldServer world) {
        IFluidHandler source = port(world, PIPE, EnumFacing.EAST), dest = port(world, PIPE.east(), EnumFacing.WEST);
        for (IFluidTankProperties properties : source.getTankProperties())
            require(!properties.canFill() && properties.canDrain(), "centrifuge output properties changed");
        int first = amount(source, 0), second = amount(source, 1), pot = amount(dest, 0);
        FluidStack request = new FluidStack(FluidRegistry.getFluid(HONEY), 1000);
        int rejectedSim = source.fill(request, false), rejectedReal = source.fill(request, true);
        require(amount(source, 0) == first && amount(source, 1) == second, "rejected pipe insert mutated the source");
        FluidStack sim = FluidUtil.tryFluidTransfer(dest, source, 1000, false);
        int simFirst = amount(source, 0), simSecond = amount(source, 1), simPot = amount(dest, 0);
        FluidStack transferred = FluidUtil.tryFluidTransfer(dest, source, 1000, true);
        require(sim != null && transferred != null && sim.isFluidEqual(request) && transferred.isFluidEqual(request)
                && contents(dest, 0) != null && contents(dest, 0).isFluidEqual(request), "pipe did not move the registered honey");
        return fields("pipe", world.getTotalWorldTime(), "east>west", rejectedSim, rejectedReal, first, second, pot,
                sim.amount, simFirst, simSecond, simPot, transferred.amount, amount(source, 0), amount(source, 1), amount(dest, 0)) + '\n';
    }

    private static IFluidHandler port(WorldServer world, BlockPos pos, EnumFacing side) {
        IFluidHandler value = FluidUtil.getFluidHandler(world, pos, side);
        require(value != null, "missing sided Forge fluid capability at " + pos);
        return value;
    }

    private static FluidStack contents(IFluidHandler tank, int slot) { return tank.getTankProperties()[slot].getContents(); }
    private static int amount(IFluidHandler tank, int slot) { FluidStack stack = contents(tank, slot); return stack == null ? 0 : stack.amount; }
    private static String fields(Object... values) {
        StringBuilder line = new StringBuilder();
        for (Object value : values) { if (line.length() > 0) line.append('\t'); line.append(value); }
        return line.toString();
    }

    private static EntityPlayerMP serverPlayer(Minecraft mc) {
        EntityPlayerMP player = mc.getIntegratedServer().getPlayerList().getPlayerByUUID(mc.player.getUniqueID());
        require(player != null, "integrated server player missing");
        return player;
    }

    private static <T> T server(Minecraft mc, Callable<T> task) throws Exception {
        FutureTask<T> work = new FutureTask<>(task);
        mc.getIntegratedServer().addScheduledTask(work);
        return work.get(8, TimeUnit.SECONDS);
    }

    private static void next(int following) { phase = following; entered = System.nanoTime(); }
    private static void require(boolean ok, String reason) { if (!ok) throw new IllegalStateException(reason); }

    private static void finish(Minecraft mc, Throwable failure) {
        finished = true;
        attempt = null;
        if (failure != null) FMLLog.log.error("[centrifuge bucket] probe failed at phase " + phase + ", trial " + trial, failure);
        if (!owned) return;
        Path profile = mc.mcDataDir.toPath();
        String status = failure == null ? "COMPLETE\t" + RUN : "FAIL\t" + RUN + "\t" + failure;
        try {
            Files.write(profile.resolve("centrifuge-bucket-actions.tsv"), TRACE.toString().getBytes(StandardCharsets.US_ASCII), StandardOpenOption.CREATE_NEW);
            Files.write(profile.resolve("centrifuge-bucket-result.txt"), (status + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (IOException error) { FMLLog.log.error("[centrifuge bucket] cannot write evidence", error); }
        mc.shutdown();
    }

    private static final class Trial {
        final String name, secondFluid;
        final BlockPos pos;
        final EnumFacing face;
        final int first, second;
        Trial(String name, BlockPos pos, EnumFacing face, int first, String secondFluid, int second) {
            this.name = name; this.pos = pos; this.face = face; this.first = first; this.secondFluid = secondFluid; this.second = second;
        }
    }

    private static final class Outcome {
        final Item item;
        final int count;
        final String fields;
        Outcome(Item item, int count, String fields) {
            this.item = item; this.count = count; this.fields = fields;
        }
    }

    private static final class Attempt {
        final Trial trial;
        final UUID player;
        // Only the integrated server thread accesses the mutable observations.
        long clicked;
        int count;
        boolean invalid;
        Attempt(Trial trial, UUID player) { this.trial = trial; this.player = player; }
    }
}
