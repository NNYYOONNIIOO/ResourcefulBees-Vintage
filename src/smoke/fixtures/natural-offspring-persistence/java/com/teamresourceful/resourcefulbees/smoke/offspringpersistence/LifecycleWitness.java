package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BroodSnapshot.*;

/** Tracks the original, still-AI-enabled brood through every remaining server/world/entity tick after reopen. */
final class LifecycleWitness {
    private final MinecraftServer server;
    private final Map<String, Stage> stages = new LinkedHashMap<>();
    private final Observed report;

    LifecycleWitness(WorldServer world, EntityPlayerMP player, BroodSnapshot start,
                     Map<String, Integer> configured, Observed report) {
        server = world.getMinecraftServer();
        this.report = report;
        report.startWorldTick = start.worldTick;
        report.startServerTick = server.getTickCounter();
        for (String role : new String[]{COAL, SKELETON, WITHER}) {
            Bee loaded = start.bees.get(role);
            Entity entity = world.getEntityFromUuid(UUID.fromString(loaded.uuid));
            require(entity instanceof EntityResourcefulBee, "Lifecycle must use the original loaded brood: " + role);
            int initial = configured.get(role);
            require(initial == (WITHER.equals(role) ? -24000 : 6000), "Wrong stock lifetime: " + role);
            Stage stage = new Stage((EntityResourcefulBee) entity, loaded, initial);
            stages.put(role, stage);
            report.brood.put(role, stage.steps);
        }
        buildFlightRoom(world, player);
        // Weather and creature spawning were already disabled by the writer. This is a private empty room;
        // skipping random terrain updates does not change either age path or any bee AI task.
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        scheduleNextBatch();
    }

    boolean observe(WorldServer world, EntityPlayerMP player) {
        long elapsed = world.getTotalWorldTime() - report.startWorldTick;
        require(elapsed == report.worldTicks + 1 && server.getTickCounter() - report.startServerTick == elapsed,
                "Lifecycle skipped a stock server/world tick");
        report.worldTicks = (int) elapsed;
        for (Map.Entry<String, Stage> entry : stages.entrySet()) {
            entry.getValue().observe(world, player, entry.getKey(), report.worldTicks);
        }
        if (report.worldTicks == stages.get(WITHER).steps.remainingTicks) {
            for (Stage stage : stages.values()) {
                require(stage.steps.atBoundary != null && stage.steps.atBoundary.bee.feedCount == 0
                                && stage.steps.afterFood.feedCount == 1 && stage.steps.totalAgeTicks == Math.abs(stage.steps.configuredAge)
                                && stage.steps.airborneMovementTicks > 0,
                        "Lifecycle did not mature/cool down or move an active bee");
            }
            restorePacing();
            report.completed = true;
            return true;
        }
        if (report.worldTicks % 6000 == 0) {
            FMLLog.log.info("[offspring persistence] Full lifecycle progress: {} loaded ticks", report.worldTicks);
        }
        scheduleNextBatch();
        return false;
    }

    private void buildFlightRoom(WorldServer world, EntityPlayerMP player) {
        // Enclose the loaded positions rather than moving any bee, modifying age, or replacing flight/AI.
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (Stage stage : stages.values()) {
            EntityResourcefulBee bee = stage.bee;
            BlockPos feet = new BlockPos(bee.posX, bee.posY, bee.posZ);
            minX = Math.min(minX, feet.getX() - 5);
            minY = Math.min(minY, feet.getY() - 3);
            minZ = Math.min(minZ, feet.getZ() - 5);
            maxX = Math.max(maxX, feet.getX() + 5);
            maxY = Math.max(maxY, feet.getY() + 5);
            maxZ = Math.max(maxZ, feet.getZ() + 5);
        }
        double radiusSq = Math.pow((maxX - minX) * 0.5D, 2) + Math.pow(maxY - minY + 2D, 2)
                + Math.pow((maxZ - minZ) * 0.5D, 2);
        require(minY > 3 && maxY + 3 < world.getHeight() && radiusSq < 30D * 30D,
                "Brood did not reopen within one enclosed flight room");
        report.room = new int[]{minX, minY, minZ, maxX, maxY, maxZ};
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
            for (int y = minY; y <= maxY; y++) {
                if (x == minX || x == maxX || y == minY || y == maxY || z == minZ || z == maxZ) {
                    world.setBlockState(cursor.setPos(x, y, z), Blocks.GLASS.getDefaultState(), 2);
                }
            }
        }
        require(player.capabilities.isCreativeMode, "Expected the ordinary private creative host");
        player.capabilities.isFlying = true;
        player.sendPlayerAbilities();
        player.connection.setPlayerLocation((minX + maxX + 1D) * 0.5D, maxY + 2D, (minZ + maxZ + 1D) * 0.5D, 0F, 50F);
    }

    private void scheduleNextBatch() {
        // Backdate only the private server's wall-clock pacing field, so its unchanged run() loop
        // queues a new batch of actual ticks. Don't call tick recursively or change world time/entity age.
        setPacingClock(MinecraftServer.getCurrentTimeMillis() - 800L);
    }

    void restorePacing() { setPacingClock(MinecraftServer.getCurrentTimeMillis()); }

    private void setPacingClock(long time) {
        try {
            PacingField.CLOCK.setLong(server, time);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException("Could not pace stock server tick batches", error);
        }
    }

    private static final class PacingField {
        private static final Field CLOCK = ObfuscationReflectionHelper.findField(MinecraftServer.class, "field_175591_ab");
    }

    static final class Observed {
        boolean completed;
        long startWorldTick;
        int startServerTick, worldTicks;
        int[] room;
        final Map<String, Steps> brood = new LinkedHashMap<>();
    }

    static final class ClientSize {
        final String uuid;
        final float width, height;
        final boolean child;

        ClientSize(EntityResourcefulBee bee) {
            uuid = bee.getUniqueID().toString();
            child = bee.isChild();
            width = bee.width;
            height = bee.height;
        }
    }

    private static final class Stage {
        final EntityResourcefulBee bee;
        final Steps steps;
        double x, y, z;

        Stage(EntityResourcefulBee bee, Bee start, int configuredAge) {
            this.bee = bee;
            steps = new Steps(start, configuredAge);
            x = bee.posX;
            y = bee.posY;
            z = bee.posZ;
        }

        void observe(WorldServer world, EntityPlayerMP player, String role, int elapsed) {
            require(bee.isEntityAlive() && !bee.isAIDisabled() && world.getEntityFromUuid(bee.getUniqueID()) == bee
                            && bee.ticksExisted - steps.start.ticksExisted == elapsed,
                    "Lost the live ticking brood member: " + role + " at " + elapsed);
            int expectedAge = steps.start.age < 0 ? Math.min(0, steps.start.age + elapsed)
                    : Math.max(0, steps.start.age - elapsed);
            require(bee.getGrowingAge() == expectedAge && bee.isChild() == (expectedAge < 0),
                    "Wrong lifecycle age " + bee.getGrowingAge() + " vs " + expectedAge + " for " + role + " at " + elapsed);
            double dx = bee.posX - x, dy = bee.posY - y, dz = bee.posZ - z;
            steps.distanceMoved += Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (!bee.onGround && Math.abs(dy) > 0.0001D) steps.airborneMovementTicks++;
            x = bee.posX;
            y = bee.posY;
            z = bee.posZ;
            if (elapsed == steps.remainingTicks - 1) {
                steps.beforeBoundary = new Point(bee, elapsed);
                if (!bee.isChild()) {
                    steps.lastCooldownInteraction = feed(player, role).name();
                    require("PASS".equals(steps.lastCooldownInteraction) && bee.getFeedCount() == 0 && !bee.isInLove(),
                            "Parent accepted food before the complete cooldown: " + role);
                }
            } else if (elapsed == steps.remainingTicks) {
                steps.atBoundary = new Point(bee, elapsed);
                steps.atBoundary.bee.expectAfter(steps.start, elapsed, "Full lifecycle " + role);
                steps.totalAgeTicks = Math.abs(steps.configuredAge) - Math.abs(steps.start.age) + elapsed;
                if (WITHER.equals(role)) {
                    require(steps.beforeBoundary.bee.age == -1
                                    && Math.abs(steps.atBoundary.width - 2F * steps.beforeBoundary.width) < 1.0E-5F
                                    && Math.abs(steps.atBoundary.height - 2F * steps.beforeBoundary.height) < 1.0E-5F,
                            "Full natural maturity did not grow the juvenile dimensions");
                }
                steps.firstAdultInteraction = feed(player, role).name();
                steps.afterFood = Bee.live(bee);
                require("SUCCESS".equals(steps.firstAdultInteraction) && steps.afterFood.feedCount == 1
                                && steps.afterFood.inLove == 0, "Normal adult feeding did not resume at age zero: " + role);
            }
        }

        private EnumActionResult feed(EntityPlayerMP player, String role) {
            ItemStack held = player.getHeldItemMainhand();
            try {
                player.setHeldItem(EnumHand.MAIN_HAND, WITHER.equals(role) ? new ItemStack(Items.ROTTEN_FLESH)
                        : new ItemStack(Blocks.RED_FLOWER, 1, 0));
                return player.interactOn(bee, EnumHand.MAIN_HAND);
            } finally {
                player.setHeldItem(EnumHand.MAIN_HAND, held);
            }
        }
    }

    static final class Steps {
        final Bee start;
        final int configuredAge, remainingTicks;
        int totalAgeTicks, airborneMovementTicks;
        double distanceMoved;
        Point beforeBoundary, atBoundary;
        String lastCooldownInteraction, firstAdultInteraction;
        Bee afterFood;

        Steps(Bee start, int age) {
            this.start = start;
            configuredAge = age;
            remainingTicks = Math.abs(start.age);
            require(remainingTicks > 1 && Math.signum(start.age) == Math.signum(age)
                            && remainingTicks < Math.abs(age), "Expected incomplete naturally ticking age after reopen");
        }
    }

    static final class Point {
        final Bee bee;
        final int elapsed;
        final float width, height;
        final double[] position;

        Point(EntityResourcefulBee entity, int elapsed) {
            this.elapsed = elapsed;
            bee = Bee.live(entity);
            width = entity.width;
            height = entity.height;
            position = new double[]{entity.posX, entity.posY, entity.posZ};
        }
    }
}
