package com.teamresourceful.resourcefulbees.smoke.naturaloffspring;

import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import io.netty.util.concurrent.Future;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.passive.EntityChicken;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.stats.StatList;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.event.world.GetCollisionBoxesEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbnaturaloffspringprobe", name = "RB Natural Offspring Release Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
public final class NaturalOffspringProbe {
    private static final String WORLD = "RBNaturalOffspringProbe";
    private static final String MARKER = ".rb-natural-offspring-release";
    private static final String RESULT = "natural-offspring-result.json";
    private static final String COAL = "coal_bee", SKELETON = "skeleton_bee", WITHER = "wither_bee";

    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
    private final Report report = new Report();
    private final boolean includeOutcomes = Boolean.getBoolean("resourcefulbees.smoke.naturalOffspringOutcomes");
    private final boolean includeJoinRejection = Boolean.getBoolean("resourcefulbees.smoke.naturalOffspringJoinRejection");
    private final boolean includeWeighted = Boolean.getBoolean("resourcefulbees.smoke.naturalOffspringWeighted");
    private final boolean includePlacement = Boolean.getBoolean("resourcefulbees.smoke.naturalOffspringPlacement");
    private final List<Scenario> scenarios = schedule();
    private volatile boolean launched, done;
    private boolean closed;
    private Trial trial;
    private BlockPos base;
    private int scenarioIndex;
    private HeartPacketProbe heartPackets;
    private WeightedFamilyProbe weightedProbe;

    private List<Scenario> schedule() {
        List<Scenario> order = new ArrayList<>();
        order.add(Scenario.NATURAL);
        if (includeOutcomes) Collections.addAll(order, Scenario.DRAGON_EQUAL, Scenario.DRAGON_ABOVE,
                Scenario.CANCEL, Scenario.NULL, Scenario.REPLACE);
        if (includeJoinRejection) order.add(Scenario.JOIN_REJECTED);
        if (includeWeighted) Collections.addAll(order, Scenario.WEIGHTED_BELOW, Scenario.WEIGHTED_EXACT,
                Scenario.WEIGHTED_ABOVE_REVERSED, Scenario.CHANCE_ABOVE_REVERSED);
        if (includePlacement) Collections.addAll(order, Scenario.OPEN_ORIGIN, Scenario.OPEN_REPLACEMENT,
                Scenario.WALL_REPLACEMENT, Scenario.CORNER_REPLACEMENT, Scenario.BLOCKED_PARENT);
        return order;
    }

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (Boolean.getBoolean("resourcefulbees.smoke.naturalOffspring")) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || closed) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (done) {
                finish(client);
            } else if (System.nanoTime() - deadline >= 0) {
                throw new IllegalStateException("Timed out waiting for a new world or breeding event");
            } else if (!launched && client.currentScreen instanceof GuiMainMenu) {
                Path data = client.mcDataDir.toPath();
                if (!Files.isRegularFile(data.resolve(MARKER))) {
                    closed = true;
                    MinecraftForge.EVENT_BUS.unregister(this);
                    return;
                }
                require(!Files.exists(data.resolve("saves").resolve(WORLD)), "Refusing to reuse an existing world");
                client.gameSettings.pauseOnLostFocus = false;
                client.gameSettings.renderDistanceChunks = 4;
                launched = true;
                client.launchIntegratedServer(WORLD, WORLD,
                        new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
            } else if (client.world != null && client.currentScreen instanceof GuiIngameMenu) {
                client.displayGuiScreen(null);
            }
        } catch (RuntimeException | LinkageError error) {
            fail(error);
            finish(client);
        }
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (!launched || done || !(event.world instanceof WorldServer) || event.world.provider.getDimension() != 0
                || event.world.playerEntities.isEmpty() || !WORLD.equals(event.world.getWorldInfo().getWorldName())) return;
        WorldServer world = (WorldServer) event.world;
        try {
            if (event.phase == TickEvent.Phase.START) {
                if (trial != null) {
                    trial.trace.worldTicks++;
                    trial.holdParents();
                }
                return;
            }
            EntityPlayerMP player = (EntityPlayerMP) world.playerEntities.get(0);
            if (trial == null) {
                inspectGenericApi(world, player);
                BlockPos pen = new BlockPos(player.getPosition().getX(), 72, player.getPosition().getZ());
                prepareWorld(world, player, pen);
                base = pen.south(9);
                if (includeJoinRejection) heartPackets = new HeartPacketProbe(player);
                trial = new Trial(world, player, base, Scenario.NATURAL, heartPackets, null);
                report.natural = trial.trace;
                return;
            }
            trial.restoreWorldRoll();
            trial.observeWeightedGoal();
            if (!trial.ready()) {
                require(trial.trace.worldTicks < 126, trial.scenario.id + " never emitted the Forge baby event");
                return;
            }
            if (trial.scenario.weighted()) weightedProbe.end();
            if (scenarioIndex == scenarios.size() - 1) {
                if (heartPackets != null) heartPackets.close();
                if (weightedProbe != null) weightedProbe.close();
                done = true;
            } else {
                trial.cleanup();
                Scenario next = scenarios.get(++scenarioIndex);
                if (next.weighted() && weightedProbe == null) {
                    weightedProbe = new WeightedFamilyProbe();
                    report.weightedRegistry = weightedProbe.observation;
                    weightedProbe.observeGeneric(bee(world, WeightedFamilyProbe.A), bee(world, WeightedFamilyProbe.B));
                }
                trial = new Trial(world, player, base, next, next == Scenario.JOIN_REJECTED ? heartPackets : null,
                        next.weighted() ? weightedProbe : null);
                if (next == Scenario.JOIN_REJECTED) report.joinRejection = trial.trace;
                else if (next.weighted()) report.weightedCases.put(next.id, trial.trace);
                else if (next.site != null) report.placementCases.put(next.id, trial.trace);
                else report.outcomes.put(next.id, trial.trace);
            }
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onBaby(BabyEntitySpawnEvent event) {
        if (done || trial == null) return;
        if (event.getParentA() == trial.first || event.getParentA() == trial.second
                || event.getParentB() == trial.first || event.getParentB() == trial.second) {
            try {
                trial.record(event);
            } catch (RuntimeException | LinkageError error) {
                fail(error);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onJoin(EntityJoinWorldEvent event) {
        if (done || trial == null || event.getWorld() != trial.world || event.getEntity() != trial.selected) return;
        if (trial.placement != null) trial.placement.join(event);
        if (trial.scenario == Scenario.JOIN_REJECTED) {
            // Do not cancel the baby event, parent joins, or XP. Reject only this exact proposed child.
            trial.trace.joinAttempts++;
            trial.trace.joinInitiallyCancelled |= event.isCanceled();
            event.setCanceled(true);
            trial.trace.joinCancelled = event.isCanceled();
        }
    }

    @SubscribeEvent
    public void onLivingUpdate(LivingUpdateEvent event) {
        if (!done && trial != null && trial.placement != null && event.getEntityLiving() == trial.selected) {
            trial.placement.firstTick(trial.selected);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onCollisionBoxes(GetCollisionBoxesEvent event) {
        if (!done && trial != null && trial.placement != null && trial.selected != null
                && event.getEntity() == trial.selected) {
            trial.placement.collisionQuery(event);
        }
    }

    private void inspectGenericApi(WorldServer world, EntityPlayerMP player) {
        EntityResourcefulBee coal = bee(world, COAL);
        EntityResourcefulBee skeleton = bee(world, SKELETON);
        EntityResourcefulBee wither = bee(world, WITHER);
        EntityResourcefulBee waiting = bee(world, SKELETON);
        EntityChicken chicken = new EntityChicken(world);
        // Deliberately invoke the shared EntityAgeable API, not the port's natural breed goal or its helper.
        observeChild(world, "coal_with_skeleton", coal, skeleton);
        observeChild(world, "skeleton_with_coal", skeleton, coal);
        observeChild(world, "coal_with_unrelated_wither", coal, wither);
        observeChild(world, "coal_with_vanilla_chicken", coal, chicken);
        observeChild(world, "coal_with_null", coal, null);

        coal.setInLove(player);
        skeleton.setInLove(player);
        wither.setInLove(player);
        chicken.setInLove(player);
        waiting.setGrowingAge(600);
        require(coal.isInLove() && skeleton.isInLove() && wither.isInLove() && chicken.isInLove() && !waiting.isInLove(),
                "Could not stage public canMateWith inputs");
        report.stockFamilyCompatible = BeeContent.families().canBreed(coal.definition().id(), skeleton.definition().id());
        report.stockFamilyUnrelated = !BeeContent.families().canBreed(coal.definition().id(), wither.definition().id());
        require(report.stockFamilyCompatible && report.stockFamilyUnrelated, "Probe requires the bundled natural families");
        EntityAnimal initiator = coal;
        report.canMateWith.put("loved_compatible", initiator.canMateWith(skeleton));
        report.canMateWith.put("loved_incompatible", initiator.canMateWith(wither));
        report.canMateWith.put("self", initiator.canMateWith(coal));
        report.canMateWith.put("loved_vanilla", initiator.canMateWith(chicken));
        report.canMateWith.put("waiting", initiator.canMateWith(waiting));
    }

    private void observeChild(WorldServer world, String label, EntityAgeable initiator, EntityAgeable mate) {
        EntityAgeable child = initiator.createChild(mate);
        boolean fresh = child == null || (child != initiator && child != mate && child.world == world
                && world.getEntityByID(child.getEntityId()) == null && child.isEntityAlive());
        report.createChild.put(label, new ChildCall(species(initiator), species(mate), species(child), fresh));
    }

    private static void prepareWorld(WorldServer world, EntityPlayerMP player, BlockPos pen) {
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);
        world.setWorldTime(6000);
        world.getGameRules().setOrCreateGameRule("doDaylightCycle", "false");
        world.getGameRules().setOrCreateGameRule("doWeatherCycle", "false");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("doMobLoot", "true");
        for (int cx = (pen.getX() - 32) >> 4; cx <= (pen.getX() + 48) >> 4; cx++) {
            for (int cz = (pen.getZ() - 32) >> 4; cz <= (pen.getZ() + 48) >> 4; cz++) {
                world.getChunkFromChunkCoords(cx, cz);
            }
        }
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(pen.getX() + 5.5, pen.getY() + 2.0, pen.getZ() - 14.5, 0F, 0F);
        OffspringPlacementProbe.openConstructorOrigin(world);
        // Same open platform and positions as the already validated natural-goal control. Both AIs run.
        for (int x = -3; x <= 11; x++) {
            for (int z = 5; z <= 13; z++) world.setBlockState(pen.add(x, 0, z), Blocks.STONE.getDefaultState(), 2);
        }
    }

    private enum Scenario {
        NATURAL("natural_wither", false, 0F),
        DRAGON_EQUAL("dragon_equal", true, 0.25F),
        // Random.nextFloat's grid spacing is 2^-24, not Math.ulp(0.25F).
        DRAGON_ABOVE("dragon_above", true, 0.25F + 0x1p-24F),
        CANCEL("cancel", false, 0.5F),
        NULL("null_child", false, 0.5F),
        REPLACE("replace_child", false, 0.5F),
        JOIN_REJECTED("join_rejected", false, 0.5F),
        WEIGHTED_BELOW("weighted_below", false, 0.25F, Math.nextDown(0.25D), false),
        WEIGHTED_EXACT("weighted_exact_chance_equal", false, 0.5F, 0.25D, false),
        WEIGHTED_ABOVE_REVERSED("weighted_above_reversed", false, 0.25F, Math.nextUp(0.25D), true),
        CHANCE_ABOVE_REVERSED("chance_just_above_reversed", false, Math.nextUp(0.5F), 0.25D, true),
        OPEN_ORIGIN("open_origin", OffspringPlacementProbe.Site.OPEN_ORIGIN),
        OPEN_REPLACEMENT("open_replacement", OffspringPlacementProbe.Site.OPEN_REPLACEMENT),
        WALL_REPLACEMENT("wall_replacement", OffspringPlacementProbe.Site.WALL_REPLACEMENT),
        CORNER_REPLACEMENT("corner_replacement", OffspringPlacementProbe.Site.CORNER_REPLACEMENT),
        BLOCKED_PARENT("blocked_parent", OffspringPlacementProbe.Site.BLOCKED_PARENT);

        final String id;
        final boolean dragonParents, reversed;
        final float worldRoll;
        final double weightedRoll;
        final OffspringPlacementProbe.Site site;

        Scenario(String id, boolean dragonParents, float worldRoll) {
            this(id, dragonParents, worldRoll, Double.NaN, false);
        }

        Scenario(String id, boolean dragonParents, float worldRoll, double weightedRoll, boolean reversed) {
            this(id, dragonParents, worldRoll, weightedRoll, reversed, null);
        }

        Scenario(String id, OffspringPlacementProbe.Site site) {
            this(id, false, 0.5F, Double.NaN, false, site);
        }

        Scenario(String id, boolean dragonParents, float worldRoll, double weightedRoll, boolean reversed,
                 OffspringPlacementProbe.Site site) {
            this.id = id;
            this.site = site;
            this.dragonParents = dragonParents;
            this.worldRoll = worldRoll;
            this.weightedRoll = weightedRoll;
            this.reversed = reversed;
        }

        boolean weighted() { return !Double.isNaN(weightedRoll); }
    }

    private static final class Trial {
        final WorldServer world;
        final EntityPlayerMP player;
        final EntityResourcefulBee first, second;
        final AxisAlignedBB area;
        final int animalsBred;
        final Scenario scenario;
        final Natural trace = new Natural();
        final HeartPacketProbe heartPackets;
        final WeightedFamilyProbe weightedProbe;
        final OffspringPlacementProbe placement;
        final EntityAITasks.EntityAITaskEntry weightedGoal;
        final BlockPos base;
        final Future<?> fedFence;
        EntityAgeable original, selected;
        WorldRollTape tape;
        List<EntityXPOrb> xp;
        HeartPacketProbe.Window heartWindow;
        Future<?> birthFence;
        boolean snapshotted;

        Trial(WorldServer world, EntityPlayerMP player, BlockPos base, Scenario scenario, HeartPacketProbe heartPackets,
              WeightedFamilyProbe weightedProbe) {
            this.world = world;
            this.player = player;
            this.base = scenario.site == null ? base : OffspringPlacementProbe.PARENT.down();
            this.scenario = scenario;
            this.heartPackets = heartPackets;
            this.weightedProbe = weightedProbe;
            area = new AxisAlignedBB(this.base).grow(12.0);
            placement = scenario.site == null ? null : new OffspringPlacementProbe(scenario.site, world);
            if (placement != null) {
                trace.placement = placement.observation;
                first = spawn(world, this.base, COAL, 0.5, 0.5, 602L);
                player.connection.setPlayerLocation(8.5D, 13D, -6.5D, 0F, 0F);
                second = spawn(world, this.base, SKELETON, -2.0, 0.5, 1122L);
                second.tasks.removeTask(breedingTask(second).action);
                weightedGoal = null;
                holdParents();
            } else if (scenario.weighted()) {
                String a = WeightedFamilyProbe.A, b = WeightedFamilyProbe.B;
                first = spawn(world, base, scenario.reversed ? b : a, 0.5, 0.35, 602L);
                second = spawn(world, base, scenario.reversed ? a : b, 3.0, 0.35, 1122L);
                weightedGoal = breedingTask(first);
                // Only control who can initiate. The registered goal and selector decide when and what to breed.
                second.tasks.removeTask(breedingTask(second).action);
                weightedProbe.begin(scenario.id, scenario.weightedRoll, first);
            } else {
                first = spawn(world, base, scenario.dragonParents ? WITHER : COAL, 0.5, 0.35, 602L);
                second = spawn(world, base, scenario.dragonParents ? "ender_bee" : SKELETON, 5.5, 0.5, 1122L);
                weightedGoal = null;
            }
            trace.initialDistanceSq = first.getDistanceSq(second);
            require(trace.initialDistanceSq > 0.0 && trace.initialDistanceSq < 64.0
                            && ((trace.initialDistanceSq < 9.0) == (scenario.weighted() || placement != null)), "Bad natural pair geometry");
            require(!first.isAIDisabled() && !second.isAIDisabled(), "Both natural parent AIs must run");
            require(BeeContent.families().canBreed(first.definition().id(), second.definition().id()), "Missing natural pair");
            feed(first, player, scenario.dragonParents ? new ItemStack(Items.ROTTEN_FLESH) : poppy());
            feed(second, player, scenario.dragonParents ? new ItemStack(Blocks.END_STONE) : poppy());
            trace.firstFeedBefore = feedCount(first);
            trace.secondFeedBefore = feedCount(second);
            animalsBred = player.getStatFile().readStat(StatList.ANIMALS_BRED);
            // Feeding also emits opcode 18. Drain it before opening the birth-only window.
            fedFence = heartPackets == null ? null : heartPackets.fence();
        }

        void holdParents() {
            if (weightedGoal == null && placement == null) return;
            if (placement != null) {
                first.setPosition(OffspringPlacementProbe.X, OffspringPlacementProbe.Y, OffspringPlacementProbe.Z);
                second.setPosition(OffspringPlacementProbe.X - 2.5D, OffspringPlacementProbe.Y, OffspringPlacementProbe.Z);
            } else {
                first.setPosition(base.getX() + 0.5D, base.getY() + 1.08D, base.getZ() + 0.35D);
                second.setPosition(base.getX() + 3.0D, base.getY() + 1.08D, base.getZ() + 0.35D);
            }
            first.setVelocity(0D, 0D, 0D);
            second.setVelocity(0D, 0D, 0D);
        }

        void observeWeightedGoal() {
            if (weightedGoal != null && weightedGoal.using && trace.weightedFirstActiveTick == 0) {
                trace.weightedFirstActiveTick = trace.worldTicks;
            }
        }

        void record(BabyEntitySpawnEvent event) {
            trace.callbackTicks.add(trace.worldTicks);
            trace.callbacks++;
            boolean firstCallback = trace.callbacks == 1;
            boolean pair = (event.getParentA() == first && event.getParentB() == second)
                    || (event.getParentA() == second && event.getParentB() == first);
            require(pair && event.getCausedByPlayer() == player && !event.isCanceled(), "Unexpected parents, cause or early cancellation");
            if (firstCallback) {
                if (weightedProbe != null) trace.weightDrawsBeforeCallback = weightedProbe.drawsInCase();
                trace.parentsMatched = pair;
                trace.initiator = species(event.getParentA());
                trace.partner = species(event.getParentB());
                trace.callbackDistanceSq = event.getParentA().getDistanceSq(event.getParentB());
                trace.playerCause = event.getCausedByPlayer() == player;
                original = event.getChild();
                trace.proposed = species(original);
                if (original instanceof EntityResourcefulBee) {
                    trace.expectedChildAge = ((EntityResourcefulBee) original).definition().childGrowthDelay();
                }
            }
            if (scenario == Scenario.CANCEL) event.setCanceled(true);
            if (scenario == Scenario.NULL) event.setChild(null);
            if (scenario == Scenario.REPLACE) event.setChild(new EntityChicken(world));
            if (firstCallback) {
                trace.cancelled = event.isCanceled();
                selected = event.getChild();
                if (placement != null) {
                    if (placement.replacesChild()) {
                        selected = bee(world, WITHER);
                        event.setChild(selected);
                    }
                    placement.propose(world, event.getParentA(), original, selected);
                }
                trace.selected = species(selected);
                if (heartPackets != null) {
                    require(fedFence.isSuccess(), "Feeding packets were not drained before the birth callback");
                    trace.bothParentsTracked = world.getEntityTracker().getTrackingPlayers(first).contains(player)
                            && world.getEntityTracker().getTrackingPlayers(second).contains(player);
                    require(trace.bothParentsTracked, "Probe player was not tracking both parents at the baby callback");
                    heartWindow = heartPackets.watch(event.getParentA().getEntityId(), event.getParentB().getEntityId());
                }
            }
            if (scenario != Scenario.NATURAL && tape == null) {
                tape = WorldRollTape.install(world, scenario.worldRoll, trace.worldDraws);
                trace.rollScopes++;
            }
        }

        void restoreWorldRoll() {
            if (tape != null) {
                tape.restore(world);
                tape = null;
                trace.rollRestores++;
            }
        }

        boolean ready() {
            if (trace.callbacks == 0 || placement != null && trace.placement.firstTick == null) return false;
            // With a null replacement, observe a further decision/update after the first event.
            if (scenario == Scenario.NULL && trace.worldTicks < trace.callbackTicks.get(0) + 4) return false;
            if (!snapshotted) {
                snapshot();
                snapshotted = true;
                if (heartWindow == null) return true;
                birthFence = heartPackets.fence();
            }
            require(birthFence != null && trace.worldTicks - trace.callbackTicks.get(0) <= 12,
                    "Timed out draining birth packets on the local connection");
            if (!birthFence.isDone()) return false;
            require(birthFence.isSuccess(), "Birth packet fence failed");
            trace.initiatorHearts = heartWindow.initiatorHearts;
            trace.partnerHearts = heartWindow.partnerHearts;
            heartPackets.end(heartWindow);
            trace.birthPacketsDrained = true;
            return true;
        }

        void snapshot() {
            if (scenario == Scenario.CORNER_REPLACEMENT) {
                // A native FFD bee is outside both resource bee flight and the scoped birth move.
                placement.verifyUnscopedMove(new EntityBee(world));
            }
            trace.proposedSpawned = present(original);
            trace.spawned = present(selected);
            if (selected != null) {
                trace.childAge = selected.getGrowingAge();
                trace.child = selected.isChild();
                trace.persistent = selected.writeToNBT(new NBTTagCompound()).getBoolean("PersistenceRequired");
            }
            trace.firstAge = first.getGrowingAge();
            trace.secondAge = second.getGrowingAge();
            trace.expectedFirstCooldown = first.definition().breedDelay();
            trace.expectedSecondCooldown = second.definition().breedDelay();
            trace.firstInLove = first.isInLove();
            trace.secondInLove = second.isInLove();
            trace.firstFeedCount = feedCount(first);
            trace.secondFeedCount = feedCount(second);
            trace.statDelta = player.getStatFile().readStat(StatList.ANIMALS_BRED) - animalsBred;
            xp = world.getEntitiesWithinAABB(EntityXPOrb.class, area, orb -> !orb.isDead);
            trace.xpOrbs = xp.size();
            trace.xpValue = xp.stream().mapToInt(EntityXPOrb::getXpValue).sum();
            trace.newAgeables = world.getEntitiesWithinAABB(EntityAgeable.class, area,
                    mob -> mob != first && mob != second && mob.isEntityAlive()).size();
        }

        boolean present(EntityAgeable entity) {
            return entity != null && world.getEntityByID(entity.getEntityId()) == entity && entity.isEntityAlive();
        }

        void cleanup() {
            first.setDead();
            second.setDead();
            if (present(selected)) selected.setDead();
            xp.forEach(Entity::setDead);
            if (placement != null) placement.clearObstacles(world);
        }
    }

    private static EntityAITasks.EntityAITaskEntry breedingTask(EntityResourcefulBee bee) {
        EntityAITasks.EntityAITaskEntry found = null;
        for (EntityAITasks.EntityAITaskEntry task : bee.tasks.taskEntries) {
            if (!task.action.getClass().getSimpleName().equals("BeeBreedGoal")) continue;
            require(found == null, "Duplicate breeding tasks for " + species(bee));
            found = task;
        }
        require(found != null, "Missing real breeding task for " + species(bee));
        return found;
    }

    private static EntityResourcefulBee bee(WorldServer world, String id) {
        Entity entity = EntityList.createEntityByIDFromName(PortContent.id(id), world);
        require(entity instanceof EntityResourcefulBee, "Missing bundled registered species " + id);
        return (EntityResourcefulBee) entity;
    }

    private static EntityResourcefulBee spawn(WorldServer world, BlockPos base, String id, double x, double z, long seed) {
        EntityResourcefulBee bee = bee(world, id);
        bee.getRNG().setSeed(seed);
        bee.setLocationAndAngles(base.getX() + x, base.getY() + 1.08, base.getZ() + z, 0F, 0F);
        require(world.spawnEntity(bee), "Failed to spawn stock bee " + id);
        return bee;
    }

    private static ItemStack poppy() { return new ItemStack(Blocks.RED_FLOWER, 1, 0); }

    private static int feedCount(EntityResourcefulBee bee) {
        return bee.writeToNBT(new NBTTagCompound()).getInteger("FeedCount");
    }

    private static void feed(EntityResourcefulBee bee, EntityPlayerMP player, ItemStack food) {
        ItemStack original = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, food);
            require(bee.isBreedingItem(food) && !bee.isInLove(), "Bad stock feed or initial love state for " + species(bee));
            int amount = bee.definition().feedAmount();
            for (int i = 1; i <= amount; i++) {
                require(bee.processInteract(player, EnumHand.MAIN_HAND) && bee.isInLove() == (i == amount),
                        "Real feeding failed at " + i + " of " + amount + " for " + species(bee));
            }
            require(bee.getLoveCause() == player, "Feeding failed to attribute love to the real player");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, original);
        }
    }

    private static String species(Entity entity) {
        return entity == null ? null : Objects.toString(EntityList.getKey(entity), "unregistered");
    }

    private static void require(boolean valid, String detail) {
        if (!valid) throw new IllegalStateException(detail);
    }

    private void fail(Throwable error) {
        if (trial != null) {
            try {
                trial.restoreWorldRoll();
            } catch (RuntimeException | LinkageError restoreFailure) {
                error.addSuppressed(restoreFailure);
            }
        }
        if (heartPackets != null) heartPackets.close();
        if (weightedProbe != null) {
            try {
                weightedProbe.close();
            } catch (RuntimeException | LinkageError restoreFailure) {
                error.addSuppressed(restoreFailure);
            }
        }
        FMLLog.log.error("[natural offspring] harness error", error);
        report.error = error.toString();
        done = true;
    }

    private void finish(Minecraft client) {
        closed = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        if (!Files.isRegularFile(client.mcDataDir.toPath().resolve(MARKER))) return;
        try {
            String json = new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(report);
            Files.write(client.mcDataDir.toPath().resolve(RESULT), (json + "\n").getBytes(StandardCharsets.UTF_8));
        } catch (IOException error) {
            FMLLog.log.error("[natural offspring] could not write result", error);
        }
        client.shutdown();
    }

    private static final class Report {
        String error;
        boolean stockFamilyCompatible, stockFamilyUnrelated;
        final Map<String, ChildCall> createChild = new LinkedHashMap<>();
        final Map<String, Boolean> canMateWith = new LinkedHashMap<>();
        Natural natural, joinRejection;
        final Map<String, Natural> outcomes = new LinkedHashMap<>();
        final Map<String, Natural> weightedCases = new LinkedHashMap<>();
        final Map<String, Natural> placementCases = new LinkedHashMap<>();
        WeightedFamilyProbe.Observation weightedRegistry;
    }

    private static final class ChildCall {
        final String initiator, mate, result;
        final boolean freshIfPresent;

        ChildCall(String initiator, String mate, String result, boolean freshIfPresent) {
            this.initiator = initiator;
            this.mate = mate;
            this.result = result;
            this.freshIfPresent = freshIfPresent;
        }
    }

    private static final class Natural {
        int worldTicks, callbacks, firstAge, secondAge, expectedFirstCooldown, expectedSecondCooldown;
        int firstFeedBefore, secondFeedBefore, firstFeedCount, secondFeedCount, statDelta, xpOrbs, xpValue, newAgeables;
        int rollScopes, rollRestores, joinAttempts, weightedFirstActiveTick, weightDrawsBeforeCallback;
        Integer initiatorHearts, partnerHearts;
        boolean bothParentsTracked, birthPacketsDrained, joinInitiallyCancelled, joinCancelled;
        final List<Integer> callbackTicks = new ArrayList<>();
        final List<Double> worldDraws = new ArrayList<>();
        Integer childAge, expectedChildAge;
        OffspringPlacementProbe.Observation placement;
        double initialDistanceSq, callbackDistanceSq;
        String initiator, partner, proposed, selected;
        boolean parentsMatched, playerCause, cancelled, proposedSpawned, spawned, child, persistent, firstInLove, secondInLove;
    }
}
