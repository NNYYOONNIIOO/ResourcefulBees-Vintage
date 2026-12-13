package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.smoke.retarget.BlockRetargetTrace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityLookHelper;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.client.event.sound.PlaySoundSourceEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.FMLLaunchHandler;
import xy177.farmersfuturedelight.common.block.BlockBeehive;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;
import xy177.farmersfuturedelight.common.world.FFDWorldTypes;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Real 1.12.2 client/integrated level. Force goal timing explicitly only in the boundary checks. */
@Mod(modid = "rbmanual_mode_smoke", name = "RB Manual Mode Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight")
public final class ManualModeForgeProbe {
    private static final String WORLD = "RBManualModeSmoke";
    private final boolean manual = Boolean.getBoolean("resourcefulbees.manualModeSmoke.manual");
    private final boolean beekeeperVillage = Boolean.getBoolean("resourcefulbees.manualModeSmoke.beekeeperVillage");
    private final boolean naturalBatch = Boolean.getBoolean("resourcefulbees.manualModeSmoke.naturalBatch");
    private final boolean hiveDirectPath = Boolean.getBoolean("resourcefulbees.manualModeSmoke.hiveDirectPath");
    private final boolean retargetJourney = Boolean.getBoolean("resourcefulbees.manualModeSmoke.retargetJourney");
    private final boolean retargetOnly = Boolean.getBoolean("resourcefulbees.manualModeSmoke.retargetOnly");
    private final boolean wanderSelection = Boolean.getBoolean("resourcefulbees.manualModeSmoke.wanderSelection");
    private final boolean wanderArrival = Boolean.getBoolean("resourcefulbees.manualModeSmoke.wanderArrival");
    private final boolean flightHeight = Boolean.getBoolean("resourcefulbees.manualModeSmoke.flightHeight");
    private final boolean entityFlower = Boolean.getBoolean("resourcefulbees.manualModeSmoke.entityFlower");
    private final boolean pollinationReplay = Boolean.getBoolean("resourcefulbees.manualModeSmoke.pollinationReplay");
    private final boolean pollinationStart = Boolean.getBoolean("resourcefulbees.manualModeSmoke.pollinationStart");
    private final PollinationSoundWitness.Receiver soundReceiver = Boolean.getBoolean("resourcefulbees.manualModeSmoke.pollinationSound")
            ? new PollinationSoundWitness.Receiver() : null;
    private final String entityFlowerSave = System.getProperty("resourcefulbees.manualModeSmoke.entityFlowerSave", "");
    private final Path result = Paths.get(entityFlowerSave.isEmpty() ? "manual-mode.txt" : "manual-mode-" + entityFlowerSave + ".txt");
    private final String ffdFile = System.getProperty("resourcefulbees.manualModeSmoke.ffdFile", "9983436");
    private final String ffdVersion = System.getProperty("resourcefulbees.manualModeSmoke.ffdVersion", "1.7.1");
    private final long expires = System.nanoTime() + TimeUnit.SECONDS.toNanos(naturalBatch ? 345 : retargetJourney ? 300 : flightHeight ? 260 : pollinationReplay ? 190 : 130);
    private final List<String> rows = new ArrayList<>();
    private CompletableFuture<Void> done;
    // Accessed only on the integrated server thread.
    private Fixture active;
    private EntityFlowerSaveWitness reopened;
    private boolean starting, finished;

    @Mod.EventHandler public void init(FMLInitializationEvent ignored) {
        if (Boolean.getBoolean("resourcefulbees.manualModeSmoke")) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public void onSound(PlaySoundSourceEvent event) {
        if (soundReceiver != null) soundReceiver.onSound(event);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent tick) {
        if (tick.phase != TickEvent.Phase.END || finished) return;
        Minecraft mc = Minecraft.getMinecraft();
        try {
            require(System.nanoTime() < expires, "timed out entering/running the isolated world");
            if (soundReceiver != null) soundReceiver.collect();
            if (mc.currentScreen instanceof GuiIngameMenu) mc.displayGuiScreen(null);
            if (!starting) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                require(!FMLLaunchHandler.isDeobfuscatedEnvironment(), "expected stock Forge SRG");
                require(Files.isSameFile(Paths.get("mods/resourcefulbees.jar"), Loader.instance().getIndexedModList()
                        .get("resourcefulbees").getSource().toPath()), "wrong port mod source");
                net.minecraftforge.fml.common.ModContainer ffd = Loader.instance().getIndexedModList().get("farmers_future_delight");
                check(Files.isSameFile(Paths.get("mods/farmers-future-delight-" + ffdFile + ".jar"), ffd.getSource().toPath())
                        && ffdVersion.equals(ffd.getVersion()), "Forge loaded FFD " + ffdVersion + " from pinned file " + ffdFile);
                check(BeeConfig.manualMode == manual, manual ? "Forge read true from bees.cfg" : "unseeded Forge config loaded false");
                mc.gameSettings.pauseOnLostFocus = false;
                starting = true;
                WorldType type = flightHeight ? FFDWorldTypes.EXTENDED : WorldType.FLAT;
                if ("reopen".equals(entityFlowerSave)) {
                    require(Files.isRegularFile(Paths.get("saves", WORLD, "level.dat")), "Missing writer's Anvil world");
                    reopened = new EntityFlowerSaveWitness();
                } else require(entityFlowerSave.isEmpty() || "write".equals(entityFlowerSave), "Unknown save phase");
                mc.launchIntegratedServer(WORLD, WORLD, reopened != null ? null
                        : new WorldSettings(9963505L, GameType.CREATIVE, false, false, type));
                return;
            }
            if (done == null && mc.player != null && mc.getIntegratedServer() != null) {
                require(mc.getConnection().getNetworkManager().isLocalChannel(), "not connected to integrated server");
                scheduleFixture(mc);
            } else if (done != null && done.isDone()) {
                done.get();
                finish(mc, null);
            }
        } catch (Throwable error) {
            finish(mc, error);
        }
    }

    private void scheduleFixture(Minecraft mc) {
        MinecraftServer server = mc.getIntegratedServer();
        UUID id = mc.player.getUniqueID();
        CompletableFuture<Void> completion = new CompletableFuture<>();
        done = completion;
        server.addScheduledTask(() -> {
            try {
                Fixture fixture = new Fixture(server.getPlayerList().getPlayerByUUID(id), completion);
                if ("write".equals(entityFlowerSave)) {
                    EntityFlowerSaveWitness.write(fixture.world, fixture.player, fixture.center.up(8), rows);
                    completion.complete(null);
                    return;
                }
                if (reopened != null) {
                    active = fixture;
                    return;
                }
                if (hiveDirectPath) {
                    fixture.hiveDirectPaths();
                    completion.complete(null);
                    return;
                }
                if (retargetJourney) {
                    require(!manual, "The matched long journey requires the default profile");
                    fixture.journeyWitness = new RetargetJourneyForgeWitness(fixture.world, fixture.player, rows);
                    active = fixture;
                    return;
                }
                if (beekeeperVillage) {
                    BeekeeperVillageWitness.run(fixture.world, fixture.center, rows);
                    completion.complete(null);
                    return;
                }
                if (entityFlower) {
                    EntityFlowerWitness.run(fixture.world, fixture.player, fixture.center.up(8), manual, rows);
                    completion.complete(null);
                    return;
                }
                if (wanderArrival) {
                    WanderArrivalWitness.run(fixture.world, fixture.center, rows);
                    completion.complete(null);
                    return;
                }
                if (wanderSelection) {
                    require(!manual, "default wander does not run in manual mode");
                    WanderSelectionWitness.run(fixture.world, fixture.center, rows);
                    completion.complete(null);
                    return;
                }
                if (soundReceiver != null) fixture.soundWitness = new PollinationSoundWitness(
                        fixture.world, fixture.player, fixture.center.up(8), soundReceiver);
                else if (pollinationReplay) fixture.replayWitness = new PollinationReplayWitness(fixture.world, fixture.center);
                else if (pollinationStart) fixture.startWitness = new PollinationStartWitness(fixture.world, fixture.center.up(8));
                else if (flightHeight) fixture.heightWitness = new FlightHeightWitness(fixture.world, fixture.player);
                else if (retargetOnly) fixture.startRetarget(fixture.center);
                else if (naturalBatch) fixture.startNaturalBatch();
                else {
                    fixture.runBoundaries();
                    fixture.startJourney();
                }
                active = fixture;
            } catch (Throwable error) {
                completion.completeExceptionally(error);
            }
        });
    }

    @SubscribeEvent public void onEntityJoin(EntityJoinWorldEvent event) {
        if (reopened != null && !event.getWorld().isRemote) reopened.captureJoin(event.getEntity());
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent tick) {
        if (!tick.side.isServer() || tick.phase != TickEvent.Phase.END || active == null || tick.world != active.world) return;
        Fixture fixture = active;
        try {
            if (!(fixture.journeyWitness != null ? fixture.journeyWitness.advance()
                    : naturalBatch ? fixture.advanceNaturalBatch()
                    : reopened != null ? reopened.advance(fixture.world, rows) : flightHeight ? fixture.heightWitness.observe(rows)
                    : fixture.soundWitness != null ? fixture.soundWitness.advance(rows)
                    : fixture.replayWitness != null ? fixture.replayWitness.observe(rows)
                    : fixture.startWitness != null ? fixture.startWitness.observe(rows)
                    : retargetOnly ? fixture.advanceRetarget() : fixture.advanceJourney())) return;
            active = null;
            fixture.completion.complete(null);
        } catch (Throwable error) {
            active = null;
            fixture.completion.completeExceptionally(error);
        }
    }

    private void finish(Minecraft mc, Throwable error) {
        finished = true;
        if (error != null) FMLLog.log.error("Manual-mode fixture failed", error);
        rows.add(error == null ? "PASS RB112 MANUAL MODE " + (manual ? "ON" : "DEFAULT") : "FAIL " + error);
        try { Files.write(result, rows, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW); }
        catch (Exception e) { FMLLog.log.error("Cannot write fixture result", e); }
        MinecraftForge.EVENT_BUS.unregister(this);
        mc.shutdown();
    }

    private void check(boolean condition, String statement) {
        require(condition, statement);
        rows.add(statement);
    }

    private static void require(boolean condition, String detail) { if (!condition) throw new AssertionError(detail); }

    private final class Fixture {
        private final EntityPlayerMP player;
        private final WorldServer world;
        private final BlockPos center, flower, home, newFlower, journeyHome;
        private final CompletableFuture<Void> completion;
        private final List<Entity> cleanup = new ArrayList<>();
        private EntityResourcefulBee journeyBee;
        private TileResourcefulNest journeyNest;
        private int journeyTicks;
        private boolean retargeted, collected, lastJourneyVisit;
        private BlockPos lastJourneyFlower;
        private RetargetJourneyForgeWitness journeyWitness;
        private BlockRetargetWitness early, ready;
        private FlightHeightWitness heightWitness;
        private PollinationSoundWitness soundWitness;
        private PollinationStartWitness startWitness;
        private PollinationReplayWitness replayWitness;
        private int naturalStage;
        private boolean retargetFinished;

        Fixture(EntityPlayerMP player, CompletableFuture<Void> completion) {
            require(player != null, "missing real integrated player");
            this.player = player;
            this.completion = completion;
            world = player.getServerWorld();
            BlockPos pos = world.getSpawnPoint();
            center = new BlockPos(pos.getX(), 66, pos.getZ());
            flower = center.add(2, -1, 0);
            home = center.add(5, -1, 0);
            newFlower = center.add(0, -1, 3);
            journeyHome = center.add(-4, -1, 2);
        }

        void startNaturalBatch() throws Exception {
            if (!manual) {
                // Selection stacks nine arenas vertically. Keep its verified base height and isolate the two columns horizontally.
                WanderSelectionWitness.run(world, center.west(64), rows);
                WanderArrivalWitness.run(world, center.east(64), rows);
            }
            EntityFlowerWitness.run(world, player, center.up(32), manual, rows);
            lookController();
            startWitness = new PollinationStartWitness(world, center.up(40));
        }

        boolean advanceNaturalBatch() throws Exception {
            switch (naturalStage) {
                case 0:
                    if (!startWitness.observe(rows)) return false;
                    startWitness = null;
                    replayWitness = new PollinationReplayWitness(world, center.up(50));
                    // Separate arenas let the two long-lived controlled probes share world ticks.
                    startRetarget(center.west(24).up(72));
                    break;
                case 1:
                    if (replayWitness != null && replayWitness.observe(rows)) replayWitness = null;
                    if (!retargetFinished) retargetFinished = advanceRetarget();
                    if (replayWitness != null || !retargetFinished) return false;
                    runBoundaries();
                    journeyTicks = 0;
                    startJourney();
                    break;
                case 2:
                    if (!advanceJourney()) return false;
                    rows.add("NATURAL_BATCH COMPLETE");
                    return true;
                default: throw new AssertionError("Unexpected natural bee stage " + naturalStage);
            }
            ++naturalStage;
            return false;
        }

        private void lookController() {
            EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
            require(bee != null, "missing look specimen");
            EntityLookHelper look = bee.getLookHelper();
            require(look instanceof ResourcefulBeeLookHelper && !(new EntityBee(world).getLookHelper() instanceof ResourcefulBeeLookHelper),
                    "only Resourceful Bees install the replacement look controller");
            require(bee.getEyeHeight() == 0.6F * 0.85F, "default scalable adult eye height");
            bee.setPollinating(true);
            look.setLookPosition(bee.posX, bee.posY, bee.posZ, 10F, 40F);
            look.onUpdateLook();
            require(bee.rotationPitch == 40F && look.getIsLooking(), "first active look tick retains its command");
            bee.setAnger(10);
            look.onUpdateLook();
            require(bee.rotationPitch == 40F && look.getIsLooking(), "angered bee neither turns nor consumes its look command");
            bee.setAnger(0);
            look.onUpdateLook();
            require(bee.rotationPitch == 80F && !look.getIsLooking(), "second active look tick builds on the first pitch");
            look.onUpdateLook();
            require(bee.rotationPitch == 80F, "pollinating and waiting for a look command retains pitch");
            bee.setPollinating(false);
            look.onUpdateLook();
            require(bee.rotationPitch == 0F, "inactive pollination resets pitch");
            rows.add("Resource bee 26.3-style look clock, anger pause, pitch and eye height; native FFD untouched");
        }

        void startRetarget(BlockPos base) {
            world.setWorldTime(6000);
            String mode = manual ? "manual" : "default";
            early = new BlockRetargetWitness(world, base.up(8), mode, false, this::dipperBlock);
            ready = new BlockRetargetWitness(world, base.up(16), mode, true, this::dipperBlock);
        }

        boolean advanceRetarget() {
            require(++journeyTicks < 970, "Retarget trial never reached its order point");
            boolean earlyDone = early.observe(), readyDone = ready.observe();
            if (!earlyDone || !readyDone) return false;
            Gson gson = new Gson();
            rows.add(BlockRetargetTrace.PREFIX + gson.toJson(early.trace));
            rows.add(BlockRetargetTrace.PREFIX + gson.toJson(ready.trace));
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            return true;
        }

        void runBoundaries() throws Exception {
            require(world.isBlockLoaded(center), "fixture center not loaded by integrated game");
            world.setWorldTime(6000);
            for (int x = -16; x <= 16; ++x) for (int z = -16; z <= 16; ++z) {
                world.setBlockState(center.add(x, -1, z), Blocks.STONE.getDefaultState(), 2);
            }
            try {
                world.setBlockState(flower, Blocks.COAL_BLOCK.getDefaultState(), 3);
                world.setBlockState(home, FFDBlocks.BEE_NEST.getDefaultState(), 3);
                blocks();
                entities();
                homes();
                idle();
                nativeBee();
            } finally {
                cleanup.forEach(Entity::setDead);
                cleanup.clear();
                player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            }
        }

        void startJourney() {
            world.setBlockState(newFlower, Blocks.COAL_BLOCK.getDefaultState(), 3);
            world.setBlockState(journeyHome, PortContent.nest(NestMaterial.OAK, HiveTier.ONE).getDefaultState()
                    .withProperty(BlockResourcefulNest.FACING, EnumFacing.EAST), 3);
            journeyNest = (TileResourcefulNest) world.getTileEntity(journeyHome);
            require(journeyNest != null && journeyOccupants().tagCount() == 0, "journey nest not initially empty");
            // The flat-world spawn is far below the platform. Keep the Dipper operator beside the fixture as in play.
            double spawnDistanceSq = player.getDistanceSqToCenter(center);
            player.connection.setPlayerLocation(center.getX() - 1.5D, center.getY(), center.getZ() + 1.5D, 0F, 0F);
            check(player.getDistanceSqToCenter(center) < 16, "Dipper player is next to the journey (spawn distance squared "
                    + spawnDistanceSq + ")");
            // Use the upstream long-journey positive case. An unfixed constructor cooldown
            // and entity ID can produce a legitimate timeout on the same terrain.
            journeyBee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
            require(journeyBee != null && world.getEntityByID(100001) == null, "Missing fixed journey subject or occupied ID");
            journeyBee.setEntityId(100001);
            journeyBee.setLocationAndAngles(center.getX() + 0.5D, center.getY(), center.getZ() + 0.5D, 0F, 0F);
            journeyBee.rotationYawHead = journeyBee.prevRotationYawHead = 0F;
            journeyBee.renderYawOffset = journeyBee.prevRenderYawOffset = 0F;
            // Probes can generate far more ticks than the configured calm-weather countdown.
            world.getWorldInfo().setRaining(false);
            world.getWorldInfo().setThundering(false);
            world.getWorldInfo().setCleanWeatherTime(1800);
            journeyBee = add(journeyBee, center);
            journeyBee.setPollinationCooldown(24);
            journeyBee.getRNG().setSeed(109L);
            rows.add("Dipper journey initial: seed=109, id=100001, cooldown=24, yaw=0");
            dipperBlock(journeyBee, flower);
            dipperBlock(journeyBee, journeyHome);
            EntityResourcefulBee copy = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
            NBTTagCompound nbt = new NBTTagCompound();
            journeyBee.writeEntityToNBT(nbt);
            require(copy != null, "missing bee NBT target");
            copy.readEntityFromNBT(nbt);
            check(flower.equals(copy.getFlowerPos()) && journeyHome.equals(copy.getHivePos()),
                    "Dipper block and hive addresses survive entity NBT round-trip");
        }

        // These transitions observe the registered scheduler, flight controller and world ticks.
        // Only the opening state and the actual Dipper orders are scripted.
        boolean advanceJourney() {
            ++journeyTicks;
            require(journeyTicks < 1750, "journey did not finish; retargeted=" + retargeted + ", nectar=" + collected
                    + ", bee=" + journeyBee.getPosition() + ", flower=" + journeyBee.getFlowerPos()
                    + ", home=" + journeyBee.getHivePos() + ", occupants=" + journeyOccupants().tagCount());
            boolean visiting = journeyBee.isPollinating();
            BlockPos address = journeyBee.getFlowerPos();
            if (retargeted && (visiting != lastJourneyVisit || !Objects.equals(address, lastJourneyFlower)
                    || journeyTicks % 200 == 0)) {
                rows.add("journey tick=" + journeyTicks + " visiting=" + visiting + " cooldown=" + journeyBee.pollinationCooldown()
                        + " bee=" + journeyBee.getPositionVector() + " flower=" + address + " verticalCollision=" + journeyBee.collidedVertically);
            }
            lastJourneyVisit = visiting;
            lastJourneyFlower = address;
            if (!retargeted && journeyBee.isPollinating()) {
                require(!journeyBee.hasNectar() && flower.equals(journeyBee.getFlowerPos()), "first Dipper visit not active");
                dipperBlock(journeyBee, newFlower);
                check(!journeyBee.isPollinating() && newFlower.equals(journeyBee.getFlowerPos()),
                        "world-ticked active block visit stops when the Dipper replaces its order (tick " + journeyTicks + ")");
                retargeted = true;
            }
            if (retargeted && !collected && journeyBee.hasNectar()) {
                check(newFlower.equals(journeyBee.getFlowerPos()) && journeyBee.getDistanceSqToCenter(newFlower.up()) < 4,
                        "world-ticked replacement visit earns nectar at the ordered block (tick " + journeyTicks + ")");
                collected = true;
            }
            if (!journeyBee.isDead) return false;
            NBTTagList occupants = journeyOccupants();
            NBTTagCompound occupant = occupants.getCompoundTagAt(0).getCompoundTag("EntityData");
            require(collected && journeyHome.equals(journeyBee.getHivePos()) && occupants.tagCount() == 1
                            && occupant.getBoolean("HasNectar") && journeyBee.getUniqueID().equals(occupant.getUniqueId("UUID")),
                    "world-ticked bee was removed without verified nest entry (tick " + journeyTicks + ", playerDistanceSq="
                            + journeyBee.getDistanceSq(player) + ", health=" + journeyBee.getHealth() + ", idle="
                            + journeyBee.getIdleTime() + ", collected=" + collected + ", home=" + journeyBee.getHivePos()
                            + ", occupants=" + occupants.tagCount() + ")");
            rows.add("world-ticked bee carries nectar into the Dipper-assigned RB nest (tick " + journeyTicks + ")");
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            return true;
        }

        private NBTTagList journeyOccupants() {
            return journeyNest.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        }

        private void blocks() throws Exception {
            EntityResourcefulBee bee = bee("coal_bee");
            BeePollinationGoal poll = goal(bee, BeePollinationGoal.class);
            seed(bee);
            check(poll.shouldExecute() != manual && (manual ? bee.getFlowerPos() == null : flower.equals(bee.getFlowerPos()))
                    && bee.pollinationCooldown() == 0, "unassigned block search respects toggle without a gated miss cooldown");
            if (!manual) bee.setFlowerPos(null);
            dipperBlock(bee, flower);
            seed(bee);
            check(poll.shouldExecute() && flower.equals(bee.getFlowerPos()), "real Dipper block order starts a visit");
            poll.startExecuting();
            for (int i = 0; i < 1200; ++i, bee.ticksExisted++) poll.updateTask();
            check(poll.shouldContinueExecuting(), "assigned block remains valid just before timeout");
            bee.getNavigator().clearPath();
            bee.getMoveHelper().setMoveTo(13, 61, 17, .5);
            poll.updateTask();
            bee.ticksExisted++;
            poll.updateTask();
            bee.ticksExisted++;
            check(poll.shouldContinueExecuting() == manual && (!manual || bee.getMoveHelper().getX() == 13)
                    && !bee.hasNectar(), "block timeout continues only in manual mode and stops issuing movement");
            poll.resetTask();
            check((manual ? flower.equals(bee.getFlowerPos()) : bee.getFlowerPos() == null)
                    && bee.pollinationCooldown() == 200, "normal stop cooldown; block survives manual timeout only");
            knownFlowerFallback(bee);
            if (manual) {
                dipperBlock(bee, flower);
                seed(bee);
                require(poll.shouldExecute(), "replacement block visit");
                poll.startExecuting();
                world.setBlockToAir(flower);
                boolean canContinue = poll.shouldContinueExecuting();
                poll.resetTask();
                world.setBlockState(flower, Blocks.COAL_BLOCK.getDefaultState(), 3);
                check(!canContinue && bee.getFlowerPos() == null, "breaking a manual block flower invalidates the visit and order");
            }
            bee.setDead();
        }

        private void knownFlowerFallback(EntityResourcefulBee bee) throws Exception {
            BeeKnownFlowerGoal fallback = goal(bee, BeeKnownFlowerGoal.class);
            BlockPos origin = bee.getPosition();
            bee.setFlowerPos(origin.east(2));
            setCounter(bee, "ticksWithoutNectar", 600);
            require(!fallback.shouldExecute(), "known flower becomes eligible only after 600 nectarless ticks");
            setCounter(bee, "ticksWithoutNectar", 601);
            require(fallback.shouldExecute(), "known flower is eligible at two blocks");
            bee.setFlowerPos(origin.east());
            require(!fallback.shouldExecute(), "known flower inside two blocks needs no fallback route");
            bee.setFlowerPos(origin.east(48));
            require(fallback.shouldExecute(), "both profiles register the independent known-flower fallback");
            fallback.startExecuting();
            fallback.updateTask();
            fallback.resetTask();
            check(bee.getFlowerPos() == null && bee.pollinationCooldown() >= 20 && bee.pollinationCooldown() <= 60,
                    "known-flower fallback observes the nectar clock and drops a 48-block address with its own cooldown");
        }

        private void entities() throws Exception {
            EntityResourcefulBee bee = bee("manual_mode_entity_bee");
            BeePollinationGoal poll = goal(bee, BeePollinationGoal.class);
            seed(bee);
            check(!poll.shouldExecute() && bee.pollinationCooldown() == 600,
                    "entity selector takes precedence over nearby matching block on a normal miss");
            EntityPig first = pig(center.add(4, 0, 0)), replacement = pig(center.add(8, 0, 0));
            seed(bee);
            check(poll.shouldExecute() && first.getPosition().equals(bee.getFlowerPos()), "entity flower auto-search saves the address");
            poll.startExecuting();
            poll.updateTask();
            select(bee);
            check(HoneyPotContent.DIPPER.itemInteractionForEntity(player.getHeldItemMainhand(), player, replacement, EnumHand.MAIN_HAND)
                            && replacement.getPosition().equals(bee.getFlowerPos()) && bee.isPollinating(),
                    "real Dipper retargets an active entity visit outside the search radius");
            Field elapsed = field(BeePollinationGoal.class, "elapsed");
            check(elapsed.getInt(poll) == 1, "entity reassignment leaves the active timer unchanged");
            BlockPos before = replacement.getPosition();
            position(replacement, before.south());
            bee.ticksExisted = 7;
            poll.updateTask();
            check(before.equals(bee.getFlowerPos()), "entity address not refreshed between eligible fifth ticks");
            bee.ticksExisted = 15;
            poll.updateTask();
            check(replacement.getPosition().equals(bee.getFlowerPos()), "entity address updates on eligible fifth tick");
            bee.setPosition(replacement.posX, replacement.getEntityBoundingBox().maxY + .4D, replacement.posZ);
            bee.getMoveHelper().setMoveTo(13, 61, 17, .5);
            for (int updates = 3; updates <= 600; updates++) {
                bee.ticksExisted += 2;
                poll.updateTask();
            }
            check(elapsed.getInt(poll) == 601 && field(BeePollinationGoal.class, "pollinationTicks").getInt(poll) == 0
                            && bee.getMoveHelper().getX() == 13 && !bee.hasNectar(),
                    "entity visit reaches the timeout without direct movement, dwell or nectar");
            bee.ticksExisted += 2;
            check(poll.shouldContinueExecuting() == manual, "entity timeout preserves active valid visit only in manual mode");
            if (manual) {
                world.removeEntityDangerously(replacement);
                check(!poll.shouldContinueExecuting() && poll.knownFlower() == null, "invalid entity does not pin the manual MOVE goal");
            }
            poll.resetTask();
            first.setDead();
            replacement.setDead();
            bee.setDead();
        }

        private void hiveDirectPaths() throws Exception {
            BlockPos origin = center.up(8);
            BlockPos hive = origin.east(9);
            BlockPos entrance = hive.west();
            // A roofed passage with a two-block-high plug. The real navigator can
            // advance toward the hive three cells, but cannot go around the plug.
            for (int x = -1; x <= 10; x++) for (int y = -1; y <= 2; y++) for (int z = -1; z <= 1; z++) {
                boolean wall = x == -1 || x == 10 || x == 4 || y == -1 || y == 2 || z != 0;
                world.setBlockState(origin.add(x, y, z), (wall ? Blocks.STONE : Blocks.AIR).getDefaultState(), 3);
            }
            world.setBlockState(hive, FFDBlocks.BEE_NEST.getDefaultState().withProperty(
                    BlockBeehive.FACING, EnumFacing.WEST), 3);
            require(world.getTileEntity(hive) instanceof TileEntityBeehive, "Expected the real FFD nest");
            EntityResourcefulBee bee = bee("coal_bee");
            position(bee, origin);
            bee.setHasNectar(true);
            dipperBlock(bee, hive);
            BeeReturnGoal travel = goal(bee, BeeReturnGoal.class);
            bee.ticksExisted = 2 + (bee.getEntityId() & 1);
            require(travel.shouldExecute() && hive.equals(bee.getHivePos()) && bee.getNavigator().noPath(),
                    "Expected a Dipper-assigned hive and an idle real navigator");
            Field accepted = field(BeeReturnGoal.class, "lastPath");
            travel.startExecuting();
            travel.updateTask();
            BlockPos partial = activePathEnd(bee);
            rows.add("HIVE_DIRECT_PATH sealed: end=" + partial + ", hive=" + hive + ", order=" + bee.getHivePos());
            check(partial.getX() > origin.getX() && partial.getX() < origin.getX() + 4
                            && hive.distanceSq(partial) > 4.0D,
                    "sealed corridor produces a real partial path ending short of the hive");
            check(Objects.equals(manual ? hive : null, bee.getHivePos()) && accepted.get(travel) == null
                            && travel.shouldContinueExecuting() == manual,
                    "partial route triggers the mode-specific failure without counting as a successful route");

            // Reassign the same bee with the same item after removing only the plug.
            travel.resetTask();
            world.setBlockToAir(origin.east(4));
            world.setBlockToAir(origin.east(4).up());
            dipperBlock(bee, hive);
            require(travel.shouldExecute() && bee.getNavigator().noPath(), "Reassigned hive eligible before positive path control");
            travel.startExecuting();
            travel.updateTask();
            BlockPos end = activePathEnd(bee);
            rows.add("HIVE_DIRECT_PATH open: end=" + end + ", entrance=" + entrance + ", order=" + bee.getHivePos());
            check(end.equals(entrance) && accepted.get(travel) == bee.getNavigator().getPath()
                            && hive.equals(bee.getHivePos()),
                    "open corridor reaches the same real FFD hive entrance and keeps the Dipper order");
            bee.setDead();
            rows.add("HIVE_DIRECT_PATH COMPLETE");
        }

        private BlockPos activePathEnd(EntityResourcefulBee bee) {
            require(!bee.getNavigator().noPath(), "Expected an active path from the real navigator");
            PathPoint end = bee.getNavigator().getPath().getFinalPathPoint();
            require(end != null, "Expected a nonempty path from the real navigator");
            return new BlockPos(end.x, end.y, end.z);
        }

        private void homes() throws Exception {
            EntityResourcefulBee bee = bee("coal_bee");
            final long time = world.getWorldTime();
            world.setWorldTime(18000);
            try { check(!bee.wantsToUseHive(), "night without nectar cannot initiate an early return"); }
            finally { world.setWorldTime(time); }
            bee.setHasNectar(true);
            EntityPig target = pig(center.south());
            bee.setAttackTarget(target);
            check(bee.getAttackTarget() == target && !bee.wantsToUseHive(), "current attack target blocks return in both modes");
            bee.setAttackTarget(null);
            target.setDead();
            BeeReturnGoal travel = goal(bee, BeeReturnGoal.class);
            BeeReturnGoal.LocateHive locate = goal(bee, BeeReturnGoal.LocateHive.class);
            BeeReturnGoal.EnterAssignedHive entry = goal(bee, BeeReturnGoal.EnterAssignedHive.class);
            List<EntityAIBase> hiveOrder = new ArrayList<>();
            bee.tasks.taskEntries.forEach(e -> {
                if (e.action == entry || e.action == locate || e.action == travel) {
                    require(e.priority == (e.action == entry ? 1 : 6), "wrong return goal priority");
                    hiveOrder.add(e.action);
                }
            });
            check(hiveOrder.size() == 3 && hiveOrder.indexOf(locate) < hiveOrder.indexOf(travel),
                    "separate entry, locator and travel goals in donor registration order");
            check(!travel.shouldExecute() && locate.shouldExecute() != manual && bee.getHivePos() == null,
                    "only the default locator can search, without writing an address in its eligibility check");
            if (!manual) locate.startExecuting();
            check(manual ? bee.getHivePos() == null : home.equals(bee.getHivePos()), "locator writes address only on start");
            dipperBlock(bee, home);
            check(home.equals(bee.getHivePos()) && travel.shouldExecute(), "real Dipper hive order qualifies for travel");
            bee.ticksExisted = 2 + (bee.getEntityId() & 1);
            travel.startExecuting();
            travel.updateTask();
            check(!bee.getNavigator().noPath(), "assigned hive requests a real 1.12.2 path");
            setCounter(travel, "travelTicks", 1199);
            travel.updateTask();
            check(home.equals(bee.getHivePos()) && !bee.getNavigator().noPath(), "1200th return update keeps active path");
            travel.updateTask();
            check(manual ? home.equals(bee.getHivePos()) && !bee.getNavigator().noPath() : bee.getHivePos() == null,
                    "1201st return update drops only the default order; manual keeps the active path");
            bee.getNavigator().clearPath();
            travel.updateTask();
            check(bee.getNavigator().noPath() && travel.shouldContinueExecuting() == manual, "expired manual travel sends no more paths");
            travel.resetTask();
            check(!locate.shouldExecute(), "locator remains delayed after default timeout and disabled in manual");
            dipperBlock(bee, home);
            position(bee, home.north());
            require(entry.shouldExecute(), "admission remains independent of the locator delay");
            entry.startExecuting();
            TileEntityBeehive hive = (TileEntityBeehive) world.getTileEntity(home);
            check(bee.isDead && hive.getOccupantCount() == 1, "loaded Dipper hive accepts an assigned RB bee");

            for (int i = 0; i < 3 && !hive.isFullOfBees(); ++i) hive.tryEnterHive(new EntityBee(world), false);
            EntityResourcefulBee full = bee("coal_bee");
            full.setHasNectar(true);
            dipperBlock(full, home);
            BeeReturnGoal atFull = goal(full, BeeReturnGoal.class);
            check(hive.isFullOfBees() && atFull.shouldExecute() && home.equals(full.getHivePos()),
                    "full but distant assigned hive remains the travel target");
            position(full, home.north());
            check(!goal(full, BeeReturnGoal.EnterAssignedHive.class).shouldExecute() && full.getHivePos() == null,
                    "full assigned hive at entrance clears order in both modes");
            BlockPos far = center.east(48);
            world.setBlockState(far, FFDBlocks.BEE_NEST.getDefaultState(), 3);
            full.setHivePos(far);
            position(full, center);
            full.ticksExisted = 2 + (full.getEntityId() & 1);
            require(atFull.shouldExecute(), "far hive eligible before direct drop");
            atFull.startExecuting();
            atFull.updateTask();
            check(full.getHivePos() == null, "both modes retain separate 48-block hive drop");
            // Test only the periodic loaded-address guard, not independent goal updates.
            full.setNoAI(true);
            BlockPos removed = center.south(8);
            world.setBlockState(removed, FFDBlocks.BEE_NEST.getDefaultState(), 3);
            full.setHivePos(removed);
            world.setBlockToAir(removed);
            full.ticksExisted = 20;
            full.onLivingUpdate();
            check(full.getHivePos() == null, "a removed loaded hive is cleared by the periodic guard in both modes");
            full.setDead();
        }

        private void idle() throws Exception {
            EntityResourcefulBee bee = bee("coal_bee");
            check(hasGoal(bee, BeeWanderGoal.class) == !manual && hasGoal(bee, BeeWanderWorkerGoal.class) == manual,
                    "idle goal matches disk config at construction");
            if (!manual) return;
            BeeWanderWorkerGoal worker = goal(bee, BeeWanderWorkerGoal.class);
            check(realWander(bee, worker) && bee.getHivePos() == null && bee.getFlowerPos() == null,
                    "manual unassigned idle worker sets a real 1.12.2 path on the ground-supported pass");
            bee.getNavigator().clearPath();
            dipperBlock(bee, flower);
            dipperBlock(bee, home);
            check(realWander(bee, worker) && home.equals(bee.getHivePos()) && flower.equals(bee.getFlowerPos()),
                    "manual idle worker remains eligible with flower and hive orders");
            bee.getNavigator().clearPath();
            position(bee, center.up(30));
            require(tryWorkerStart(bee, worker), "eligible in unsupported air");
            worker.updateTask();
            worker.updateTask();
            worker.updateTask();
            check(worker.shouldContinueExecuting() && bee.getNavigator().noPath(), "unsupported idle worker retains MOVE after ground fallback");
            bee.setDead();
        }

        private boolean realWander(EntityResourcefulBee bee, BeeWanderWorkerGoal worker) {
            for (long i = 0; i < 256; ++i) {
                bee.getRNG().setSeed(i);
                if (!worker.shouldExecute()) continue;
                worker.startExecuting();
                worker.updateTask();
                if (!worker.shouldContinueExecuting()) {
                    worker.resetTask();
                    if (!bee.getNavigator().noPath()) return true;
                }
            }
            return false;
        }

        private boolean tryWorkerStart(EntityResourcefulBee bee, BeeWanderWorkerGoal worker) {
            for (long i = 0; i < 128; ++i) {
                bee.getRNG().setSeed(i);
                if (worker.shouldExecute()) { worker.startExecuting(); return true; }
            }
            return false;
        }

        private void nativeBee() throws Exception {
            EntityBee bee = new EntityBee(world);
            BlockPos poppy = center.south(2);
            world.setBlockState(poppy, Blocks.RED_FLOWER.getDefaultState(), 3);
            add(bee, center);
            check(!hasGoal(bee, BeeWanderWorkerGoal.class) && !hasGoal(bee, BeePollinationGoal.class)
                    && !hasGoal(bee, BeeReturnGoal.class) && !hasGoal(bee, BeeReturnGoal.EnterAssignedHive.class),
                    "native FFD bee keeps its own goal list");
            dipperBlock(bee, poppy);
            check(poppy.equals(bee.getFlowerPos()), "native FFD Dipper flower order remains functional");
            bee.setFlowerPos(null);
            EntityAIBase poll = nativeGoal(bee, "BeePollinateGoal");
            field(EntityBee.class, "remainingCooldownBeforeLocatingNewFlower").setInt(bee, 0);
            check(poll.shouldExecute() && poppy.equals(bee.getFlowerPos()),
                    "native FFD autonomous block flower scan remains functional");
        }

        private EntityResourcefulBee bee(String id) {
            Entity entity = EntityList.createEntityByIDFromName(PortContent.id(id), world);
            require(entity instanceof EntityResourcefulBee, "unregistered local bee: " + id);
            return add((EntityResourcefulBee) entity, center);
        }

        private EntityPig pig(BlockPos pos) { return add(new EntityPig(world), pos); }

        private <E extends Entity> E add(E entity, BlockPos pos) {
            position(entity, pos);
            require(world.spawnEntity(entity), "failed to index " + entity);
            cleanup.add(entity);
            return entity;
        }

        private void select(EntityBee bee) {
            ItemStack dipper = new ItemStack(HoneyPotContent.DIPPER);
            player.setHeldItem(EnumHand.MAIN_HAND, dipper);
            require(HoneyPotContent.DIPPER.itemInteractionForEntity(dipper, player, bee, EnumHand.MAIN_HAND), "Dipper select");
        }

        private void dipperBlock(EntityBee bee, BlockPos target) {
            select(bee);
            require(HoneyPotContent.DIPPER.onItemUse(player, world, target, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, .5F, .5F)
                    == EnumActionResult.SUCCESS, "Dipper order at " + target);
        }
    }

    private static void position(Entity e, BlockPos p) { e.setPosition(p.getX() + .5, p.getY(), p.getZ() + .5); }
    private static void seed(EntityResourcefulBee bee) {
        bee.setPollinationCooldown(0);
        bee.ticksExisted = 5;
        bee.getRNG().setSeed(0);
    }
    private static boolean hasGoal(EntityLiving mob, Class<? extends EntityAIBase> type) {
        return mob.tasks.taskEntries.stream().anyMatch(e -> type.isInstance(e.action));
    }
    private static <G extends EntityAIBase> G goal(EntityLiving mob, Class<G> type) {
        return mob.tasks.taskEntries.stream().map(e -> e.action).filter(type::isInstance).map(type::cast).findFirst().get();
    }
    private static EntityAIBase nativeGoal(EntityLiving mob, String simpleName) {
        return mob.tasks.taskEntries.stream().map(e -> e.action).filter(a -> a.getClass().getSimpleName().equals(simpleName)).findFirst().get();
    }
    private static Field field(Class<?> clazz, String name) throws Exception {
        Field field = clazz.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
    private static void setCounter(Object target, String name, int value) throws Exception {
        Field field = field(target instanceof EntityResourcefulBee ? EntityResourcefulBee.class : target.getClass(), name);
        field.setInt(target, value);
    }
}
