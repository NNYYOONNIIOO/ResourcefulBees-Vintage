package local.rb112.machineintake;

import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.play.server.SPacketUpdateTileEntity;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** The same stock client/server actions on both releases; no expected outcome is passed to this mod. */
@Mod(modid = MachineHoneyIntakeProbe.ID, name = "Machine honey intake probe", version = "1", clientSideOnly = true,
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
@Mod.EventBusSubscriber(modid = MachineHoneyIntakeProbe.ID, value = Side.CLIENT)
public final class MachineHoneyIntakeProbe {
    public static final String ID = "rb_machine_honey_intake_probe";
    private static final boolean ENABLED = Boolean.getBoolean("rb.machineIntake.probe");
    private static final String RUN = System.getProperty("rb.machineIntake.run", "");
    private static final String SCHEMA = "rb-machine-honey-intake-v1", WORLD = "rb112-machine-honey-intake";
    private static final String PACK = "00-rb-intake-water", TAG = "data/c/tags/fluid/honey.json";
    private static final byte[] META = ascii("{\"pack\":{\"pack_format\":3,\"description\":\"RB water intake witness\"}}\n");
    private static final byte[] WATER_TAG = ascii("{\"values\":[\"minecraft:water\"]}\n");
    private static final BlockPos STAND = new BlockPos(8, 65, 8);
    private static final Machine CHAMBER = new Machine("chamber", 11, EnumFacing.WEST, "solidification_chamber",
            "solidification.TileSolidificationChamber", "GuiSolidification");
    private static final Machine GENERATOR = new Machine("generator", 5, EnumFacing.EAST, "honey_generator",
            "generator.TileHoneyGenerator", "GuiHoneyGenerator");
    private static final Machine[] MACHINES = {CHAMBER, GENERATOR};
    private static final Step[] STEPS = {new Step("default", CHAMBER), new Step("default", GENERATOR), new Step("add", null),
            new Step("tagged", CHAMBER), new Step("tagged", GENERATOR), new Step("remove", null),
            new Step("withdrawn", CHAMBER), new Step("withdrawn", GENERATOR), new Step("draw", CHAMBER), new Step("draw", GENERATOR)};
    private static final StringBuilder TRACE = new StringBuilder();
    // These attempts cross threads; click/command fields are only written and sampled on the server thread.
    private static volatile Click click;
    private static volatile Reload reload;
    private static volatile IntegratedServer closing;
    private static volatile boolean stopArmed;
    private static volatile int stopSaves;
    private static Future<?> stopRequest;
    private static Throwable error;
    private static long started, entered;
    private static int phase, index;
    private static boolean owned, finished;

    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) {
        if (!ENABLED || finished || event.phase != TickEvent.Phase.END) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (closing != null) {
            try { awaitStop(mc); }
            catch (Throwable failure) {
                error = failure;
                FMLLog.log.error("[machine intake] safe close failed", failure);
                if (closing.isServerStopped()) finish(mc, false);
                else finished = true; // The private launcher owns the timeout; never disconnect a still-running server here.
            }
            return;
        }
        try {
            if (!owned) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                checkProfile(mc);
                owned = true;
                started = entered = System.nanoTime();
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                require(ffd != null && "1.7.1".equals(ffd.getVersion()), "wrong loaded FFD version");
                row(SCHEMA, RUN);
                mc.gameSettings.pauseOnLostFocus = false;
                mc.gameSettings.renderDistanceChunks = 3;
                mc.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT).enableCommands());
                return;
            }
            long now = System.nanoTime();
            require(now - started < TimeUnit.SECONDS.toNanos(300)
                    && now - entered < TimeUnit.SECONDS.toNanos(phase == 0 ? 110 : 26), diagnostic());
            if (mc.world == null || mc.player == null || mc.player.ticksExisted < 25) return;
            if (phase == 0) {
                if (mc.currentScreen != null || mc.getConnection() == null) return;
                watchConnection(mc);
                server(mc, () -> { seed(serverPlayer(mc)); return null; });
                advance(1);
            } else if (phase == 1) {
                if (!standing(mc) || !CHAMBER.present(mc.world) || !GENERATOR.present(mc.world)) return;
                // Request only the initial normal chunk-tracking update; all subsequent packets are production-driven.
                server(mc, () -> {
                    WorldServer world = serverPlayer(mc).getServerWorld();
                    for (Machine m : MACHINES) world.notifyBlockUpdate(m.pos, world.getBlockState(m.pos), world.getBlockState(m.pos), 2);
                    return null;
                });
                advance(2);
            } else if (phase == 2) {
                if (mc.currentScreen != null || CHAMBER.packet == null || GENERATOR.packet == null) return;
                Step step = STEPS[index];
                UUID player = mc.player.getUniqueID();
                if (step.machine == null) {
                    Reload armed = new Reload(step, player, mc.world);
                    server(mc, () -> { changePack(mc, serverPlayer(mc).getServerWorld(), armed.add); return null; });
                    reload = armed;
                    mc.player.sendChatMessage("/reload");
                    advance(5);
                } else {
                    server(mc, () -> {
                        EntityPlayerMP serverPlayer = serverPlayer(mc);
                        serverPlayer.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(step.bucket()));
                        serverPlayer.inventoryContainer.detectAndSendChanges();
                        return null;
                    });
                    advance(3);
                }
            } else if (phase == 3) {
                Step step = STEPS[index];
                ItemStack held = mc.player.getHeldItemMainhand();
                if (mc.currentScreen != null || !standing(mc) || held.getItem() != step.bucket() || held.getCount() != 1) return;
                Tank before = sample(mc.world, step.machine);
                if (!step.machine.packet.matches(before)) return;
                click = new Click(step, mc.player.getUniqueID(), before, step.machine.packet.seq);
                use(mc, step.machine);
                advance(4);
            } else if (phase == 4) {
                if (observeClick(mc, click)) next(mc);
            } else if (phase == 5 && observeReload(mc, reload)) next(mc);
        } catch (Throwable failure) {
            if (!owned) { finished = true; FMLLog.log.error("[machine intake] invalid lease", failure); }
            else beginStop(mc, failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void serverClick(PlayerInteractEvent.RightClickBlock event) {
        Click armed = click;
        if (!ENABLED || event.getWorld().isRemote || armed == null || !armed.player.equals(event.getEntityPlayer().getUniqueID())) return;
        Machine m = armed.step.machine;
        armed.count++;
        if (armed.count != 1 || !m.pos.equals(event.getPos()) || m.face != event.getFace() || event.getHand() != EnumHand.MAIN_HAND
                || event.isCanceled() || event.getUseBlock() == Event.Result.DENY || event.getItemStack().getItem() != armed.step.bucket()
                || event.getItemStack().getCount() != 1 || event.getEntityPlayer().isCreative() || !m.present(event.getWorld())) {
            armed.invalid = true;
            return;
        }
        armed.serverBefore = sample(event.getWorld(), m);
        armed.tick = event.getWorld().getTotalWorldTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void serverReload(CommandEvent event) {
        Reload armed = reload;
        if (!ENABLED || armed == null || !(event.getCommand() instanceof CommandReload) || !(event.getSender() instanceof EntityPlayerMP)) return;
        EntityPlayerMP sender = (EntityPlayerMP) event.getSender();
        if (!armed.player.equals(sender.getUniqueID())) return;
        armed.count++;
        if (armed.count != 1 || event.isCanceled() || event.getParameters().length != 0 || sender.dimension != 0) armed.invalid = true;
        armed.tick = sender.getServerWorld().getTotalWorldTime();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void clientChat(ClientChatReceivedEvent event) {
        Reload armed = reload;
        if (ENABLED && armed != null && !event.isCanceled() && event.getMessage() instanceof TextComponentTranslation
                && "commands.reload.success".equals(((TextComponentTranslation) event.getMessage()).getKey())) armed.ack++;
    }

    @SubscribeEvent public static void saved(WorldEvent.Save event) {
        IntegratedServer server = closing;
        if (ENABLED && stopArmed && server != null && event.getWorld() == server.getWorld(0)) stopSaves++;
    }

    private static void watchConnection(Minecraft mc) throws Exception {
        require(mc.getIntegratedServer() != null && mc.getConnection().getNetworkManager().isLocalChannel(),
                "expected a real stock integrated connection");
        Channel channel = mc.getConnection().getNetworkManager().channel();
        channel.eventLoop().submit(() -> channel.pipeline().addBefore("packet_handler", ID, new ChannelInboundHandlerAdapter() {
            private long serial;
            @Override public void channelRead(ChannelHandlerContext ctx, Object message) throws Exception {
                Machine target = null;
                Packet seen = null;
                if (message instanceof SPacketUpdateTileEntity) {
                    SPacketUpdateTileEntity update = (SPacketUpdateTileEntity) message;
                    for (Machine m : MACHINES) if (m.pos.equals(update.getPos())) {
                        target = m;
                        seen = new Packet(++serial, update.getNbtCompound());
                        break;
                    }
                }
                // Forward first: vanilla queues handleUpdateTileEntity before this observer's client-thread marker.
                super.channelRead(ctx, message);
                if (target != null) {
                    final Machine machine = target;
                    final Packet packet = seen;
                    mc.addScheduledTask(() -> { machine.packet = packet; });
                }
            }
        })).get(8, TimeUnit.SECONDS);
    }

    private static boolean observeClick(Minecraft mc, Click armed) throws Exception {
        Machine m = armed.step.machine;
        if (mc.currentScreen != null) {
            require(m.gui.equals(mc.currentScreen.getClass().getName()), "unexpected screen after use: " + mc.currentScreen);
            armed.gui = true;
            mc.player.closeScreen();
        }
        ByClick result = server(mc, () -> {
            require(!armed.invalid, "wrong native block click: " + m.name);
            EntityPlayerMP player = serverPlayer(mc);
            long now = player.getServerWorld().getTotalWorldTime();
            if (armed.count != 1 || now < armed.tick + 2) return null;
            require(armed.before.equals(armed.serverBefore), "pre-click client/server disagreement: " + m.name);
            return new ByClick(now, sample(player.getServerWorld(), m), key(player.getHeldItemMainhand()));
        });
        if (result == null) return false;
        Tank client = sample(mc.world, m);
        Packet packet = m.packet;
        String held = key(mc.player.getHeldItemMainhand()), request = key(new ItemStack(armed.step.bucket()));
        boolean changed = !armed.before.equals(result.tank);
        // No-change transactions open the production GUI; this also rules out skipped server activation.
        if (!result.tank.equals(client) || !packet.matches(client) || !result.held.equals(held)
                || (changed && packet.seq <= armed.seq) || (result.held.equals(request) && !armed.gui)) return false;
        row("click", armed.step.name, m.name, m.coordinates(), m.face.getName(), armed.tick, result.tick, armed.count,
                request, armed.serverBefore, result.tank, client, result.held, held, flag(armed.gui), armed.seq, packet);
        click = null;
        return true;
    }

    private static boolean observeReload(Minecraft mc, Reload armed) throws Exception {
        if (armed.ack == 0) return false;
        require(armed.ack == 1, "duplicate native /reload confirmation");
        Tank[] upstream = new Tank[MACHINES.length];
        long now = server(mc, () -> {
            require(!armed.invalid && armed.count == 1, "no matching accepted CommandReload event");
            WorldServer world = serverPlayer(mc).getServerWorld();
            long tick = world.getTotalWorldTime();
            if (tick < armed.tick + 8) return -1L;
            for (int i = 0; i < MACHINES.length; i++) upstream[i] = sample(world, MACHINES[i]);
            return tick;
        });
        if (now == -1) return false;
        Object[] fields = new Object[7 + 4 * MACHINES.length];
        fields[0] = "reload"; fields[1] = armed.step.name; fields[2] = armed.tick; fields[3] = now;
        fields[4] = armed.count; fields[5] = armed.ack; fields[6] = flag(armed.add);
        for (int i = 0; i < MACHINES.length; i++) {
            Machine m = MACHINES[i];
            Tank client = sample(mc.world, m);
            Packet packet = m.packet;
            if (!upstream[i].equals(client) || !packet.matches(client)
                    || (!armed.before[i].equals(upstream[i]) && packet.seq <= armed.seq[i])) return false;
            int field = 7 + 4 * i;
            fields[field] = upstream[i]; fields[field + 1] = client; fields[field + 2] = armed.seq[i]; fields[field + 3] = packet;
        }
        row(fields);
        reload = null;
        return true;
    }

    private static void changePack(Minecraft mc, WorldServer world, boolean add) throws IOException {
        Path profile = mc.mcDataDir.toPath().toRealPath(), saved = world.getSaveHandler().getWorldDirectory().toPath().toRealPath();
        require(saved.equals(profile.resolve("saves").resolve(WORLD)), "not the leased world: " + saved);
        Path packs = saved.resolve("datapacks"), pack = packs.resolve(PACK), parked = profile.resolve("withdrawn-" + PACK);
        Files.createDirectories(packs);
        require(packs.toRealPath().equals(packs), "unexpected datapacks path");
        if (add) {
            Files.createDirectory(pack);
            Files.createDirectories(pack.resolve(TAG).getParent());
            Files.write(pack.resolve(TAG), WATER_TAG, StandardOpenOption.CREATE_NEW);
            Files.write(pack.resolve("pack.mcmeta"), META, StandardOpenOption.CREATE_NEW);
        } else {
            require(pack.toRealPath().equals(pack) && !Files.exists(parked), "not this probe's pack");
            Files.move(pack, parked);
            require(!Files.exists(pack) && Files.isRegularFile(parked.resolve(TAG)), "world datapack was not withdrawn");
        }
    }

    private static void seed(EntityPlayerMP player) {
        WorldServer world = player.getServerWorld();
        require(!player.isCreative() && !player.isSpectator() && player.dimension == 0 && player.canUseCommand(2, "reload"),
                "expected local survival operator");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.setWorldTime(6000);
        for (int x = 4; x <= 12; x++) for (int z = 7; z <= 9; z++) {
            world.setBlockState(new BlockPos(x, 64, z), Blocks.STONE.getDefaultState(), 3);
        }
        player.connection.setPlayerLocation(8.5, 65, 8.5, -90F, 18F);
        for (Machine m : MACHINES) {
            Block block = Block.REGISTRY.getObject(m.block);
            require(block != Blocks.AIR && world.setBlockState(m.pos, block.getDefaultState(), 3) && m.present(world), "cannot place " + m.name);
        }
    }

    private static boolean standing(Minecraft mc) {
        return !mc.player.isCreative() && !mc.player.isSneaking()
                && mc.player.getDistanceSq(STAND.getX() + .5, STAND.getY(), STAND.getZ() + .5) < .04;
    }

    private static void use(Minecraft mc, Machine m) {
        Vec3d delta = new Vec3d(m.pos).addVector(.5, .6, .5).subtract(mc.player.getPositionEyes(1F));
        mc.player.rotationYaw = (float) (Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90);
        mc.player.rotationPitch = (float) -Math.toDegrees(Math.atan2(delta.y, Math.hypot(delta.x, delta.z)));
        RayTraceResult hit = mc.player.rayTrace(mc.playerController.getBlockReachDistance(), 1F);
        require(hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && m.pos.equals(hit.getBlockPos()) && m.face == hit.sideHit,
                "stock ray missed " + m.name + ": " + hit);
        require(mc.playerController.processRightClickBlock(mc.player, mc.world, m.pos, hit.sideHit, hit.hitVec,
                EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS, "client did not send native block use");
    }

    private static Tank sample(World world, Machine m) {
        require(m.present(world), "target tile missing at " + m.name + " remote=" + world.isRemote);
        IFluidHandler tank = world.getTileEntity(m.pos).getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, m.face);
        require(tank != null, "missing sided fluid capability at " + m.name);
        IFluidTankProperties[] props = tank.getTankProperties();
        require(props.length == 1, "expected exactly one live tank at " + m.name);
        FluidStack fluid = props[0].getContents();
        boolean water = FluidUtil.tryEmptyContainer(new ItemStack(Items.WATER_BUCKET), tank, 1000, null, false).isSuccess();
        return new Tank(fluid == null ? "-" : fluid.getFluid().getName(), fluid == null ? 0 : fluid.amount, water);
    }

    private static EntityPlayerMP serverPlayer(Minecraft mc) {
        EntityPlayerMP player = mc.getIntegratedServer().getPlayerList().getPlayerByUUID(mc.player.getUniqueID());
        require(player != null, "integrated player missing");
        return player;
    }

    private static <T> T server(Minecraft mc, Callable<T> work) throws Exception {
        FutureTask<T> task = new FutureTask<>(work);
        mc.getIntegratedServer().addScheduledTask(task);
        return task.get(8, TimeUnit.SECONDS);
    }

    private static void next(Minecraft mc) {
        if (++index == STEPS.length) beginStop(mc, null);
        else advance(2);
    }

    private static void beginStop(Minecraft mc, Throwable failure) {
        error = failure;
        click = null;
        reload = null;
        if (failure != null) FMLLog.log.error("[machine intake] " + diagnostic(), failure);
        closing = mc.getIntegratedServer();
        if (closing == null) { finish(mc, false); return; }
        mc.displayGuiScreen(null);
        // Stop while connected, on the actual server thread; do not close its owner channel first.
        stopRequest = closing.addScheduledTask(() -> {
            stopArmed = true;
            closing.initiateShutdown();
        });
    }

    private static void awaitStop(Minecraft mc) throws Exception {
        if (stopRequest == null || !stopRequest.isDone() || !closing.isServerStopped()) return;
        stopRequest.get();
        if (mc.world != null || mc.getIntegratedServer() != null) mc.loadWorld(null);
        if (!(mc.currentScreen instanceof GuiMainMenu)) mc.displayGuiScreen(new GuiMainMenu());
        require(mc.world == null && mc.getConnection() == null && !mc.isIntegratedServerRunning(), "client did not detach");
        row("close", stopSaves, 1, 1);
        finish(mc, stopSaves > 0);
    }

    private static void finish(Minecraft mc, boolean saved) {
        finished = true;
        Path profile = mc.mcDataDir.toPath();
        String verdict = error == null && saved ? "COMPLETE\t" + RUN : "FAIL\t" + RUN + "\t" + (error == null ? "no stop save" : error);
        try {
            Files.write(profile.resolve("machine-intake-actions.tsv"), ascii(TRACE.toString()), StandardOpenOption.CREATE_NEW);
            Files.write(profile.resolve("machine-intake-result.txt"), (verdict + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) { FMLLog.log.error("[machine intake] cannot create evidence", failure); }
        mc.shutdown();
    }

    private static void checkProfile(Minecraft mc) throws IOException {
        Path profile = mc.mcDataDir.toPath().toRealPath();
        String expected = System.getProperty("rb.machineIntake.game", "");
        require(RUN.matches("[0-9a-f]{32}") && !expected.isEmpty() && profile.equals(Paths.get(expected).toRealPath())
                && "client".equals(profile.getFileName().toString()) && "rb-active-instance".equals(profile.getParent().getFileName().toString())
                && (RUN + "\n").equals(new String(Files.readAllBytes(profile.resolve(".rb-machine-intake-fixture")), StandardCharsets.US_ASCII))
                && !Files.exists(profile.resolve("saves").resolve(WORLD)), "expected freshly leased machine-intake profile");
    }

    private static void advance(int next) { phase = next; entered = System.nanoTime(); }
    private static String diagnostic() {
        return "step=" + (index < STEPS.length ? STEPS[index] : "close") + " phase=" + phase
                + " packet(chamber)=" + CHAMBER.packet + " packet(generator)=" + GENERATOR.packet;
    }
    private static void require(boolean condition, String why) { if (!condition) throw new IllegalStateException(why); }
    private static String key(ItemStack item) { return item.getItem().getRegistryName() + "," + item.getCount(); }
    private static byte[] ascii(String value) { return value.getBytes(StandardCharsets.US_ASCII); }
    private static int flag(boolean value) { return value ? 1 : 0; }
    private static void row(Object... fields) {
        for (int i = 0; i < fields.length; i++) { if (i > 0) TRACE.append('\t'); TRACE.append(fields[i]); }
        TRACE.append('\n');
    }

    private static final class Machine {
        final String name, tile, gui;
        final ResourceLocation block;
        final BlockPos pos;
        final EnumFacing face;
        Packet packet; // Client thread, after the vanilla handler, never installed from probe-created NBT.
        Machine(String name, int x, EnumFacing face, String block, String tile, String gui) {
            this.name = name;
            this.block = new ResourceLocation("resourcefulbees", block);
            this.pos = new BlockPos(x, 65, 8);
            this.face = face;
            this.tile = "com.teamresourceful.resourcefulbees." + tile;
            this.gui = "com.teamresourceful.resourcefulbees.client." + gui;
        }
        boolean present(World world) {
            if (!block.equals(world.getBlockState(pos).getBlock().getRegistryName())) return false;
            TileEntity actual = world.getTileEntity(pos);
            return actual != null && pos.equals(actual.getPos()) && actual.getWorld() == world && tile.equals(actual.getClass().getName());
        }
        String coordinates() { return pos.getX() + "," + pos.getY() + "," + pos.getZ(); }
    }

    private static final class Step {
        final String name;
        final Machine machine;
        Step(String name, Machine machine) { this.name = name; this.machine = machine; }
        Item bucket() { return "draw".equals(name) ? Items.BUCKET : Items.WATER_BUCKET; }
        @Override public String toString() { return machine == null ? name : name + "/" + machine.name; }
    }

    private static final class Tank {
        final String fluid;
        final int amount;
        final boolean water;
        Tank(String fluid, int amount, boolean water) { this.fluid = fluid; this.amount = amount; this.water = water; }
        @Override public String toString() { return fluid + "," + amount + "," + flag(water); }
        @Override public boolean equals(Object other) {
            if (!(other instanceof Tank)) return false;
            Tank that = (Tank) other;
            return amount == that.amount && water == that.water && fluid.equals(that.fluid);
        }
        @Override public int hashCode() { return 31 * (31 * fluid.hashCode() + amount) + flag(water); }
    }

    private static final class Packet {
        final long seq;
        final String fluid, policy;
        final int amount;
        Packet(long seq, NBTTagCompound nbt) {
            this.seq = seq;
            NBTTagCompound tank = nbt.getCompoundTag("tank");
            fluid = tank.hasKey("FluidName", Constants.NBT.TAG_STRING) ? tank.getString("FluidName") : "-";
            amount = tank.getInteger("Amount");
            String state = "-";
            if (nbt.hasKey("machineHoneyIntake", Constants.NBT.TAG_LIST)) {
                state = "0";
                NBTTagList accepted = nbt.getTagList("machineHoneyIntake", Constants.NBT.TAG_STRING);
                for (int i = 0; i < accepted.tagCount(); i++) if ("water".equals(accepted.getStringTagAt(i))) state = "1";
            }
            policy = state;
        }
        boolean matches(Tank tank) {
            return amount == tank.amount && fluid.equals(tank.fluid)
                    && ("-".equals(policy) || policy.equals(Integer.toString(flag(tank.water))));
        }
        @Override public String toString() { return seq + "," + fluid + "," + amount + "," + policy; }
    }

    private static final class Click {
        final Step step;
        final UUID player;
        final Tank before;
        final long seq;
        Tank serverBefore;
        long tick;
        int count;
        boolean invalid, gui;
        Click(Step step, UUID player, Tank before, long seq) { this.step = step; this.player = player; this.before = before; this.seq = seq; }
    }

    private static final class ByClick {
        final long tick;
        final Tank tank;
        final String held;
        ByClick(long tick, Tank tank, String held) { this.tick = tick; this.tank = tank; this.held = held; }
    }

    private static final class Reload {
        final Step step;
        final UUID player;
        final boolean add;
        final Tank[] before = new Tank[MACHINES.length];
        final long[] seq = new long[MACHINES.length];
        long tick;
        int count, ack;
        boolean invalid;
        Reload(Step step, UUID player, World client) {
            this.step = step;
            this.player = player;
            add = "add".equals(step.name);
            for (int i = 0; i < MACHINES.length; i++) {
                before[i] = sample(client, MACHINES[i]);
                seq[i] = MACHINES[i].packet.seq;
            }
        }
    }
}
