package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A dedicated stock-Forge counterpart to the two 26.3 anchor24 journeys (not the nectar/nest acceptance test). */
final class RetargetJourneyForgeWitness {
    private static final long SEED = 109L;
    private static final int COOLDOWN = 24, HORIZON = 1749, FIRST_ID = 100000;
    private static final String[] CASES = {"even_id", "odd_id"};
    private static final BlockPos CENTER = new BlockPos(969, 66, 26);
    private static final BlockPos FIRST = CENTER.add(2, -1, 0), SECOND = CENTER.add(0, -1, 3);
    private static final BlockPos HOME = CENTER.add(-4, -1, 2);
    private static final Gson JSON = new GsonBuilder().serializeNulls().create();
    private static final Field DWELL = field(BeePollinationGoal.class, "pollinationTicks");
    private static final Field ELAPSED = field(BeePollinationGoal.class, "elapsed");
    private static final Field ROUTE = field(BeePathNavigation.class, "routeTarget");

    private final WorldServer world;
    private final EntityPlayerMP operator;
    private final List<String> rows;
    private int index, tick, retargetTick, cooldownTick, replacementTick, firstDwellTick, clearTick, stoppedTick, peakDwell;
    private long initialWorldTick;
    private EntityResourcefulBee bee;
    private BeePollinationGoal pollination;
    private Path lastPath;
    private boolean finishedCase;

    RetargetJourneyForgeWitness(WorldServer world, EntityPlayerMP operator, List<String> rows) {
        this.world = world;
        this.operator = operator;
        this.rows = rows;
        for (int x = -16; x <= 16; ++x) for (int z = -16; z <= 16; ++z) {
            place(CENTER.add(x, -1, z), Blocks.STONE.getDefaultState());
        }
        place(FIRST, Blocks.COAL_BLOCK.getDefaultState());
        place(SECOND, Blocks.COAL_BLOCK.getDefaultState());
        place(HOME, PortContent.nest(NestMaterial.OAK, HiveTier.ONE).getDefaultState()
                .withProperty(BlockResourcefulNest.FACING, EnumFacing.EAST));
        // Static leftovers from the original natural batch. No unrelated boundary checks or other subjects.
        place(CENTER.add(5, -1, 0), FFDBlocks.BEE_NEST.getDefaultState());
        place(CENTER.add(48, -1, 0), FFDBlocks.BEE_NEST.getDefaultState());
        place(CENTER.add(0, 0, 2), Blocks.RED_FLOWER.getDefaultState());
        require(world.isAirBlock(CENTER) && world.isAirBlock(CENTER.down(2)), "Nonempty anchor before spawn");
        operator.connection.setPlayerLocation(967.5D, 66D, 27.5D, 0F, 0F);
        require(operator.getDistanceSqToCenter(CENTER) < 16D, "The Dipper operator is not by the arena");
        startCase();
    }

    private void startCase() {
        tick = retargetTick = cooldownTick = replacementTick = firstDwellTick = clearTick = stoppedTick = peakDwell = 0;
        lastPath = null;
        finishedCase = false;
        world.setWorldTime(6000L);
        world.getWorldInfo().setRaining(false);
        world.getWorldInfo().setThundering(false);
        world.getWorldInfo().setCleanWeatherTime(HORIZON);
        Entity registered = EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        require(registered instanceof EntityResourcefulBee, "No registered coal bee");
        bee = (EntityResourcefulBee) registered;
        int id = FIRST_ID + index;
        require(world.getEntityByID(id) == null, "Matched fixture entity ID is occupied: " + id);
        bee.setEntityId(id);
        bee.setPosition(969.5D, 66D, 26.5D); // The original journey uses setPosition on a newly constructed coal bee.
        bee.enablePersistence();
        require(world.spawnEntity(bee) && world.getEntityByID(id) == bee && bee.ticksExisted == 0 && !bee.hasNectar(),
                "Could not index a fresh matched bee");
        int constructorCooldown = bee.pollinationCooldown();
        require(constructorCooldown >= 20 && constructorCooldown <= 60, "Unexpected FFD constructor cooldown");
        bee.setPollinationCooldown(COOLDOWN);
        bee.getRNG().setSeed(SEED);
        // Deliberately keep the platform's stock spawn gravity, movement and collision state.
        pollination = bee.tasks.taskEntries.stream().map(entry -> entry.action).filter(BeePollinationGoal.class::isInstance)
                .map(BeePollinationGoal.class::cast).findFirst().orElseThrow(AssertionError::new);
        require(bee.tasks.taskEntries.stream().anyMatch(entry -> entry.action instanceof BeeWanderGoal), "Not the default coal goal list");
        order(FIRST);
        order(HOME);
        require(FIRST.equals(bee.getFlowerPos()) && HOME.equals(bee.getHivePos()) && bee.pollinationCooldown() == COOLDOWN,
                "Initial Dipper addresses or cooldown do not match the reference");
        initialWorldTick = world.getTotalWorldTime();
        record("initial");
    }

    boolean advance() {
        ++tick;
        if (!finishedCase) {
            require(!bee.isDead && bee.ticksExisted == tick && world.getTotalWorldTime() == initialWorldTick + tick,
                    "Missing real loaded entity tick for " + CASES[index] + ": expected " + tick + ", age " + bee.ticksExisted);
            record("tick");
            if (retargetTick == 0 && bee.isPollinating()) {
                require(FIRST.equals(bee.getFlowerPos()) && !bee.hasNectar(), "First Dipper visit not active");
                double x = bee.posX, y = bee.posY, z = bee.posZ, dx = bee.motionX, dy = bee.motionY, dz = bee.motionZ;
                order(SECOND);
                require(!bee.isPollinating() && SECOND.equals(bee.getFlowerPos()) && HOME.equals(bee.getHivePos()),
                        "The real Dipper did not stop/reassign the active visit");
                require(x == bee.posX && y == bee.posY && z == bee.posZ && dx == bee.motionX && dy == bee.motionY && dz == bee.motionZ,
                        "The retarget order itself moved the bee");
                retargetTick = tick;
                record("order");
            } else if (retargetTick != 0 && replacementTick == 0) {
                if (!bee.isPollinating() && cooldownTick == 0 && bee.pollinationCooldown() > 0) cooldownTick = tick;
                if (bee.isPollinating()) {
                    require(SECOND.equals(bee.getFlowerPos()), "The second visit did not honor the ordered block");
                    replacementTick = tick;
                }
            }
            if (replacementTick != 0 && stoppedTick == 0) {
                int dwell = (int) value(DWELL, pollination);
                peakDwell = Math.max(peakDwell, dwell);
                if (firstDwellTick == 0 && dwell > 0) firstDwellTick = tick;
                if (clearTick == 0 && bee.getFlowerPos() == null) clearTick = tick;
                if (!bee.isPollinating()) stoppedTick = tick;
            }
            if (bee.hasNectar()) {
                require(SECOND.equals(bee.getFlowerPos()) && replacementTick > retargetTick && stoppedTick == tick
                                && bee.getDistanceSqToCenter(SECOND.up()) < 4D,
                        "Nectar did not come from stopping at the replacement block");
                finishCase("nectar_at_replacement");
            } else if (tick == HORIZON) {
                finishCase(clearTick > 0 && stoppedTick > 0 ? "cleared_then_stopped" : "window_exhausted");
            }
        }
        if (index + 1 == CASES.length && finishedCase) {
            rows.add("RETARGET_JOURNEY_COMPLETE");
            return true;
        }
        // Same absolute coordinates and empty trial subject; the second case starts at the same horizon as on 26.3.
        if (tick == HORIZON) {
            ++index;
            startCase();
        }
        return false;
    }

    private void finishCase(String outcome) {
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("case", CASES[index]);
        summary.put("outcome", outcome);
        summary.put("firstOrderTick", retargetTick);
        summary.put("cooldownFirstTick", cooldownTick);
        summary.put("secondVisitTick", replacementTick);
        summary.put("firstDwellTick", firstDwellTick);
        summary.put("addressClearedTick", clearTick);
        summary.put("secondStoppedTick", stoppedTick);
        summary.put("peakDwell", peakDwell);
        summary.put("finalTick", tick);
        rows.add("RETARGET_JOURNEY_CASE " + JSON.toJson(summary));
        require(retargetTick > 0 && cooldownTick > retargetTick && replacementTick > cooldownTick,
                "No uninterrupted first visit, cooldown and second visit for " + CASES[index]);
        // This is a trajectory probe, not the existing natural batch's nectar/nest acceptance rule.
        require(!"window_exhausted".equals(outcome), "No replacement visit outcome by the observation horizon: " + CASES[index]);
        bee.setDead();
        operator.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        finishedCase = true;
    }

    private void order(BlockPos target) {
        ItemStack dipper = new ItemStack(HoneyPotContent.DIPPER);
        operator.setHeldItem(EnumHand.MAIN_HAND, dipper);
        require(HoneyPotContent.DIPPER.itemInteractionForEntity(dipper, operator, bee, EnumHand.MAIN_HAND), "Dipper select");
        require(HoneyPotContent.DIPPER.onItemUse(operator, world, target, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, .5F, .5F)
                == EnumActionResult.SUCCESS, "Dipper order at " + target);
    }

    private void record(String phase) {
        Map<String, Object> frame = new LinkedHashMap<>();
        Path path = bee.getNavigator().getPath();
        frame.put("case", CASES[index]);
        frame.put("phase", phase);
        frame.put("tick", tick);
        frame.put("id", bee.getEntityId());
        frame.put("age", bee.ticksExisted);
        frame.put("worldTick", world.getTotalWorldTime());
        frame.put("pos", new double[]{bee.posX, bee.posY, bee.posZ});
        frame.put("motion", new double[]{bee.motionX, bee.motionY, bee.motionZ});
        frame.put("yaw", bee.rotationYaw);
        frame.put("pitch", bee.rotationPitch);
        frame.put("headYaw", bee.getRotationYawHead());
        frame.put("onGround", bee.onGround);
        frame.put("verticalCollision", bee.collidedVertically);
        frame.put("horizontalCollision", bee.collidedHorizontally);
        frame.put("noGravity", bee.hasNoGravity());
        frame.put("visiting", bee.isPollinating());
        frame.put("nectar", bee.hasNectar());
        frame.put("cooldown", bee.pollinationCooldown());
        frame.put("flower", xyz(bee.getFlowerPos()));
        frame.put("home", xyz(bee.getHivePos()));
        frame.put("dwell", value(DWELL, pollination));
        frame.put("elapsed", value(ELAPSED, pollination));
        frame.put("pathTarget", path == null ? null : xyz((BlockPos) value(ROUTE, bee.getNavigator())));
        frame.put("pathIndex", path == null ? null : path.getCurrentPathIndex());
        frame.put("pathLength", path == null ? null : path.getCurrentPathLength());
        frame.put("pathDone", path == null ? null : path.isFinished());
        if (path != null && path != lastPath) {
            List<int[]> nodes = new ArrayList<>();
            for (int i = 0; i < path.getCurrentPathLength(); ++i) {
                PathPoint node = path.getPathPointFromIndex(i);
                nodes.add(new int[]{node.x, node.y, node.z});
            }
            frame.put("pathNodesOnReplacement", nodes);
        }
        lastPath = path;
        frame.put("moveGoal", bee.tasks.taskEntries.stream().filter(entry -> entry.using && (entry.action.getMutexBits() & 1) != 0)
                .map(entry -> entry.action.getClass().getSimpleName()).findFirst().orElse(null));
        rows.add("RETARGET_JOURNEY " + JSON.toJson(frame));
    }

    private void place(BlockPos pos, IBlockState block) {
        world.setBlockState(pos, block, 2);
        require(world.getBlockState(pos) == block, "Could not place scene block at " + pos);
    }
    private static int[] xyz(BlockPos pos) { return pos == null ? null : new int[]{pos.getX(), pos.getY(), pos.getZ()}; }
    private static Field field(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException error) { throw new IllegalStateException(error); }
    }
    private static Object value(Field field, Object owner) {
        try { return field.get(owner); }
        catch (IllegalAccessException error) { throw new IllegalStateException(error); }
    }
    private static void require(boolean condition, String reason) { if (!condition) throw new AssertionError(reason); }
}
