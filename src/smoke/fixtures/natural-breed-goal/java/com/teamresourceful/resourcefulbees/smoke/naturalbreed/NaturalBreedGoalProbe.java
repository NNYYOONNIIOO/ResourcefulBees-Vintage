package com.teamresourceful.resourcefulbees.smoke.naturalbreed;

import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.potion.PotionEffect;
import net.minecraft.stats.StatList;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.BabyEntitySpawnEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

@Mod(modid = "rbnaturalbreedprobe", name = "RB Natural Breeding Goal Release Probe", version = "1",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight", clientSideOnly = true)
public final class NaturalBreedGoalProbe {
    private static final String WORLD = "RBNaturalBreedGoalProbe";
    private static final String MARKER = ".rb-natural-breed-release";
    private static final String RESULT = "natural-breed-goal-result.json";
    private static final String PREFIX = "[natural breed goal] ";
    private static final double BREED_RADIUS_SQ = 9.0;
    private static final double SEARCH_RADIUS_SQ = 64.0;
    private static final int BLOCK_TICKS = 72;
    private static final int CONTROL_LIMIT = 126;
    private static final int EARLIEST_BIRTH_SPAN = 59;
    private static final int VISIBLE_TICKS = 12;

    private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(150);
    private final Report report = new Report();
    private final boolean includeVisibility = Boolean.getBoolean("resourcefulbees.smoke.naturalBreedVisibility");
    private final boolean includeCourtship = Boolean.getBoolean("resourcefulbees.smoke.naturalBreedCourtship");
    private volatile boolean launched;
    private volatile boolean done;
    private boolean closed;
    private Trial trial;
    private VisibilityTrial visibility;
    private CourtshipTimingChecks courtship;
    private BlockPos pen;
    private int phase;

    @Mod.EventHandler public void init(FMLInitializationEvent event) {
        if (Boolean.getBoolean("resourcefulbees.smoke.naturalBreedGoal")) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || closed) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (done) {
                finish(client);
            } else if (System.nanoTime() - deadline >= 0) {
                throw new IllegalStateException("Timed out waiting for the integrated world or natural AI");
            } else if (!launched && client.currentScreen instanceof GuiMainMenu) {
                java.nio.file.Path data = client.mcDataDir.toPath();
                require(Files.isRegularFile(data.resolve(MARKER)) && !Files.exists(data.resolve("saves").resolve(WORLD)),
                        "Refusing to launch without the scratch marker and a new world");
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
            if (courtship != null) {
                if (courtship.tick(world, pen.south(9), event.phase)) conclude();
                return;
            }
            if (phase == 2) {
                tickVisibility(event.phase, world);
                return;
            }
            if (event.phase == TickEvent.Phase.START) {
                if (trial != null) trial.beforeTick();
                return;
            }
            if (pen == null) {
                EntityPlayerMP player = (EntityPlayerMP) world.playerEntities.get(0);
                pen = new BlockPos(player.getPosition().getX(), 72, player.getPosition().getZ());
                prepareWorld(world, player, pen);
            }
            if (trial == null) {
                trial = new Trial(world, (EntityPlayerMP) world.playerEntities.get(0), pen, phase == 0);
                report.cases.add(trial.trace);
            } else if (trial.afterTick()) {
                trial.close();
                trial = null;
                if (++phase == 2 && !includeVisibility) conclude();
            }
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
    }

    private void tickVisibility(TickEvent.Phase tickPhase, WorldServer world) {
        if (tickPhase == TickEvent.Phase.START) {
            if (visibility != null) visibility.beforeTick();
        } else if (visibility == null) {
            visibility = new VisibilityTrial(world, (EntityPlayerMP) world.playerEntities.get(0), pen.east(15));
            report.visibility = visibility.trace;
        } else if (visibility.afterTick()) {
            visibility.coal.setDead();
            visibility.skeleton.setDead();
            conclude();
        }
    }

    private void conclude() {
        if (includeCourtship && courtship == null) {
            courtship = new CourtshipTimingChecks();
            report.courtship = courtship.results;
            return;
        }
        report.pass = report.cases.stream().allMatch(c -> c.failures.isEmpty())
                && (!includeVisibility || (report.visibility != null && report.visibility.failures.isEmpty()))
                && (!includeCourtship || courtship.passed());
        done = true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onBaby(BabyEntitySpawnEvent event) {
        if (done) return;
        if (courtship != null) {
            courtship.onBaby(event);
        } else if (trial != null && (event.getParentA() == trial.coal || event.getParentA() == trial.skeleton
                || event.getParentB() == trial.coal || event.getParentB() == trial.skeleton
                || (trial.decoy != null && (event.getParentA() == trial.decoy || event.getParentB() == trial.decoy)))) {
            trial.recordBirth(event);
        } else if (visibility != null && (event.getParentA() == visibility.coal || event.getParentA() == visibility.skeleton
                || event.getParentB() == visibility.coal || event.getParentB() == visibility.skeleton)) {
            visibility.trace.birthAttempts++;
        }
    }

    private void fail(Throwable error) {
        FMLLog.log.error(PREFIX + "harness error", error);
        report.error = error.toString();
        report.pass = false;
        done = true;
    }

    private void finish(Minecraft client) {
        closed = true;
        MinecraftForge.EVENT_BUS.unregister(this);
        if (Files.isRegularFile(client.mcDataDir.toPath().resolve(MARKER))) {
            try {
                String json = new GsonBuilder().setPrettyPrinting().create().toJson(report);
                Files.write(client.mcDataDir.toPath().resolve(RESULT), (json + "\n").getBytes(StandardCharsets.UTF_8));
            } catch (IOException error) {
                FMLLog.log.error(PREFIX + "could not write evidence", error);
            }
        }
        client.shutdown();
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
        // Far enough from both pens to avoid temptation and XP pickup; close enough to keep ticking.
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation(pen.getX() + 5.5, pen.getY() + 2.0, pen.getZ() - 14.5, 0F, 0F);
        for (int x = -1; x <= 3; x++) {
            for (int z = -1; z <= 2; z++) {
                world.setBlockState(pen.add(x, 0, z), Blocks.STONE.getDefaultState(), 2);
                world.setBlockState(pen.add(x, 2, z), Blocks.GLOWSTONE.getDefaultState(), 2);
                // Coal and Wither share the x=0 cell, separated from Skeleton by one wall.
                // Vanilla 26.3 partner search ignores LOS; this enclosure fixes the distance ordering without stopping flight AI.
                if (x == -1 || x == 1 || x == 3 || z == -1 || z == 2) {
                    world.setBlockState(pen.add(x, 1, z), Blocks.STONE.getDefaultState(), 2);
                }
            }
        }
        for (int x = -3; x <= 11; x++) {
            for (int z = 5; z <= 13; z++) world.setBlockState(pen.add(x, 0, z), Blocks.STONE.getDefaultState(), 2);
        }
    }

    private static final class Trial {
        final WorldServer world;
        final EntityPlayerMP player;
        final EntityResourcefulBee coal, skeleton, decoy;
        final EntityAITasks.EntityAITaskEntry coalTask, skeletonTask;
        final AxisAlignedBB area;
        final Trace trace;
        final int statBefore;
        final int subjectStartTick;
        EntityAgeable proposedChild;
        int coalActiveRun, skeletonActiveRun;
        boolean wasDecoyNearest;

        Trial(WorldServer world, EntityPlayerMP player, BlockPos pen, boolean discriminator) {
            this.world = world;
            this.player = player;
            this.trace = new Trace(discriminator ? "nearer-incompatible-rb" : "unmasked-open-pair");
            BlockPos base = discriminator ? pen : pen.south(9);
            area = new AxisAlignedBB(base).grow(12.0);
            coal = spawn(world, base, "coal_bee", 0.5, discriminator ? 0.5 : 0.35, 602L);
            skeleton = spawn(world, base, "skeleton_bee", discriminator ? 2.5 : 5.5, 0.5, 1122L);
            decoy = discriminator ? spawn(world, base, "wither_bee", 0.5, 1.5, 32653L) : null;
            coalTask = breedingTask(coal);
            skeletonTask = breedingTask(skeleton);
            if (discriminator) {
                // Remove only the two alternative initiators' breeding tasks. No predicates, paths, positions,
                // ticking, other goals or alive/in-love state are replaced during the observation window.
                skeleton.tasks.removeTask(skeletonTask.action);
                decoy.tasks.removeTask(breedingTask(decoy).action);
                trace.maskedBreedingGoals = 2;
                require(!skeleton.isAIDisabled() && !decoy.isAIDisabled() && !coal.isAIDisabled(), "Probe disabled entity AI");
                require(!BeeContent.families().canBreed(coal.definition().id(), decoy.definition().id()), "Wither is not a decoy for Coal");
            }
            require(BeeContent.families().canBreed(coal.definition().id(), skeleton.definition().id()), "Missing stock Coal/Skeleton family");
            feed(coal, player, new ItemStack(Blocks.RED_FLOWER, 1, 0));
            feed(skeleton, player, new ItemStack(Blocks.RED_FLOWER, 1, 0));
            if (decoy != null) feed(decoy, player, new ItemStack(Items.ROTTEN_FLESH));
            statBefore = player.getStatFile().readStat(StatList.ANIMALS_BRED);
            subjectStartTick = coal.ticksExisted;
            trace.initial = sample();
            if (trace.initial.mateSq < BREED_RADIUS_SQ) trace.firstWithinThreeTick = 0;
            require(decoy == null ? trace.initial.mateSq > BREED_RADIUS_SQ && trace.initial.mateSq < SEARCH_RADIUS_SQ
                    : trace.initial.mateSq < BREED_RADIUS_SQ && decoyNearest(), "Invalid breeding fixture geometry at tick zero");
            FMLLog.log.info(PREFIX + "{}: mate distance^2={}, decoy distance^2={}, masked breed goals={}",
                    trace.id, trace.initial.mateSq, trace.initial.decoySq, trace.maskedBreedingGoals);
        }

        void beforeTick() {
            trace.worldTicks++;
            wasDecoyNearest = decoy != null && decoyNearest();
            if (wasDecoyNearest) trace.qualifiedBeforeTick++;
        }

        boolean afterTick() {
            Sample now = sample();
            trace.last = now;
            if (trace.firstWithinThreeTick == null && now.mateSq < BREED_RADIUS_SQ) trace.firstWithinThreeTick = trace.worldTicks;
            trace.subjectTicks = coal.ticksExisted - subjectStartTick;
            if (coalTask.using) {
                trace.coalActiveWorldTicks++;
                if (++coalActiveRun == 1 && wasDecoyNearest) trace.incorrectCoalStarts++;
            } else coalActiveRun = 0;
            if (skeletonTask.using) {
                trace.skeletonActiveWorldTicks++;
                skeletonActiveRun++;
            } else skeletonActiveRun = 0;
            if (now.pathEnd != null) trace.activePathSamples++;
            if (trace.firstActive == null && (coalTask.using || skeletonTask.using)) trace.firstActive = now;
            if (trace.worldTicks == 20 || trace.worldTicks == 59 || trace.worldTicks == 60 || trace.worldTicks == 72) {
                trace.checkpoints.add(now);
            }
            if (proposedChild != null && trace.firstBirth != null && trace.firstBirth.tick == trace.worldTicks) snapshotOutcome();
            if (decoy != null && trace.worldTicks == BLOCK_TICKS) {
                check(trace.coalActiveWorldTicks == 0 && trace.birthAttempts == 0, "Coal pursued/bred with Skeleton despite the nearer in-love Wither");
                int requiredWindow = trace.firstBirth == null ? BLOCK_TICKS : trace.firstBirth.tick;
                check(trace.qualifiedBeforeTick >= requiredWindow && (trace.firstBirth != null || decoyNearest()),
                        "Decoy/valid pair did not stay eligible and strictly ordered until birth or the end of the window");
                check(player.getStatFile().readStat(StatList.ANIMALS_BRED) == statBefore && xp().isEmpty(),
                        "No-birth window awarded an animal-breeding stat or XP");
            } else if (decoy != null || (trace.firstBirth == null && trace.worldTicks < CONTROL_LIMIT)) {
                return false;
            } else {
                check(trace.birthAttempts == 1 && trace.firstBirth != null, "Free Coal/Skeleton failed to attempt a single natural birth");
                if (trace.firstBirth != null) verifyOutcome();
                check(trace.activePathSamples > 0, "No path observed from an unmasked active breeding goal");
            }
            check(trace.subjectTicks == trace.worldTicks, "World tick count did not match actual Coal entity ticks");
            FMLLog.log.info(PREFIX + "{}: worldTicks={}, qualified={}, coalActiveTicks={}, skeletonActiveTicks={}, births={}, failures={}",
                    trace.id, trace.worldTicks, trace.qualifiedBeforeTick, trace.coalActiveWorldTicks, trace.skeletonActiveWorldTicks,
                    trace.birthAttempts, trace.failures);
            return true;
        }

        private boolean decoyNearest() {
            double mateSq = coal.getDistanceSq(skeleton);
            return coal.isEntityAlive() && skeleton.isEntityAlive() && decoy.isEntityAlive()
                    && coal.getGrowingAge() == 0 && skeleton.getGrowingAge() == 0 && decoy.getGrowingAge() == 0
                    && coal.isInLove() && skeleton.isInLove() && decoy.isInLove() && mateSq < SEARCH_RADIUS_SQ
                    && coal.getDistanceSq(decoy) < mateSq;
        }

        void recordBirth(BabyEntitySpawnEvent event) {
            if (++trace.birthAttempts != 1) return;
            Birth birth = new Birth();
            birth.tick = trace.worldTicks;
            birth.activeWorldTicks = event.getParentA() == coal ? coalActiveRun + 1 : skeletonActiveRun + 1;
            birth.initiator = species(event.getParentA());
            birth.partner = species(event.getParentB());
            birth.parentSq = event.getParentA().getDistanceSq(event.getParentB());
            birth.cancelled = event.isCanceled();
            birth.playerCause = event.getCausedByPlayer() == player;
            proposedChild = event.getChild();
            birth.child = proposedChild == null ? "none" : species(proposedChild);
            trace.firstBirth = birth;
        }

        private void snapshotOutcome() {
            Birth birth = trace.firstBirth;
            birth.spawned = world.getEntityByID(proposedChild.getEntityId()) == proposedChild;
            birth.persistent = proposedChild.writeToNBT(new NBTTagCompound()).getBoolean("PersistenceRequired");
            birth.childAge = proposedChild.getGrowingAge();
            birth.coalAge = coal.getGrowingAge();
            birth.skeletonAge = skeleton.getGrowingAge();
            birth.coalLove = coal.isInLove();
            birth.skeletonLove = skeleton.isInLove();
            birth.feedsCleared = feedCount(coal) == 0 && feedCount(skeleton) == 0;
            List<EntityXPOrb> xp = xp();
            birth.xpOrbs = xp.size();
            birth.xpValue = xp.stream().mapToInt(EntityXPOrb::getXpValue).sum();
            birth.statDelta = player.getStatFile().readStat(StatList.ANIMALS_BRED) - statBefore;
        }

        private void verifyOutcome() {
            Birth birth = trace.firstBirth;
            check(birth.activeWorldTicks >= EARLIEST_BIRTH_SPAN, "Birth occurred before 30 half-rate goal updates could run");
            check(birth.parentSq < BREED_RADIUS_SQ, "Birth occurred outside the strict three-block distance");
            check((birth.initiator.equals("resourcefulbees:coal_bee") && birth.partner.equals("resourcefulbees:skeleton_bee"))
                    || (birth.initiator.equals("resourcefulbees:skeleton_bee") && birth.partner.equals("resourcefulbees:coal_bee")),
                    "Wrong parents in actual Forge baby event");
            check(birth.playerCause && !birth.cancelled && birth.spawned && birth.child.equals("resourcefulbees:wither_bee")
                    && birth.persistent && proposedChild != null && proposedChild.isChild(), "Wrong birth event, owner or spawned Wither child");
            if (proposedChild instanceof EntityResourcefulBee) {
                int delay = ((EntityResourcefulBee) proposedChild).definition().childGrowthDelay();
                check(birth.childAge >= delay && birth.childAge <= delay + 1, "Wrong configured child growth age at birth");
            }
            check(!birth.coalLove && !birth.skeletonLove && birth.feedsCleared
                    && freshlyOnCooldown(birth.coalAge, coal) && freshlyOnCooldown(birth.skeletonAge, skeleton),
                    "Parents did not clear love/feed counters and start their configured cooldowns");
            check(birth.statDelta == 1 && birth.xpOrbs == 1 && birth.xpValue >= 1 && birth.xpValue <= 7,
                    "Wrong animal-breeding stat or XP orb at natural birth");
        }

        private List<EntityXPOrb> xp() { return world.getEntitiesWithinAABB(EntityXPOrb.class, area); }

        private Sample sample() {
            Sample s = new Sample();
            s.tick = trace.worldTicks;
            s.mateSq = coal.getDistanceSq(skeleton);
            s.decoySq = decoy == null ? null : coal.getDistanceSq(decoy);
            s.coal = xyz(coal);
            s.skeleton = xyz(skeleton);
            if (decoy != null) s.decoy = xyz(decoy);
            EntityResourcefulBee active = coalTask.using ? coal : skeletonTask.using ? skeleton : null;
            if (active != null) {
                s.active = species(active);
                s.look = new double[] {active.getLookHelper().getLookPosX(), active.getLookHelper().getLookPosY(), active.getLookHelper().getLookPosZ()};
                Path path = active.getNavigator().getPath();
                PathPoint end = path == null ? null : path.getFinalPathPoint();
                if (end != null) s.pathEnd = new int[] {end.x, end.y, end.z};
            }
            return s;
        }

        private void check(boolean ok, String message) { if (!ok) trace.failures.add(message); }

        void close() {
            coal.setDead();
            skeleton.setDead();
            if (decoy != null) decoy.setDead();
            if (proposedChild != null) proposedChild.setDead();
            xp().forEach(Entity::setDead);
        }
    }

    /** Same live adult partner, same blocked LOS, only the active invisibility effect changes. */
    private static final class VisibilityTrial {
        final EntityResourcefulBee coal, skeleton;
        final EntityAITasks.EntityAITaskEntry goal;
        final VisibilityTrace trace = new VisibilityTrace();
        final int subjectStartTick;
        int tick;

        VisibilityTrial(WorldServer world, EntityPlayerMP player, BlockPos base) {
            buildCell(world, base);
            buildCell(world, base.east(5));
            coal = spawn(world, base, "coal_bee", 0.5, 0.5, 2030L);
            skeleton = spawn(world, base.east(5), "skeleton_bee", 0.5, 0.5, 2032L);
            goal = breedingTask(coal);
            skeleton.tasks.removeTask(breedingTask(skeleton).action);
            feed(coal, player, new ItemStack(Blocks.RED_FLOWER, 1, 0));
            feed(skeleton, player, new ItemStack(Blocks.RED_FLOWER, 1, 0));
            skeleton.addPotionEffect(new PotionEffect(MobEffects.INVISIBILITY, BLOCK_TICKS + 40));
            // Set the mirrored vanilla flag now: Coal's first selection precedes Skeleton's first AI/potion tick.
            skeleton.setInvisible(true);
            subjectStartTick = coal.ticksExisted;
            trace.initialSq = trace.minSq = trace.maxSq = coal.getDistanceSq(skeleton);
            FMLLog.log.info(PREFIX + "visibility: same valid Skeleton at distance^2={}, starting with actual invisibility", trace.initialSq);
        }

        void beforeTick() {
            double distance = coal.getDistanceSq(skeleton);
            ++tick;
            trace.minSq = Math.min(trace.minSq, distance);
            trace.maxSq = Math.max(trace.maxSq, distance);
            boolean hidden = tick <= BLOCK_TICKS;
            boolean eligibleControlGeometry = distance >= BREED_RADIUS_SQ && distance < SEARCH_RADIUS_SQ
                    && !coal.canEntityBeSeen(skeleton) && coal.getGrowingAge() == 0 && skeleton.getGrowingAge() == 0
                    && coal.isEntityAlive() && skeleton.isEntityAlive() && coal.isInLove() && skeleton.isInLove();
            for (ItemStack armor : skeleton.getArmorInventoryList()) eligibleControlGeometry &= armor.isEmpty();
            if (eligibleControlGeometry && skeleton.isInvisible() == hidden
                    && skeleton.isPotionActive(MobEffects.INVISIBILITY) == hidden) {
                if (hidden) trace.qualifiedInvisibleTicks++;
                else trace.qualifiedVisibleTicks++;
            }
        }

        boolean afterTick() {
            if (tick <= BLOCK_TICKS && goal.using) {
                trace.invisibleActiveTicks++;
                if (trace.firstInvisibleActiveTick == 0) trace.firstInvisibleActiveTick = tick;
            } else if (tick > BLOCK_TICKS && goal.using) {
                trace.visibleActiveTicks++;
                if (trace.firstVisibleActiveTick == 0) trace.firstVisibleActiveTick = tick;
            }
            if (tick == BLOCK_TICKS) {
                skeleton.removePotionEffect(MobEffects.INVISIBILITY);
                skeleton.setInvisible(false);
            }
            if (tick != BLOCK_TICKS + VISIBLE_TICKS) return false;
            trace.subjectTicks = coal.ticksExisted - subjectStartTick;
            if (trace.qualifiedInvisibleTicks != BLOCK_TICKS || trace.qualifiedVisibleTicks != VISIBLE_TICKS
                    || trace.subjectTicks != tick || trace.birthAttempts != 0) {
                trace.failures.add("Visibility controls did not hold for the full observation window");
            }
            if (trace.invisibleActiveTicks != 0) trace.failures.add("Coal acquired the invisible candidate outside its reduced search range");
            if (trace.visibleActiveTicks == 0) trace.failures.add("Coal never acquired the same candidate after invisibility cleared");
            FMLLog.log.info(PREFIX + "visibility: invisibleActiveTicks={}, visibleActiveTicks={}, failures={}",
                    trace.invisibleActiveTicks, trace.visibleActiveTicks, trace.failures);
            return true;
        }

        private static void buildCell(WorldServer world, BlockPos position) {
            for (int x = -1; x <= 1; x++) {
                for (int z = -1; z <= 1; z++) {
                    world.setBlockState(position.add(x, 0, z), Blocks.STONE.getDefaultState(), 2);
                    world.setBlockState(position.add(x, 2, z), Blocks.GLOWSTONE.getDefaultState(), 2);
                    if (x != 0 || z != 0) world.setBlockState(position.add(x, 1, z), Blocks.STONE.getDefaultState(), 2);
                }
            }
        }
    }

    private static EntityResourcefulBee spawn(WorldServer world, BlockPos base, String species, double x, double z, long seed) {
        Entity entity = EntityList.createEntityByIDFromName(PortContent.id(species), world);
        require(entity instanceof EntityResourcefulBee, "Missing real registered bee " + species);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.getRNG().setSeed(seed);
        bee.setLocationAndAngles(base.getX() + x, base.getY() + 1.08, base.getZ() + z, 0F, 0F);
        require(world.spawnEntity(bee), "Could not spawn " + species);
        return bee;
    }

    private static EntityAITasks.EntityAITaskEntry breedingTask(EntityResourcefulBee bee) {
        EntityAITasks.EntityAITaskEntry found = null;
        for (EntityAITasks.EntityAITaskEntry entry : bee.tasks.taskEntries) {
            if (!entry.action.getClass().getSimpleName().equals("BeeBreedGoal")) continue;
            require(found == null, "Found duplicate real breeding tasks for " + species(bee));
            found = entry;
        }
        require(found != null, "No real breeding task for " + species(bee));
        return found;
    }

    private static void feed(EntityResourcefulBee bee, EntityPlayerMP player, ItemStack food) {
        ItemStack old = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, food);
            require(bee.isBreedingItem(food), "Invalid stock feed for " + species(bee));
            int count = bee.definition().feedAmount();
            for (int i = 1; i <= count; i++) {
                require(bee.processInteract(player, EnumHand.MAIN_HAND) && bee.isInLove() == (i == count),
                        "Feed failed at " + i + " of " + count + " for " + species(bee));
            }
            require(bee.isInLove() && bee.getLoveCause() == player, "No actual player-caused love for " + species(bee));
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, old);
        }
    }

    private static boolean freshlyOnCooldown(int age, EntityResourcefulBee bee) {
        int delay = bee.definition().breedDelay();
        return age >= delay - 1 && age <= delay;
    }

    private static int feedCount(EntityResourcefulBee bee) { return bee.writeToNBT(new NBTTagCompound()).getInteger("FeedCount"); }
    private static String species(Entity entity) { return Objects.toString(EntityList.getKey(entity), "unregistered"); }
    private static double[] xyz(Entity entity) { return new double[] {entity.posX, entity.posY, entity.posZ}; }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }

    private static final class Report {
        boolean pass;
        String error;
        VisibilityTrace visibility;
        List<CourtshipTimingChecks.Trace> courtship;
        final List<Trace> cases = new ArrayList<>();
    }

    private static final class Trace {
        final String id;
        final List<String> failures = new ArrayList<>();
        final List<Sample> checkpoints = new ArrayList<>();
        int maskedBreedingGoals, worldTicks, subjectTicks, qualifiedBeforeTick, incorrectCoalStarts;
        int coalActiveWorldTicks, skeletonActiveWorldTicks, activePathSamples, birthAttempts;
        Integer firstWithinThreeTick;
        Sample initial, firstActive, last;
        Birth firstBirth;
        Trace(String id) { this.id = id; }
    }

    private static final class VisibilityTrace {
        int qualifiedInvisibleTicks, qualifiedVisibleTicks, subjectTicks, birthAttempts;
        int invisibleActiveTicks, visibleActiveTicks, firstInvisibleActiveTick, firstVisibleActiveTick;
        double initialSq, minSq, maxSq;
        final List<String> failures = new ArrayList<>();
    }

    private static final class Sample {
        int tick;
        double mateSq;
        Double decoySq;
        String active;
        double[] coal, skeleton, decoy, look;
        int[] pathEnd;
    }

    private static final class Birth {
        int tick, activeWorldTicks;
        double parentSq;
        String initiator, partner, child;
        boolean cancelled, playerCause, spawned, persistent, coalLove, skeletonLove, feedsCleared;
        int childAge, coalAge, skeletonAge, xpOrbs, xpValue, statDelta;
    }
}
