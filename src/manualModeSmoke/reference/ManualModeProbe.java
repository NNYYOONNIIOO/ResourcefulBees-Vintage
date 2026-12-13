package local.rb26.manualmode;

import com.teamresourceful.resourcefulbees.api.registry.BeeRegistry;
import com.teamresourceful.resourcefulbees.common.config.BeeConfig;
import com.teamresourceful.resourcefulbees.common.entities.entity.ResourcefulBee;
import com.teamresourceful.resourcefulbees.common.entities.goals.BeeWanderGoal;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeeEnterHiveGoal;
import com.teamresourceful.resourcefulbees.common.entities.goals.ModBeePollinateGoal;
import com.teamresourceful.resourcefulbees.common.entities.goals.WanderWorkerGoal;
import com.teamresourceful.resourcefulbees.common.registries.minecraft.ModItems;
import com.teamresourceful.resourcefulbees.mixin.common.BeeEntityAccessor;
import com.teamresourceful.resourcefulbees.mixin.common.BeeInvoker;
import com.teamresourceful.resourcefulconfig.common.config.Configurations;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.FunctionGameTestInstance;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.TestData;
import net.minecraft.gametest.framework.TestEnvironmentDefinition;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.packs.repository.ServerPacksSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.goal.Goal;
import net.minecraft.world.entity.ai.goal.WrappedGoal;
import net.minecraft.world.entity.animal.bee.Bee;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BeehiveBlockEntity;
import net.minecraft.world.level.storage.LevelStorageSource;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;
import net.neoforged.neoforge.registries.DeferredRegister;

@Mod(ManualModeProbe.MOD)
public final class ManualModeProbe {
    static final String MOD = "rb26_manual_mode_probe";
    private static final String FN = "goal_boundaries";
    private static final Identifier KEY = Identifier.fromNamespaceAndPath(MOD, FN);
    private static Path out;

    private final GameTestHelper test;
    private final ServerLevel level;
    private final BlockPos center, flower, home;
    private final List<String> rows = new ArrayList<>();
    private final List<Entity> cleanup = new ArrayList<>();

    public ManualModeProbe(IEventBus bus) {
        this.test = null;
        this.level = null;
        this.center = this.flower = this.home = null;
        var functions = DeferredRegister.create(Registries.TEST_FUNCTION, MOD);
        functions.register(FN, () -> test -> new ManualModeProbe(test).probe());
        functions.register(bus);
        bus.addListener(this::register);
    }

    private ManualModeProbe(GameTestHelper test) {
        this.test = test;
        this.level = test.getLevel();
        // Keep the fixture above the template and the flat terrain. The positions are absolute.
        this.center = test.absolutePos(new BlockPos(4, 15, 4));
        this.flower = center.offset(2, -1, 0);
        this.home = center.offset(5, -1, 0);
    }

    private void register(RegisterGameTestsEvent event) {
        var env = event.registerEnvironment(Identifier.fromNamespaceAndPath(MOD, "empty"),
                new TestEnvironmentDefinition.AllOf(List.of()));
        event.registerTest(KEY, new FunctionGameTestInstance(ResourceKey.create(Registries.TEST_FUNCTION, KEY),
                new TestData<>(env, Identifier.withDefaultNamespace("empty"), 80, 0, true)));
    }

    public static void run(Path profile) throws Exception {
        if (!"26.3".equals(SharedConstants.getCurrentVersion().id())) throw new IllegalArgumentException("Wrong game version");
        out = profile.resolve("manual-mode.txt");
        var storage = LevelStorageSource.createDefault(profile.resolve("test-worlds")).createAccess(FN);
        var packs = ServerPacksSource.createPackRepository(storage);
        MinecraftServer.spin(thread -> GameTestServer.create(thread, storage, packs, Optional.of(KEY.toString()), false, 1))
                .getRunningThread().join();
    }

    private void probe() {
        try {
            check(!BeeConfig.manualMode, "config default is false");
            check(!Configurations.INSTANCE.getModIds().contains("resourcefulbees"),
                    "this pinned GameTest runtime has no RB entry in Resourceful Config; exercise the consumed field directly");
            for (boolean manual : new boolean[]{false, true}) {
                BeeConfig.manualMode = manual;
                level.setBlockAndUpdate(flower, Blocks.COAL_BLOCK.defaultBlockState());
                level.setBlockAndUpdate(home, Blocks.AIR.defaultBlockState());
                level.setBlockAndUpdate(home, Blocks.BEE_NEST.defaultBlockState());
                blockFlowers(manual);
                entityFlowers(manual);
                hives(manual);
                cleanup.forEach(Entity::discard);
                cleanup.clear();
            }
            BeeConfig.manualMode = false;
            wander();
            rows.add("PASS RB26 MANUAL MODE");
            Files.writeString(out, String.join("\n", rows) + "\n");
            test.succeed();
        } catch (Exception failure) {
            throw new IllegalStateException("Manual mode after " + rows, failure);
        } finally {
            BeeConfig.manualMode = false;
            cleanup.forEach(Entity::discard);
        }
    }

    private void blockFlowers(boolean manual) throws Exception {
        var bee = special("coal_bee");
        var goal = goal(bee, ModBeePollinateGoal.class);
        seed(bee);
        check(goal.canUse() != manual && (manual ? bee.getSavedFlowerPos() == null : flower.equals(bee.getSavedFlowerPos()))
                && accessor(bee).getRemainingCooldownBeforeLocatingNewFlower() == 0,
                mode(manual) + " unassigned block search (no miss cooldown when gated)");
        if (!manual) bee.setSavedFlowerPos(null);
        dipperBlock(bee, flower);
        seed(bee);
        check(goal.canUse() && flower.equals(bee.getSavedFlowerPos()), mode(manual) + " dipper-assigned block starts pollination");
        goal.start();
        // Keep the bee >1 block from the anchor: these calls advance goal ticks, not physics.
        for (int i = 0; i < 600; i++) goal.tick();
        check(goal.canContinueToUse() && flower.equals(bee.getSavedFlowerPos()), mode(manual) + " block retained at goal tick 600");
        bee.getMoveControl().setWantedPosition(13, 61, 17, 0.5);
        goal.tick();
        goal.tick();
        check(goal.canContinueToUse() == manual && (manual ? flower.equals(bee.getSavedFlowerPos()) : bee.getSavedFlowerPos() == null)
                && bee.getMoveControl().getWantedX() == 13 && !bee.hasNectar(),
                mode(manual) + " block timeout after 600: manual holds MOVE without new move orders, default drops flower");
        if (manual) {
            var alternate = flower.south();
            level.setBlockAndUpdate(alternate, Blocks.COAL_BLOCK.defaultBlockState());
            dipperBlock(bee, alternate);
            check(!goal.isPollinating() && alternate.equals(bee.getSavedFlowerPos()), "manual dipper block retarget interrupts timed-out visit");
            goal.stop();
            seed(bee);
            check(goal.canUse(), "manual replacement block can start a fresh visit");
            goal.start();
            level.setBlockAndUpdate(alternate, Blocks.AIR.defaultBlockState());
            check(!goal.canContinueToUse() && bee.getSavedFlowerPos() == null, "manual invalid block clears during continuation");
        }
        goal.stop();
        // Even manual mode still registers the inherited known-flower fallback. It has its own direct clear.
        bee.setSavedFlowerPos(center.offset(48, 0, 0));
        set(Bee.class, bee, "ticksWithoutNectarSinceExitingHive", 601);
        var known = accessor(bee).getGoToKnownFlowerGoal();
        check(known.canUse(), mode(manual) + " inherited known-flower goal still eligible");
        known.start();
        known.tick();
        check(bee.getSavedFlowerPos() == null, mode(manual) + " inherited known-flower distance clear is not guarded");
        known.stop();
    }

    private void entityFlowers(boolean manual) throws Exception {
        var bee = special("manual_mode_entity_bee");
        var goal = goal(bee, ModBeePollinateGoal.class);
        check(bee.getCoreData().hasEntityFlower() && bee.getCoreData().hasBlockFlowers(),
                mode(manual) + " fixture contains both selectors");
        seed(bee);
        check(!goal.canUse() && bee.getSavedFlowerPos() == null && accessor(bee).getRemainingCooldownBeforeLocatingNewFlower() == 600,
                mode(manual) + " entity scan misses despite nearby block; normal miss cooldown");
        var pig = spawn(EntityTypes.PIG, center.east(4));
        seed(bee);
        check(goal.canUse() && pig.blockPosition().equals(bee.getSavedFlowerPos()) && bee.entityFlower == pig.getId(),
                mode(manual) + " entity selector auto-searches without dipper");
        var chosen = spawn(EntityTypes.PIG, center.east(8));
        goal.start();
        Player player = player(bee);
        ItemStack dipper = player.getItemInHand(InteractionHand.MAIN_HAND);
        check(dipper.getItem().interactLivingEntity(dipper, player, (LivingEntity) chosen, InteractionHand.MAIN_HAND).consumesAction()
                && chosen.getId() == bee.entityFlower && goal.isPollinating(), mode(manual) + " dipper entity retarget does not stop the active visit");
        chosen.setPos(chosen.getX(), chosen.getY(), chosen.getZ() + 2);
        bee.tickCount = 5;
        goal.tick();
        check(chosen.blockPosition().equals(bee.getSavedFlowerPos()), mode(manual) + " entity target position updates on the fifth tick");
        bee.setPos(chosen.getX(), chosen.getBoundingBox().maxY + .4, chosen.getZ());
        bee.getNavigation().stop();
        bee.getMoveControl().setWantedPosition(17, 53, 11, .5);
        for (int i = 1; i < 402; i++) goal.tick();
        check(field(ModBeePollinateGoal.class, "pollinationTicks").getInt(goal) == 0
                && bee.getMoveControl().getWantedX() == 17 && !bee.hasNectar(),
                mode(manual) + " pinned entity branch updates the address but does not perform block-hover dwell");
        for (int i = 402; i <= 600; i++) goal.tick();
        check(goal.canContinueToUse() == manual && (manual ? bee.entityFlower == chosen.getId() : bee.entityFlower == 0),
                mode(manual) + " entity timeout uses same clearTask guard as block timeout");
        if (manual) {
            chosen.discard();
            check(!goal.canContinueToUse() && bee.getSavedFlowerPos() == null,
                    "manual missing entity clears saved position during continuation");
        }
        goal.stop();
        pig.discard();
        chosen.discard();
    }

    private void hives(boolean manual) throws Exception {
        var bee = special("coal_bee");
        ((BeeInvoker) bee).callSetFlag(8, true);
        var locate = goal(bee, Bee.BeeLocateHiveGoal.class);
        if (locate.canUse()) locate.start();
        check(manual ? bee.getHivePos() == null : home.equals(bee.getHivePos()), mode(manual) + " unassigned hive search");
        dipperBlock(bee, home);
        var go = accessor(bee).getGoToHiveGoal();
        check(home.equals(bee.getHivePos()) && go.canUse(), mode(manual) + " dipper-assigned hive travel eligible");
        go.start();
        Field travel = field(Bee.BeeGoToHiveGoal.class, "travellingTicks");
        travel.setInt(go, 1200); // Only advance the scheduler counter; tick executes the real threshold branch.
        go.tick();
        check(manual ? home.equals(bee.getHivePos()) && go.canContinueToUse() : bee.getHivePos() == null,
                mode(manual) + " hive travel timeout: manual retains the address and goal; default drops it");
        go.stop();
        var entrance = goal(bee, ModBeeEnterHiveGoal.class);
        dipperBlock(bee, home);
        position(bee, home.north());
        check(entrance.canUse(), mode(manual) + " assigned non-full hive enters range");
        var hive = (BeehiveBlockEntity) level.getBlockEntity(home);
        while (!hive.isFull()) hive.addOccupant(EntityTypes.BEE.create(level, EntitySpawnReason.COMMAND));
        check(!entrance.canUse() && bee.getHivePos() == null, mode(manual) + " full hive at entrance clears binding");
        if (manual) {
            BlockPos far = center.east(48);
            level.setBlockAndUpdate(far, Blocks.BEE_NEST.defaultBlockState());
            position(bee, center);
            bee.setHivePos(far);
            check(go.canUse(), "manual far hive is eligible to begin travel");
            go.start();
            go.tick();
            check(bee.getHivePos() == null, "manual inherits the separate >=48-block direct hive drop");
            go.stop();
            level.setBlockAndUpdate(far, Blocks.AIR.defaultBlockState());
        }
    }

    private void wander() throws Exception {
        var ordinary = special("coal_bee");
        check(goal(ordinary, BeeWanderGoal.class) != null && !hasGoal(ordinary, WanderWorkerGoal.class), "default registers original wander");
        BeeConfig.manualMode = true;
        var worker = special("coal_bee");
        var wander = goal(worker, WanderWorkerGoal.class);
        check(!hasGoal(worker, BeeWanderGoal.class) && worker.getHivePos() == null && worker.getSavedFlowerPos() == null,
                "manual registers wander worker even with neither order");
        for (int dz = -16; dz <= 16; ++dz) for (int dx = -16; dx <= 16; ++dx) {
            level.setBlock(center.offset(dx, -1, dz), Blocks.STONE.defaultBlockState(), 2);
        }
        Field candidate = field(WanderWorkerGoal.class, "currentPos");
        Field checkingGround = field(WanderWorkerGoal.class, "checkingGround");
        boolean path = false;
        // Use a bounded seed set to select an actual air-pass candidate and path, not a mocked navigator.
        for (long seed = 0; seed < 128 && !path; seed++) {
            worker.getRandom().setSeed(seed);
            if (!wander.canUse()) continue;
            wander.start();
            wander.tick();
            if (candidate.get(wander) != null && !checkingGround.getBoolean(wander) && !wander.canContinueToUse()) {
                wander.stop();
                path = worker.getNavigation().isInProgress();
            }
        }
        check(path, "manual idle worker samples a valid destination and starts a real path without any order");
        worker.getNavigation().stop();
        level.setBlockAndUpdate(flower, Blocks.COAL_BLOCK.defaultBlockState());
        level.setBlockAndUpdate(home, Blocks.BEE_NEST.defaultBlockState());
        dipperBlock(worker, flower);
        dipperBlock(worker, home);
        worker.getRandom().setSeed(0);
        check(wander.canUse(), "assigned flower and hive do not themselves gate idle worker eligibility");
        position(worker, center.above(30));
        worker.getRandom().setSeed(0);
        check(wander.canUse(), "manual idle worker also starts in unsupported air");
        wander.start();
        wander.tick();
        check(checkingGround.getBoolean(wander) && candidate.get(wander) == null && wander.canContinueToUse(),
                "manual unsupported-air ground fallback leaves worker running with no candidate");
        wander.tick();
        check(wander.canContinueToUse() && worker.getNavigation().isDone(), "manual exhausted ground pass still reports work");
        var nativeBee = spawn(EntityTypes.BEE, center.above(3));
        check(!hasGoal(nativeBee, WanderWorkerGoal.class) && !hasGoal(nativeBee, ModBeePollinateGoal.class),
                "manual config does not install RB goals on native bees");
    }

    private Player player(Bee selected) {
        var player = test.makeMockPlayer(net.minecraft.world.level.GameType.SURVIVAL);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModItems.HONEY_DIPPER.get()));
        ItemStack held = player.getItemInHand(InteractionHand.MAIN_HAND);
        if (!held.getItem().interactLivingEntity(held, player, selected, InteractionHand.MAIN_HAND).consumesAction()) {
            throw new IllegalStateException("Dipper did not select a loaded bee");
        }
        return player;
    }

    private void dipperBlock(Bee selected, BlockPos pos) {
        var player = player(selected);
        var context = new UseOnContext(player, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false));
        if (!context.getItemInHand().getItem().useOn(context).consumesAction()) throw new IllegalStateException("Dipper failed at " + pos);
    }

    private ResourcefulBee special(String id) {
        return (ResourcefulBee) spawn(BeeRegistry.get().getBeeData("resourcefulbees:" + id).entityType(), center);
    }

    private <E extends Entity> E spawn(EntityType<E> type, BlockPos pos) {
        E e = type.create(level, EntitySpawnReason.COMMAND);
        if (e == null) throw new IllegalStateException("Could not create " + type);
        position(e, pos);
        if (!level.addFreshEntity(e)) throw new IllegalStateException("Could not index " + type);
        cleanup.add(e);
        return e;
    }

    private static void position(Entity e, BlockPos pos) { e.setPos(pos.getX() + .5, pos.getY(), pos.getZ() + .5); }
    private static BeeEntityAccessor accessor(Bee bee) { return (BeeEntityAccessor) bee; }
    private static void seed(Bee bee) {
        bee.tickCount = 5;
        accessor(bee).setRemainingCooldownBeforeLocatingNewFlower(0);
        bee.getRandom().setSeed(0);
    }
    private static boolean hasGoal(Bee bee, Class<? extends Goal> cls) {
        return bee.getGoalSelector().getAvailableGoals().stream().map(WrappedGoal::getGoal).anyMatch(cls::isInstance);
    }
    private static <G extends Goal> G goal(Bee bee, Class<G> cls) {
        return bee.getGoalSelector().getAvailableGoals().stream().map(WrappedGoal::getGoal).filter(cls::isInstance)
                .map(cls::cast).findFirst().orElseThrow();
    }
    private static Field field(Class<?> cls, String name) throws Exception {
        var field = cls.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
    private static void set(Class<?> cls, Object target, String name, int value) throws Exception {
        field(cls, name).setInt(target, value);
    }
    private void check(boolean condition, String label) {
        if (!condition) throw new IllegalStateException(label);
        rows.add(label);
    }
    private static String mode(boolean manual) { return manual ? "manual" : "default"; }
}
