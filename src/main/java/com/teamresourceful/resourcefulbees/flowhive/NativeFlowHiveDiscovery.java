package com.teamresourceful.resourcefulbees.flowhive;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Adds a Flow Hive candidate to the pinned FFD locator, not to its travel or hive-validity checks. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class NativeFlowHiveDiscovery {
    private static final int RADIUS = 20; // 26.3 BEE_HOME range and FFD's native locator range.
    private static final String LOCATOR = EntityBee.class.getName() + "$BeeLocateHiveGoal";

    private NativeFlowHiveDiscovery() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void addFlowHiveCandidate(EntityJoinWorldEvent event) {
        if (!(event.getWorld() instanceof WorldServer) || event.getEntity().getClass() != EntityBee.class) return;
        EntityBee bee = (EntityBee) event.getEntity();
        EntityAITasks tasks = bee.tasks;
        List<EntityAITasks.EntityAITaskEntry> ordered = new ArrayList<>(tasks.taskEntries);
        for (int i = 0; i < ordered.size(); i++) {
            EntityAITasks.EntityAITaskEntry entry = ordered.get(i);
            if (entry.using || !LOCATOR.equals(entry.action.getClass().getName())) continue;
            List<BlockPos> blacklist = Blacklist.forBee(bee);
            if (blacklist == null) return; // If the pinned private fields change, leave the native goal alone.
            // Preserve iteration order as well as priority; Forge's 1.12 selector starts goals in set order.
            ordered.set(i, tasks.new EntityAITaskEntry(entry.priority, new LocateHive(bee, entry.action, blacklist)));
            tasks.taskEntries.clear();
            tasks.taskEntries.addAll(ordered);
            return;
        }
    }

    private static final class LocateHive extends EntityAIBase {
        private final EntityBee bee;
        private final EntityAIBase nativeGoal;
        private final List<BlockPos> blacklist;

        private LocateHive(EntityBee bee, EntityAIBase nativeGoal, List<BlockPos> blacklist) {
            this.bee = bee;
            this.nativeGoal = nativeGoal;
            this.blacklist = blacklist;
            setMutexBits(nativeGoal.getMutexBits());
        }

        @Override public boolean shouldExecute() { return nativeGoal.shouldExecute(); }
        @Override public boolean shouldContinueExecuting() { return nativeGoal.shouldContinueExecuting(); }
        @Override public boolean isInterruptible() { return nativeGoal.isInterruptible(); }
        @Override public void resetTask() { nativeGoal.resetTask(); }
        @Override public void updateTask() { nativeGoal.updateTask(); }

        @Override public void startExecuting() {
            // The locator itself still requires the native bee to be ready to return.
            if (!(bee.world instanceof WorldServer)) {
                nativeGoal.startExecuting();
                return;
            }
            List<BlockPos> previous = blacklist.isEmpty() ? Collections.emptyList() : new ArrayList<>(blacklist);
            nativeGoal.startExecuting(); // Keep FFD's readiness, retry timer, and native hive filters.
            BlockPos nativeHome = bee.getHivePos();
            boolean reset = !previous.isEmpty() && blacklist.isEmpty();
            WorldServer world = (WorldServer) bee.world;
            BlockPos origin = bee.getPosition();
            BlockPos flow = nearestFlowHive(world, origin, reset ? null : nativeHome, previous);
            if (flow != null) {
                // FFD only saw its own candidates. Do not forget failed targets if an untried
                // Flow Hive was available, even if FFD already took its native fallback.
                if (reset) blacklist.addAll(previous);
            } else if (reset) {
                flow = nearestFlowHive(world, origin, nativeHome, Collections.emptyList());
            }
            if (flow != null) bee.setHivePos(flow);
        }
    }

    @Nullable private static BlockPos nearestFlowHive(WorldServer world, BlockPos origin,
                                                     @Nullable BlockPos nativeHome, List<BlockPos> excluded) {
        double bestDistance = nativeHome == null ? Double.POSITIVE_INFINITY : origin.distanceSq(nativeHome);
        BlockPos best = null;
        int minX = (origin.getX() - RADIUS) >> 4, maxX = (origin.getX() + RADIUS) >> 4;
        int minZ = (origin.getZ() - RADIUS) >> 4, maxZ = (origin.getZ() + RADIUS) >> 4;
        // Inspect only existing tiles. Even getLoadedChunk(x, z) can clear the unload flag in 1.12.
        for (Chunk chunk : world.getChunkProvider().getLoadedChunks()) {
            if (chunk.x < minX || chunk.x > maxX || chunk.z < minZ || chunk.z > maxZ) continue;
            for (TileEntity tile : chunk.getTileEntityMap().values()) {
                if (!(tile instanceof TileFlowHive) || tile.isInvalid() || !((TileFlowHive) tile).canEnter()) continue;
                BlockPos pos = tile.getPos();
                double distance = origin.distanceSq(pos);
                if (distance > RADIUS * RADIUS || distance >= bestDistance || excluded.contains(pos)) continue;
                bestDistance = distance; // Keep the native result on a distance tie.
                best = pos;
            }
        }
        return best;
    }

    private static final class Blacklist {
        private static final Field TRAVEL = readableField(EntityBee.class, "goToHiveGoal");
        private static final Field TARGETS = TRAVEL == null ? null : readableField(TRAVEL.getType(), "blacklistedTargets");

        @SuppressWarnings("unchecked")
        @Nullable private static List<BlockPos> forBee(EntityBee bee) {
            if (TARGETS == null) return null;
            try {
                Object travel = TRAVEL.get(bee);
                Object targets = travel == null ? null : TARGETS.get(travel);
                return targets instanceof List ? (List<BlockPos>) targets : null;
            } catch (IllegalAccessException failure) {
                FMLLog.log.warn("Cannot read the pinned FFD bee blacklist; keeping native-only hive discovery", failure);
                return null;
            }
        }

        @Nullable private static Field readableField(Class<?> owner, String name) {
            try {
                Field field = owner.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException | SecurityException failure) {
                FMLLog.log.warn("Cannot access FFD bee field {}; keeping native-only hive discovery", name, failure);
                return null;
            }
        }
    }
}
