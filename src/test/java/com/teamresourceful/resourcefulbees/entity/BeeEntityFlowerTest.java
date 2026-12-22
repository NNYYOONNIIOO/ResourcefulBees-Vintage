package com.teamresourceful.resourcefulbees.entity;

import com.google.common.base.Predicate;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeSelector;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.item.ItemBeeEgg;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathNavigateFlying;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class BeeEntityFlowerTest {
    private static final BlockPos POPPY = new BlockPos(0, 64, 0);
    private static final Vec3d MOVE_SENTINEL = new Vec3d(99, 80, -13);
    private static final ResourceLocation ANIMALS = new ResourceLocation("example", "animals");
    private static final ResourceLocation PIG = new ResourceLocation("minecraft", "pig");
    private static final ResourceLocation COW = new ResourceLocation("minecraft", "cow");
    private static BundledDefaults defaults;
    private boolean previousManualMode;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        defaults = BundledDefaults.load(false, false);
    }

    @Before public void useDefaultMode() {
        previousManualMode = BeeConfig.manualMode;
        BeeConfig.manualMode = false;
    }

    @After public void restoreGlobals() {
        BeeConfig.manualMode = previousManualMode;
        EntityFlowerTags.bindServerSnapshot(Collections::emptyMap);
    }

    @Test public void pickBlockReturnsTheDedicatedEggForTheTargetSpecies() throws Exception {
        EntityResourcefulBee bee = bee(new TestWorld(true), "[]");
        ResourceLocation id = bee.definition().id();
        Field field = BeeContent.class.getDeclaredField("EGGS");
        field.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<ResourceLocation, ItemBeeEgg> eggs = (Map<ResourceLocation, ItemBeeEgg>) field.get(null);
        ItemBeeEgg egg = new ItemBeeEgg(id);
        ItemBeeEgg previous = eggs.put(id, egg);
        try {
            RayTraceResult hit = new RayTraceResult(bee);
            ItemStack picked = bee.getPickedResult(hit);
            assertSame(egg, picked.getItem());
            assertEquals(1, picked.getCount());
            assertFalse(picked.hasTagCompound());
            eggs.remove(id);
            assertTrue(bee.getPickedResult(hit).isEmpty());
        } finally {
            if (previous == null) eggs.remove(id);
            else eggs.put(id, previous);
        }
    }

    @Test public void selectsARegisteredLiveEntityInRangeAndRequestsItsBlockCenter() {
        for (boolean manual : new boolean[]{false, true}) {
            BeeConfig.manualMode = manual;
            TestWorld world = new TestWorld(false);
            EntityResourcefulBee bee = bee(world, "[\"minecraft:pig\"]");
            world.add(new EntityCow(world), 1);
            world.add(new EntityPig(world), 2).setHealth(0);
            world.add(new EntityPig(world), 8);
            EntityPig target = world.add(new EntityPig(world), 4);
            target.setPosition(4.25D, 64.75D, 1.25D);
            BlockPos targetFeet = new BlockPos(4, 64, 1);

            BeePollinationGoal goal = start(bee);
            assertOrder(bee, goal, targetFeet, target.getEntityId());
            assertInitialNavigation(world, targetFeet);
            assertEquals(0, goalInt(goal, "elapsed"));
            assertActiveWithoutDwell(bee, goal);
        }
    }

    @Test public void entityFlowerSearchUsesTheVerticalBoundsAroundBeeFeet() {
        TestWorld world = new TestWorld(false);
        EntityResourcefulBee bee = bee(world, "\"minecraft:pig\"");
        bee.setPosition(0.5D, 64.75D, 0.5D);
        EntityPig above = world.add(new EntityPig(world), 1);
        above.setPosition(1.5D, 70D, 0.5D);
        EntityPig below = world.add(new EntityPig(world), 2);
        below.setPosition(2.5D, 59D, 0.5D);

        BeePollinationGoal goal = start(bee);
        assertOrder(bee, goal, new BlockPos(2, 59, 0), below.getEntityId());
    }

    @Test public void ordersDifferentEntitySectionsLike26_3ButKeepsOrderWithinASection() {
        TestWorld world = new TestWorld(false);
        EntityResourcefulBee bee = bee(world, "\"minecraft:pig\"");
        // Insert in Forge's signed X, then signed Z, then vertical section order.
        EntityPig acrossX = world.add(new EntityPig(world), -1);
        acrossX.setPosition(-0.5D, 65D, -0.5D);
        // Within X=0, the donor's packed Z=0 sorts before Z=-1.
        EntityPig acrossZ = world.add(new EntityPig(world), 1);
        acrossZ.setPosition(1.5D, 63D, -0.5D);
        EntityPig belowBoundary = world.add(new EntityPig(world), 2);
        belowBoundary.setPosition(2.5D, 63D, 1.5D);
        EntityPig first = world.add(new EntityPig(world), 4);
        first.setPosition(4.5D, 65D, 1.5D);
        EntityPig closer = world.add(new EntityPig(world), 1);
        closer.setPosition(1.5D, 65D, 1.5D);
        BlockPos[] feet = {new BlockPos(-1, 65, -1), new BlockPos(2, 63, 1), new BlockPos(4, 65, 1),
                new BlockPos(1, 65, 1), new BlockPos(1, 63, -1)};
        EntityPig[] expected = {acrossX, belowBoundary, first, closer, acrossZ};
        for (int i = 0; i < expected.length; i++) {
            bee.setFlowerPos(null);
            BeePollinationGoal goal = start(bee);
            assertOrder(bee, goal, feet[i], expected[i].getEntityId());
            expected[i].setDead();
        }
    }

    @Test public void refreshesTheSavedCoordinateOnlyOnAnEligibleAgeDivisibleByFive() {
        for (boolean manual : new boolean[]{false, true}) {
            BeeConfig.manualMode = manual;
            TestWorld world = new TestWorld(false);
            EntityResourcefulBee bee = bee(world, "\"minecraft:pig\"");
            EntityPig pig = world.add(new EntityPig(world), 4);
            BlockPos saved = pig.getPosition();
            BeePollinationGoal goal = start(bee);
            markMoveHelper(bee);
            updateAt(bee, goal, 5);

            pig.setPosition(6.25D, 65.75D, 1.25D);
            assertOrder(bee, goal, saved, pig.getEntityId()); // knownFlower() is an observation, not a refresh.
            updateAt(bee, goal, 6);
            assertEquals(1, goalInt(goal, "elapsed"));
            updateAt(bee, goal, 7);
            assertEquals(2, goalInt(goal, "elapsed"));
            assertOrder(bee, goal, saved, pig.getEntityId());
            updateAt(bee, goal, 9);
            updateAt(bee, goal, 10); // Divisible by 5 but too soon for another goal update.
            assertEquals(3, goalInt(goal, "elapsed"));
            assertOrder(bee, goal, saved, pig.getEntityId());
            for (int age = 11; age <= 15; age += 2) updateAt(bee, goal, age);

            assertEquals(6, goalInt(goal, "elapsed"));
            assertOrder(bee, goal, new BlockPos(6, 65, 1), pig.getEntityId());
            assertInitialNavigation(world, saved);
            assertNoDirectMovement(bee);
            assertActiveWithoutDwell(bee, goal);
        }
    }

    @Test public void update601ClearsOnlyInDefaultModeAndProximityNeverEarnsNectar() {
        for (boolean manual : new boolean[]{false, true}) {
            BeeConfig.manualMode = manual;
            TestWorld world = new TestWorld(false);
            EntityResourcefulBee bee = bee(world, "\"minecraft:pig\"");
            EntityPig pig = world.add(new EntityPig(world), 3);
            BlockPos saved = pig.getPosition();
            BeePollinationGoal goal = start(bee);
            // Close enough for the old hover logic, but the donor entity branch never dwells.
            bee.setPosition(pig.posX, pig.getEntityBoundingBox().maxY + 0.4D, pig.posZ);
            markMoveHelper(bee);
            for (int i = 0; i < 600; i++) update(bee, goal);

            assertEquals(600, goalInt(goal, "elapsed"));
            assertOrder(bee, goal, saved, pig.getEntityId());
            assertTrue(goal.shouldContinueExecuting());
            assertActiveWithoutDwell(bee, goal);
            pig.setPosition(5.25D, 64.25D, 1.25D); // 601 is cadence-eligible but timeout takes precedence.
            update(bee, goal);

            assertEquals(601, goalInt(goal, "elapsed"));
            assertOrder(bee, goal, manual ? saved : null, manual ? pig.getEntityId() : 0);
            assertActiveWithoutDwell(bee, goal);
            assertInitialNavigation(world, saved);
            assertNoDirectMovement(bee);
            boolean continues = goal.shouldContinueExecuting();
            assertEquals(manual, continues);
            if (!continues) goal.resetTask();
            assertEquals(manual, bee.isPollinating());
            assertEquals(manual ? 0 : 200, bee.pollinationCooldown());
            assertFalse(bee.hasNectar());
        }
    }

    @Test public void missingRuntimeIdClearsOnlyTheSavedCoordinateOnDueContinuation() {
        for (boolean manual : new boolean[]{false, true}) {
            BeeConfig.manualMode = manual;
            TestWorld world = new TestWorld(false);
            EntityResourcefulBee bee = bee(world, "\"minecraft:pig\"");
            EntityPig pig = world.add(new EntityPig(world), 4);
            int id = pig.getEntityId();
            BeePollinationGoal goal = start(bee);
            updateAt(bee, goal, 5);
            world.loaded.remove(id);
            assertTrue(pig.isEntityAlive());
            assertNull(world.getEntityByID(id));

            bee.ticksExisted = 6;
            assertOrder(bee, goal, pig.getPosition(), id);
            assertTrue(goal.shouldContinueExecuting());
            assertOrder(bee, goal, pig.getPosition(), id);
            bee.ticksExisted = 7;
            assertFalse(goal.shouldContinueExecuting());
            assertOrder(bee, goal, null, id);
            assertActiveWithoutDwell(bee, goal);

            goal.resetTask();
            assertOrder(bee, goal, null, id);
            assertFalse(bee.isPollinating());
            assertFalse(bee.hasNectar());
            assertEquals(200, bee.pollinationCooldown());
        }
    }

    @Test public void refreshUsesTheEntityCurrentlyIndexedByRuntimeId() {
        TestWorld world = new TestWorld(false);
        EntityResourcefulBee bee = bee(world, "\"minecraft:pig\"");
        EntityPig pig = world.add(new EntityPig(world), 4);
        BeePollinationGoal goal = start(bee);
        EntityPig replacement = new EntityPig(world);
        replacement.setEntityId(pig.getEntityId());
        world.add(replacement, 80);
        assertSame(replacement, world.getEntityByID(pig.getEntityId()));
        assertFalse(world.isBlockLoaded(replacement.getPosition(), false));
        assertOrder(bee, goal, pig.getPosition(), pig.getEntityId());
        update(bee, goal);
        assertOrder(bee, goal, replacement.getPosition(), pig.getEntityId());
        assertTrue(goal.shouldContinueExecuting());
    }

    @Test public void unknownIdsAndUnresolvedTagsDoNotFallBackToThePoppy() {
        TestWorld world = new TestWorld(false);
        world.add(new EntityPig(world), 2);
        for (String value : new String[]{"\"example:missing\"", "\"#example:animals\""}) {
            EntityResourcefulBee bee = bee(world, value);
            BeePollinationGoal goal = new BeePollinationGoal(bee);
            bee.setPollinationCooldown(0);
            bee.getRNG().setSeed(0);
            assertFalse(goal.shouldExecute());
            assertFalse(bee.isFlower(POPPY));
            assertEquals(600, bee.pollinationCooldown());
            assertFalse(bee.hasNectar());
        }
        EntityResourcefulBee ordinary = bee(world, "[]");
        start(ordinary);
        assertEquals(POPPY, ordinary.getFlowerPos());
    }

    @Test public void clientCannotSearchOrAssignAnEntityFlower() {
        TestWorld world = new TestWorld(true);
        EntityResourcefulBee bee = bee(world, "\"minecraft:pig\"");
        EntityPig pig = world.add(new EntityPig(world), 2);
        bee.setPollinationCooldown(0);
        bee.getRNG().setSeed(0);
        assertFalse(new BeePollinationGoal(bee).shouldExecute());
        assertFalse(bee.trySetDipperEntityFlower(pig));
        assertFalse(bee.hasNectar());
    }

    @Test public void namedEmptyTagStillUsesEntityMode() {
        EntityFlowerTags.bindServerSnapshot(() -> Collections.singletonMap(ANIMALS, Collections.emptySet()));
        TestWorld world = new TestWorld(false);
        EntityResourcefulBee bee = bee(world, "\"#example:animals\"");
        EntityPig pig = world.add(new EntityPig(world), 2);
        bee.setPollinationCooldown(0);
        bee.getRNG().setSeed(0);
        assertFalse(new BeePollinationGoal(bee).shouldExecute());
        assertFalse(bee.trySetDipperEntityFlower(pig));
        assertFalse(bee.isFlower(POPPY));
        assertNull(bee.getFlowerPos());
        assertFalse(bee.hasNectar());
    }

    @Test public void tagAppliesToSearchAndDipperRetargetPreservesTheRunningVisit() {
        EntityFlowerTags.bindServerSnapshot(() -> tagsWith(PIG));
        for (boolean manual : new boolean[]{false, true}) {
            BeeConfig.manualMode = manual;
            TestWorld world = new TestWorld(false);
            EntityResourcefulBee bee = bee(world, "\"#example:animals\"");
            EntityCow cow = world.add(new EntityCow(world), 2);
            EntityPig first = world.add(new EntityPig(world), 4);
            EntityPig ordered = world.add(new EntityPig(world), 10); // Dipper orders are not limited to the search radius.
            BeePollinationGoal goal = start(bee);
            for (int i = 0; i < 6; i++) update(bee, goal);
            assertOrder(bee, goal, first.getPosition(), first.getEntityId());
            assertEquals(6, goalInt(goal, "elapsed"));
            markMoveHelper(bee);

            assertFalse(bee.trySetDipperEntityFlower(cow));
            assertFalse(bee.trySetDipperEntityFlower(new EntityPig(world))); // Not indexed by the server world.
            assertOrder(bee, goal, first.getPosition(), first.getEntityId());
            assertTrue(bee.trySetDipperEntityFlower(ordered));
            assertOrder(bee, goal, ordered.getPosition(), ordered.getEntityId());
            assertEquals(6, goalInt(goal, "elapsed"));
            assertInitialNavigation(world, first.getPosition());
            assertNoDirectMovement(bee);
            assertActiveWithoutDwell(bee, goal);
        }
    }

    @Test public void assignedTargetNeedsOnlyAnIndexEntryAfterATagReloadOrDeath() {
        AtomicReference<Map<ResourceLocation, Set<ResourceLocation>>> published = new AtomicReference<>(tagsWith(PIG));
        EntityFlowerTags.bindServerSnapshot(published::get);
        TestWorld world = new TestWorld(false);
        EntityResourcefulBee bee = bee(world, "\"#example:animals\"");
        world.add(new EntityPig(world), 3);
        EntityPig ordered = world.add(new EntityPig(world), 4);
        BeePollinationGoal goal = start(bee);
        assertTrue(bee.trySetDipperEntityFlower(ordered));
        published.set(tagsWith(COW));
        assertFalse(bee.trySetDipperEntityFlower(ordered)); // The new snapshot still controls new orders.
        ordered.setHealth(0);
        ordered.setPosition(6.25D, 64.25D, 1.25D);
        assertFalse(ordered.isEntityAlive());
        assertSame(ordered, world.getEntityByID(ordered.getEntityId()));
        assertTrue(goal.shouldContinueExecuting());
        update(bee, goal);
        assertOrder(bee, goal, ordered.getPosition(), ordered.getEntityId());
        assertActiveWithoutDwell(bee, goal);
    }

    @Test public void savedCoordinateWithoutARuntimeIdIsTriedThenDiscardedAfterNbtLoad() {
        for (boolean manual : new boolean[]{false, true}) {
            BeeConfig.manualMode = manual;
            TestWorld world = new TestWorld(false);
            EntityResourcefulBee bee = bee(world, "\"minecraft:pig\"");
            EntityPig pig = world.add(new EntityPig(world), 4);
            start(bee);
            BlockPos saved = pig.getPosition();
            NBTTagCompound tag = new NBTTagCompound();
            bee.setPollinationCooldown(347);
            bee.writeEntityToNBT(tag);
            assertFalse(tag.hasKey("FlowerSearchCooldown"));
            tag.setInteger("FlowerSearchCooldown", 347); // Save from an older port.

            TestWorld reloadedWorld = new TestWorld(false);
            EntityResourcefulBee reloaded = bee(reloadedWorld, "\"minecraft:pig\"");
            reloadedWorld.add(new EntityPig(reloadedWorld), 2); // No natural fallback during the stale-address attempt.
            int freshClock = reloaded.pollinationCooldown();
            assertTrue(freshClock >= 20 && freshClock <= 60);
            reloaded.readEntityFromNBT(tag);
            assertOrder(reloaded, pollinationGoal(reloaded), saved, 0);
            assertEquals(freshClock, reloaded.pollinationCooldown());
            assertFalse(pollinationGoal(reloaded).shouldExecute());

            BeePollinationGoal goal = start(reloaded);
            assertOrder(reloaded, goal, saved, 0);
            assertInitialNavigation(reloadedWorld, saved);
            assertFalse(goal.shouldContinueExecuting()); // First due check, with no preceding update.
            assertOrder(reloaded, goal, null, 0);
            assertActiveWithoutDwell(reloaded, goal);
            goal.resetTask();
            assertEquals(200, reloaded.pollinationCooldown());
            assertFalse(reloaded.isPollinating());
            assertFalse(reloaded.hasNectar());
        }
    }

    @Test public void savedBlockFlowerAlsoGatesOnTheFreshRuntimeClock() {
        TestWorld world = new TestWorld(false);
        EntityResourcefulBee bee = bee(world, "[]");
        bee.setFlowerPos(POPPY);
        bee.setPollinationCooldown(900);
        NBTTagCompound save = new NBTTagCompound();
        bee.writeEntityToNBT(save);
        assertFalse(save.hasKey("FlowerSearchCooldown"));

        EntityResourcefulBee restored = bee(world, "[]");
        int freshClock = restored.pollinationCooldown();
        assertTrue(freshClock >= 20 && freshClock <= 60);
        restored.readEntityFromNBT(save);
        assertEquals(POPPY, restored.getFlowerPos());
        assertEquals(freshClock, restored.pollinationCooldown());
        assertFalse(pollinationGoal(restored).shouldExecute());
        start(restored);
        assertEquals(POPPY, restored.getFlowerPos());
        assertTrue(restored.isPollinating());
    }

    @Test public void onlyLogicalServerCanReadEntityFlowerTagLookup() {
        EntityFlowerTags.bindServerSnapshot(() -> {
            throw new AssertionError("Client tried to read the server's resolved tags");
        });
        TestWorld world = new TestWorld(true);
        EntityResourcefulBee bee = bee(world, "\"#example:animals\"");
        EntityPig pig = world.add(new EntityPig(world), 2);
        bee.setPollinationCooldown(0);
        BeePollinationGoal goal = new BeePollinationGoal(bee);
        assertFalse(goal.shouldExecute());
        assertFalse(goal.shouldContinueExecuting());
        assertFalse(goal.assignEntityFlower(pig));
        goal.startExecuting();
        goal.updateTask();
        goal.resetTask();
        assertFalse(bee.isPollinating());
        assertFalse(bee.hasNectar());
        assertNull(world.navigationTarget);
    }

    @Test public void explicitModernAndResolvedTagIdsCanSelectNativeFfdBee() {
        EntityFlowerTags.bindServerSnapshot(() -> tagsWith(FFDEntities.BEE_ID));
        JsonParser parser = new JsonParser();
        BeeSelector tag = BeeSelector.read(parser.parse("\"#example:animals\""), null);
        BeeSelector explicit = BeeSelector.read(parser.parse("\"minecraft:bee\""), null);
        assertTrue(EntityFlowerTags.matches(tag, FFDEntities.BEE_ID));
        assertTrue(EntityFlowerTags.matches(explicit, FFDEntities.BEE_ID));
        assertFalse(EntityFlowerTags.matches(explicit, new ResourceLocation("minecraft", "bee")));
        assertFalse(EntityFlowerTags.matches(tag, PIG));
        assertFalse(EntityFlowerTags.matches(tag, null));
    }

    private static Map<ResourceLocation, Set<ResourceLocation>> tagsWith(ResourceLocation type) {
        return Collections.singletonMap(ANIMALS, Collections.singleton(type));
    }

    private static BeePollinationGoal start(EntityResourcefulBee bee) {
        bee.setPollinationCooldown(0); // Controlled goal entry, not a living-tick simulation.
        bee.ticksExisted = 5;
        bee.getRNG().setSeed(0);
        BeePollinationGoal goal = pollinationGoal(bee);
        assertTrue(goal.shouldExecute());
        goal.startExecuting();
        return goal;
    }

    private static BeePollinationGoal pollinationGoal(EntityResourcefulBee bee) {
        return bee.tasks.taskEntries.stream().map(entry -> entry.action)
                .filter(BeePollinationGoal.class::isInstance).map(BeePollinationGoal.class::cast)
                .findFirst().orElseThrow(AssertionError::new);
    }

    private static void update(EntityResourcefulBee bee, BeePollinationGoal goal) {
        goal.updateTask();
        bee.ticksExisted += 2; // The next due age, without ticking the rest of the entity.
    }

    private static void updateAt(EntityResourcefulBee bee, BeePollinationGoal goal, int age) {
        bee.ticksExisted = age;
        goal.updateTask();
    }

    private static int goalInt(BeePollinationGoal goal, String name) {
        try {
            Field field = BeePollinationGoal.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.getInt(goal);
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }

    private static void assertOrder(EntityResourcefulBee bee, BeePollinationGoal goal, @Nullable BlockPos saved, int id) {
        assertEquals("Saved flower", saved, bee.getFlowerPos());
        assertEquals("Known flower", saved, goal.knownFlower());
        assertEquals("Raw runtime ID", id, goalInt(goal, "entityFlower"));
    }

    private static void assertActiveWithoutDwell(EntityResourcefulBee bee, BeePollinationGoal goal) {
        assertTrue(bee.isPollinating());
        assertFalse(bee.hasNectar());
        assertEquals(0, bee.pollinationCooldown());
        assertEquals(0, goalInt(goal, "pollinationTicks"));
    }

    private static void assertInitialNavigation(TestWorld world, BlockPos saved) {
        assertEquals(1, world.navigationRequests);
        assertEquals(new Vec3d(saved.getX() + 0.5D, saved.getY() + 0.5D, saved.getZ() + 0.5D), world.navigationTarget);
    }

    private static void markMoveHelper(EntityResourcefulBee bee) {
        bee.getMoveHelper().setMoveTo(MOVE_SENTINEL.x, MOVE_SENTINEL.y, MOVE_SENTINEL.z, 1D);
    }

    private static void assertNoDirectMovement(EntityResourcefulBee bee) {
        assertEquals(MOVE_SENTINEL, new Vec3d(bee.getMoveHelper().getX(), bee.getMoveHelper().getY(), bee.getMoveHelper().getZ()));
    }

    private static EntityResourcefulBee bee(TestWorld world, String selector) {
        JsonObject raw = new JsonParser().parse("{\"resourcefulbees:core/v1\":{\"entityFlower\":" + selector
                + "},\"resourcefulbees:rendering/v1\":{\"texture\":\"test/bee\"}}").getAsJsonObject();
        BeeDefinition definition = BeeDefinition.decode(defaults, new ResourceLocation("test", "flower_bee"), raw);
        EntityResourcefulBee bee = new EntityResourcefulBee(world, definition) {
            @Override protected PathNavigate createNavigator(World world) {
                return new PathNavigateFlying(this, world) {
                    @Override public boolean tryMoveToXYZ(double x, double y, double z, double speed) {
                        TestWorld test = (TestWorld) world;
                        test.navigationTarget = new Vec3d(x, y, z);
                        ++test.navigationRequests;
                        return false; // Observe path requests without ticking the navigator or move helper.
                    }
                };
            }
        };
        bee.setPosition(0.5, 64, 0.5);
        return bee;
    }

    private static final class TestWorld extends World {
        private final Map<Integer, Entity> loaded = new LinkedHashMap<>();
        private Vec3d navigationTarget;
        private int navigationRequests;

        TestWorld(boolean remote) {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "entity-flower"),
                    new WorldProviderSurface(), new Profiler(), remote);
            provider.setWorld(this);
        }

        <T extends Entity> T add(T entity, double x) {
            entity.setPosition(x, 64, 0.5);
            loaded.put(entity.getEntityId(), entity);
            return entity;
        }

        @Override public List<Entity> getEntitiesInAABBexcluding(@Nullable Entity except, AxisAlignedBB box,
                                                                  @Nullable Predicate<? super Entity> filter) {
            List<Entity> result = new ArrayList<>();
            for (Entity entity : loaded.values()) {
                if (entity != except && entity.getEntityBoundingBox().intersects(box)
                        && (filter == null || filter.apply(entity))) result.add(entity);
            }
            return result;
        }

        @Override public Entity getEntityByID(int id) { return loaded.get(id); }
        @Override public IBlockState getBlockState(BlockPos pos) { return POPPY.equals(pos) ? Blocks.RED_FLOWER.getDefaultState() : Blocks.AIR.getDefaultState(); }
        @Override public boolean isBlockLoaded(BlockPos pos, boolean allowEmpty) { return Math.abs(pos.getX()) < 32; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
