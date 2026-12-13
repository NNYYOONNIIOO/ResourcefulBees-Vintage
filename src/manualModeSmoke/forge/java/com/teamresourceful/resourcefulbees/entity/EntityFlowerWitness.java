package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityMoveHelper;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Steps the installed goal at controlled entity ages while the real integrated level indexes its targets. */
final class EntityFlowerWitness {
    static final String PREFIX = "entity-flower ";
    private static final Field ELAPSED = field("elapsed"), DWELL = field("pollinationTicks"), TARGET = field("entityFlower");
    private static final Field LEGACY_CACHE = optionalField("manualEntityFlowerPos");
    private static final double SENTINEL = -7654.25D;
    private final Map<String, Object> frames = new LinkedHashMap<>();
    private final WorldServer world;
    private final EntityPlayerMP player;
    private final BlockPos origin, firstPos, secondPos, movedPos;
    private final EntityResourcefulBee bee;
    private final BeePollinationGoal goal;
    private final EntityPig first;
    private EntityPig second;

    static void run(WorldServer world, EntityPlayerMP player, BlockPos origin, boolean manual, List<String> rows) throws Exception {
        EntityFlowerWitness visit = new EntityFlowerWitness(world, player, origin);
        try {
            visit.visit();
        } finally {
            visit.cleanUp();
        }
        EntityFlowerWitness removal = new EntityFlowerWitness(world, player, origin.up(16));
        try {
            removal.removed();
            visit.frames.putAll(removal.frames);
        } finally {
            removal.cleanUp();
        }
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("mode", manual ? "manual" : "default");
        trace.put("frames", visit.frames);
        rows.add(PREFIX + new Gson().toJson(trace));
    }

    private EntityFlowerWitness(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        this.world = world;
        this.player = player;
        this.origin = origin;
        firstPos = origin.east(2);
        secondPos = origin.add(3, 0, 2);
        movedPos = secondPos.south(1);
        bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id("manual_mode_entity_bee"), world);
        require(bee != null && bee.usesEntityFlowers(), "Missing registered entity-flower bee");
        goal = bee.tasks.taskEntries.stream().map(entry -> entry.action).filter(BeePollinationGoal.class::isInstance)
                .map(BeePollinationGoal.class::cast).findFirst().orElseThrow(AssertionError::new);
        bee.enablePersistence();
        spawn(bee, origin);
        first = pig(firstPos);
    }

    private void search() {
        bee.ticksExisted = 5;
        // The real FFD constructor seeds an independent flower-search cooldown. This controlled
        // witness starts after that cooldown, as in the 26.3 entity-flower comparison.
        bee.setPollinationCooldown(0);
        bee.getRNG().setSeed(0L);
        require(goal.shouldExecute(), "Entity selector did not naturally find the first target");
        goal.startExecuting();
        require(bee.isPollinating(), "Entity visit did not start");
    }

    private void visit() throws Exception {
        search();
        record("search", false);
        near(first);
        boolean motion = false;
        for (int age = 5; age <= 15; age += 2) motion |= update(age);
        record("before-order", motion);

        second = pig(secondPos);
        ItemHoneyDipper dipper = HoneyPotContent.DIPPER;
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(dipper));
        require(dipper.itemInteractionForEntity(player.getHeldItemMainhand(), player, bee, EnumHand.MAIN_HAND)
                && bee.getUniqueID().equals(ItemHoneyDipper.selectedId(player.getHeldItemMainhand())), "Entity Dipper selection failed");
        require(dipper.itemInteractionForEntity(player.getHeldItemMainhand(), player, second, EnumHand.MAIN_HAND)
                && ItemHoneyDipper.selectedId(player.getHeldItemMainhand()) == null, "Entity Dipper assignment failed");
        record("order", false);

        position(second, movedPos);
        near(second);
        record("off-cadence", update(17));
        record("on-cadence", update(25));
        position(bee, origin.west(6)); // Do not allow hundreds of legacy dwell ticks to hide the timeout.
        advanceTo(600, "update-600");
        advanceTo(601, "update-601");
        // Check at the next eligible selector age, not back-to-back with the update on the same tick.
        bee.ticksExisted += 2;
        if (!goal.shouldContinueExecuting()) goal.resetTask();
        record("after-stop", false);
    }

    private void advanceTo(int count, String label) throws Exception {
        boolean motion = false;
        for (int tries = 0; tries < count * 2 && ELAPSED.getInt(goal) < count; ++tries) {
            motion = update(bee.ticksExisted + 2);
        }
        require(ELAPSED.getInt(goal) == count, "Did not reach entity goal update " + count);
        record(label, motion);
    }

    private void removed() throws Exception {
        search();
        // Compare loss of the world lookup, not a pig still indexed during its death animation.
        world.removeEntityDangerously(first);
        require(world.getEntityByID(first.getEntityId()) == null, "Removed target is still indexed");
        record("dead-before-check", false);
        require(!goal.shouldContinueExecuting(), "A missing entity should not keep the goal running");
        record("dead-after-check", false);
    }

    private boolean update(int age) {
        bee.ticksExisted = age;
        EntityMoveHelper move = bee.getMoveHelper();
        move.setMoveTo(SENTINEL, bee.posY, bee.posZ, 0.5D);
        goal.updateTask();
        return move.getX() != SENTINEL;
    }

    private void record(String label, boolean movement) throws Exception {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("elapsed", ELAPSED.getInt(goal));
        row.put("dwell", DWELL.getInt(goal));
        row.put("active", bee.isPollinating());
        row.put("nectar", bee.hasNectar());
        row.put("cooldown", bee.pollinationCooldown());
        row.put("saved", name(bee.getFlowerPos()));
        // Read the raw identity without allowing a lookup or a getter to drop it.
        Object target = TARGET.get(goal);
        int id = target instanceof Entity ? ((Entity) target).getEntityId() : target == null ? 0 : ((Number) target).intValue();
        row.put("target", id == 0 ? "none" : id == first.getEntityId() ? "first"
                : second != null && id == second.getEntityId() ? "second" : "other");
        row.put("movement", movement);
        if (LEGACY_CACHE != null) row.put("cached", name((BlockPos) LEGACY_CACHE.get(goal)));
        frames.put(label, row);
    }

    private String name(BlockPos pos) {
        return pos == null ? "none" : pos.equals(firstPos) ? "first" : pos.equals(secondPos) ? "second"
                : pos.equals(movedPos) ? "moved" : "other";
    }

    private EntityPig pig(BlockPos pos) {
        EntityPig pig = new EntityPig(world);
        spawn(pig, pos);
        return pig;
    }

    private void spawn(Entity entity, BlockPos pos) {
        entity.setNoGravity(true);
        position(entity, pos);
        require(world.spawnEntity(entity) && world.getEntityByID(entity.getEntityId()) == entity, "Could not index " + entity);
    }

    private void near(EntityPig pig) {
        bee.setPosition(pig.posX, pig.getEntityBoundingBox().maxY + 0.4D, pig.posZ);
    }

    private static void position(Entity entity, BlockPos pos) {
        entity.setPosition(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 0.5D);
    }

    private void cleanUp() {
        player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        if (second != null && !second.isDead) world.removeEntityDangerously(second);
        if (!first.isDead) world.removeEntityDangerously(first);
        world.removeEntityDangerously(bee);
    }

    private static Field field(String name) {
        Field field = optionalField(name);
        if (field == null) throw new IllegalStateException("Missing goal witness field " + name);
        return field;
    }

    private static Field optionalField(String name) {
        try {
            Field field = BeePollinationGoal.class.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException error) {
            return null;
        }
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
