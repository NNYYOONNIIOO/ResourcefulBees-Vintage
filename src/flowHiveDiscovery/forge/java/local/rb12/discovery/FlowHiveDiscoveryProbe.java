package local.rb12.discovery;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.beehouse.ApiaryOccupant;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.block.BlockBeehive;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/** The server-side assertions run inside a real Forge client, with no simulated input. */
@Mod(modid = FlowHiveDiscoveryProbe.ID, name = "Flow Hive discovery probe", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = FlowHiveDiscoveryProbe.ID, value = Side.CLIENT)
public final class FlowHiveDiscoveryProbe {
    static final String ID = "rbflowhivediscoveryprobe";
    private static final String WORLD = "FlowHiveDiscoveryProbe";
    private static final int TICKS = 24;
    private static final int READINESS_DELAY = 12;
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static final String EXPECTED = System.getProperty("rb.flowhiveDiscovery.expected");
    private static final boolean LIFECYCLE = "lifecycle".equals(EXPECTED);
    private static Path report;
    private static boolean launched, scheduled, stopping;
    private static volatile boolean done;
    private static volatile Throwable failure;

    // Written and read on the integrated server thread after the client schedules initialization.
    private static WorldServer world;
    private static BlockPos start;
    private static Trial trial;
    private static int caseIndex;

    private enum Case {
        NEARER_ROOMY_FLOW, NEARER_FFD, FLOW_ONLY_AFTER_COOLDOWN, OUT_OF_RANGE_AND_APIARY,
        ASSIGNED_EMPTY_DURING_COOLDOWN, UNASSIGNED_TIRED_EMPTY
    }

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stopping) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (failure != null) throw new AssertionError("Integrated server probe", failure);
            require(System.nanoTime() - DEADLINE < 0, "Timed out");
            if (!launched && client.currentScreen instanceof GuiMainMenu) {
                Path run = client.mcDataDir.toPath();
                report = run.resolve("flowhive-discovery-result.txt");
                require(!Files.exists(report) && !Files.exists(run.resolve("saves").resolve(WORLD))
                        && !Files.exists(run.resolve("eula.txt")), "Run is not fresh");
                ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                require(ffd != null && "1.7.1".equals(ffd.getVersion())
                        && "farmers-future-delight-9983436-dev.jar".equals(ffd.getSource().getName()), "Missing staged FFD 9983436");
                record("FFD 1.7.1 from " + ffd.getSource().getName() + "; expected=" + EXPECTED);
                launched = true;
                client.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9963505L, GameType.SURVIVAL, false, false, WorldType.FLAT));
            } else if (launched && !scheduled && client.world != null && client.player != null && client.currentScreen == null) {
                require(client.isSingleplayer(), "Not a singleplayer client");
                scheduled = true;
                client.getIntegratedServer().addScheduledTask(() -> {
                    WorldServer local = client.getIntegratedServer().getWorld(0);
                    local.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
                    local.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
                    local.setWorldTime(6000);
                    BlockPos spawn = local.getSpawnPoint();
                    // The 6- and 10-block targets are across a chunk edge, but all fixtures start loaded.
                    start = new BlockPos((spawn.getX() & ~15) + 13, 6, (spawn.getZ() & ~15) + 8);
                    world = local;
                });
            } else if (done) {
                require(!Files.exists(client.mcDataDir.toPath().resolve("eula.txt")), "Unexpected EULA");
                record("PASS: expected=" + EXPECTED);
                stopping = true;
                client.shutdown();
            }
        } catch (Throwable error) {
            stopping = true;
            FMLLog.log.error("[flow hive discovery] FAIL", error);
            try { if (report != null) record("FAIL: " + error); }
            finally { client.shutdown(); }
        }
    }

    @SubscribeEvent public static void worldTick(TickEvent.WorldTickEvent event) {
        if (event.phase != TickEvent.Phase.END || event.side != Side.SERVER || world == null
                || event.world != world || done || failure != null) return;
        try {
            if (trial == null) {
                trial = new Trial(Case.values()[caseIndex]);
            } else if (trial.observe()) {
                trial.remove();
                trial = null;
                done = ++caseIndex == (LIFECYCLE ? Case.values().length : Case.OUT_OF_RANGE_AND_APIARY.ordinal() + 1);
            }
        } catch (Throwable error) {
            failure = error;
        }
    }

    private static final class Trial {
        private final Case scenario;
        private final List<BlockPos> fixtures = new ArrayList<>();
        private final EntityBee bee;
        private TileFlowHive full, open;
        private TileApiary apiary;
        private TileEntityBeehive nativeHive;
        private BlockPos target;
        private BlockPos firstHome;
        private long enteredAt = -1, releasedAt = -1;
        private int firstStoredTicks;
        private final boolean nectar;

        Trial(Case scenario) {
            this.scenario = scenario;
            boolean baseline = "baseline".equals(EXPECTED);
            switch (scenario) {
                case NEARER_ROOMY_FLOW:
                    full = placeFlow(start.west(3));
                    for (int i = 0; i < TileFlowHive.BEE_CAPACITY; i++) {
                        EntityBee resident = newBee();
                        require(full.tryEnter(resident) && full.toggle(resident.getUniqueID()), "Could not fill Flow Hive");
                    }
                    require(!full.canEnter() && full.bees().size() == 6, "Full Flow Hive fixture has space");
                    open = placeFlow(start.east(6));
                    nativeHive = placeNative(start.east(10));
                    target = baseline ? nativeHive.getPos() : open.getPos();
                    break;
                case NEARER_FFD:
                    open = placeFlow(start.east(6));
                    nativeHive = placeNative(start.west(3));
                    target = nativeHive.getPos();
                    break;
                case FLOW_ONLY_AFTER_COOLDOWN:
                    open = placeFlow(start.east(6));
                    target = baseline ? null : open.getPos();
                    break;
                case OUT_OF_RANGE_AND_APIARY:
                    open = placeFlow(start.up(26));
                    BlockPos pos = start.east(3);
                    placeHouse(pos, ApiaryContent.apiary(ApiaryTier.ONE));
                    apiary = (TileApiary) world.getTileEntity(pos);
                    require(apiary != null && apiary.canEnter() && !apiary.tryEnter(newBee()), "Apiary native admission changed");
                    break;
                case ASSIGNED_EMPTY_DURING_COOLDOWN:
                case UNASSIGNED_TIRED_EMPTY:
                    open = placeFlow(start.east(6));
                    target = open.getPos();
                    break;
            }
            require(open.canEnter() && open.bees().isEmpty() && (nativeHive == null || nativeHive.isEmpty()), "Empty fixtures not ready");
            bee = newBee();
            bee.setLocationAndAngles(start.getX() + .5D, start.getY() + .3D, start.getZ() + .5D, 0F, 0F);
            nectar = scenario != Case.ASSIGNED_EMPTY_DURING_COOLDOWN && scenario != Case.UNASSIGNED_TIRED_EMPTY;
            bee.setHasNectar(nectar);
            if (scenario == Case.FLOW_ONLY_AFTER_COOLDOWN) bee.setCannotEnterHiveTicks(READINESS_DELAY);
            if (scenario == Case.ASSIGNED_EMPTY_DURING_COOLDOWN) {
                bee.setCannotEnterHiveTicks(200);
                bee.setHivePos(target); // This separate control checks the fixed assigned-home override.
                firstHome = target;
            } else if (scenario == Case.UNASSIGNED_TIRED_EMPTY) {
                NBTTagCompound data = bee.writeToNBT(new NBTTagCompound());
                data.setInteger("TicksSincePollination", 3601);
                bee.readFromNBT(data);
            }
            require(bee.hasNectar() == nectar && Objects.equals(firstHome, bee.getHivePos())
                    && world.spawnEntity(bee) && Objects.equals(firstHome, bee.getHivePos()), "Bad initial bee state");
        }

        boolean observe() {
            if (firstHome != null) return LIFECYCLE ? observeResidence() : traceSelection();
            require(bee.isEntityAlive() && open.bees().isEmpty() && (nativeHive == null || nativeHive.isEmpty())
                    && (full == null || !full.canEnter()) && (apiary == null || apiary.bees().isEmpty()),
                    scenario + ": bad fixture or entered before discovery was observed");
            BlockPos actual = bee.getHivePos();
            int age = bee.ticksExisted;
            if (actual == null) {
                if (age < TICKS) return false;
                require(target == null, scenario + ": no target after " + age + " ticks; expected " + target);
            } else {
                require(age > 0 && actual.equals(target), scenario + ": chose " + actual + " at age " + age + "; expected " + target);
                if (scenario == Case.FLOW_ONLY_AFTER_COOLDOWN) {
                    require(age >= READINESS_DELAY, "Locator bypassed the FFD cannot-enter cooldown");
                }
            }
            String choice = actual == null ? "none" : world.getBlockState(actual).getBlock().getRegistryName().toString();
            record(scenario + ": initially unassigned " + FFDEntities.BEE_ID + "; first target=" + choice
                    + " at " + actual + "; bee age=" + age + "; outside hive");
            if (scenario == Case.NEARER_ROOMY_FLOW || scenario == Case.UNASSIGNED_TIRED_EMPTY) {
                firstHome = actual;
                return false;
            }
            return true;
        }

        private boolean observeResidence() {
            long now = world.getTotalWorldTime();
            int expectedVolume = nectar ? 250 : 0;
            if (enteredAt < 0) {
                require(amount() == 0, "Flow Hive produced fluid before entry");
                double distance = bee.getDistanceSqToCenter(firstHome);
                if (open.bees().isEmpty()) {
                    require(bee.ticksExisted < TICKS, scenario + ": never entered selected Flow Hive " + firstHome);
                    return false;
                }
                require(bee.isDead && distance > 4.0 && storedBee().ticks() + storedBee().ticksLeft() == 300,
                        scenario + ": expected capture outside the approach radius with 300 ticks of occupation");
                enteredAt = now;
                firstStoredTicks = storedBee().ticks();
                record(scenario + ": entered at age=" + bee.ticksExisted + ", distanceSq=" + distance);
                return false;
            }
            Entity found = world.getEntityFromUuid(bee.getUniqueID());
            if (releasedAt < 0) {
                long elapsed = now - enteredAt + firstStoredTicks;
                if (elapsed < 300) {
                    require(storedBee().ticksLeft() == 300 - elapsed && amount() == 0 && found == null,
                            scenario + ": first occupancy changed before tick 300");
                    return false;
                }
                require(elapsed == 300 && open.bees().isEmpty() && found != null && found.getClass() == EntityBee.class
                                && found != bee && !found.isDead && !((EntityBee) found).hasNectar()
                                && firstHome.equals(((EntityBee) found).getHivePos()) && amount() == expectedVolume,
                        scenario + ": expected the same native bee without nectar and " + expectedVolume + " mB at tick 300");
                releasedAt = now;
                record(scenario + ": released same UUID at tick 300; retained home; fluid=" + expectedVolume);
                return false;
            }
            require(now - releasedAt <= 3 && amount() == expectedVolume, scenario + ": released bee did not reuse its home");
            if (open.bees().isEmpty()) return false;
            storedBee();
            record(scenario + ": reentered without a second delivery at release+" + (now - releasedAt));
            return true;
        }

        private ApiaryOccupant storedBee() {
            require(open.bees().size() == 1 && open.bees().get(0).id().equals(bee.getUniqueID()), scenario + ": wrong occupant");
            return open.bees().get(0);
        }

        private int amount() {
            FluidStack stack = open.tank().getTankProperties()[0].getContents();
            return stack == null ? 0 : stack.amount;
        }

        private boolean traceSelection() {
            // Diagnostic only: do not make the remaining travel/validity gap an expected regression.
            BlockPos current = bee.getHivePos();
            int age = bee.ticksExisted;
            if (bee.isEntityAlive() && firstHome.equals(current) && age < TICKS) return false;
            record("TARGET_TRACE (not asserted): bee age=" + age + "; first=" + firstHome + "; current=" + current
                    + "; alive=" + bee.isEntityAlive() + "; open hive occupants=" + open.bees().size());
            return true;
        }

        void remove() {
            bee.setDead();
            for (BlockPos pos : fixtures) require(world.setBlockToAir(pos), "Could not clear fixture " + pos);
        }

        private TileEntityBeehive placeNative(BlockPos pos) {
            require(world.isBlockLoaded(pos) && world.setBlockState(pos, FFDBlocks.BEEHIVE.getDefaultState()
                    .withProperty(BlockBeehive.FACING, EnumFacing.WEST)), "Could not place FFD hive");
            fixtures.add(pos);
            return (TileEntityBeehive) world.getTileEntity(pos);
        }

        private TileFlowHive placeFlow(BlockPos pos) {
            placeHouse(pos, FlowHiveContent.FLOW_HIVE);
            return (TileFlowHive) world.getTileEntity(pos);
        }

        private void placeHouse(BlockPos pos, BlockBeeHouse block) {
            require(world.isBlockLoaded(pos), "Fixture chunk wasn't loaded");
            world.setBlockState(pos.down(), Blocks.STONE.getDefaultState());
            IBlockState state = block.getDefaultState().withProperty(BeeHousePart.FACING, EnumFacing.WEST);
            require(world.setBlockState(pos, state), "Could not place " + block.getRegistryName());
            block.onBlockPlacedBy(world, pos, state, null, ItemStack.EMPTY);
            fixtures.add(pos);
        }
    }

    private static EntityBee newBee() {
        Entity entity = EntityList.createEntityByIDFromName(FFDEntities.BEE_ID, world);
        require(entity != null && entity.getClass() == EntityBee.class && EntityList.getKey(entity).equals(FFDEntities.BEE_ID)
                && !((EntityBee) entity).isAIDisabled() && ((EntityBee) entity).getHivePos() == null, "Not an unassigned native FFD bee");
        return (EntityBee) entity;
    }

    private static void record(String line) {
        FMLLog.log.info("[flow hive discovery] {}", line);
        try { Files.write(report, (line + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND); }
        catch (IOException ex) { throw new IllegalStateException("Could not write discovery report", ex); }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
