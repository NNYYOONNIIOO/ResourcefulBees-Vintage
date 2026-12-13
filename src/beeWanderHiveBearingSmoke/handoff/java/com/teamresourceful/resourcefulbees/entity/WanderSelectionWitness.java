package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.pathfinding.Path;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.pathfinding.PathPoint;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import xy177.farmersfuturedelight.common.block.BlockBeehive;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.tile.TileEntityBeehive;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Stock sidecar entry for the existing --wander-selection dispatch (not the R62 selection witness). */
final class WanderSelectionWitness {
    static final String PREFIX = "WANDER_HANDOFF " ;
    static final BlockPos HOME = new BlockPos(0, 0, -6);
    static final BlockPos BAIT = new BlockPos(5, 0, 0);
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();
    private static final int RADIUS = 16;
    private static final int FLAGS = 2 | 16;
    private static final int ENTITY_ID = 100000;

    static void run(WorldServer world, BlockPos start, List<String> rows) {
        check(world.provider.getDimension() == 0 && world.getWorldInfo().getTerrainType() == WorldType.FLAT,
                "Expected the controlled integrated overworld pad");
        check(world.playerEntities.size() == 1 && world.playerEntities.get(0) instanceof EntityPlayerMP,
                "Expected one real integrated player");
        EntityPlayerMP player = (EntityPlayerMP) world.playerEntities.get(0);
        BlockPos base = new BlockPos((start.getX() & ~15) + 8, start.getY(), (start.getZ() & ~15) + 8);
        preparePad(world, base);
        BlockPos bait = base.add(BAIT);
        player.connection.setPlayerLocation(bait.getX() + 0.5D, bait.getY(), bait.getZ() + 0.5D, 0, 0);
        rows.add(PREFIX + "HEADER " + GSON.toJson(fields("fixture", "flat_pad_split_living_step",
                "dimension", world.provider.getDimension(), "base", point(base), "species", PortContent.COAL_BEE.toString(),
                "seed", 0, "entity_id", ENTITY_ID)));
        for (boolean tempt : new boolean[] {false, true}) {
            EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
            check(bee != null && PortContent.COAL_BEE.equals(EntityList.getKey(bee)), "Coal bee not created by its Forge registration");
            Runnable placeHive = () -> {
                BlockPos home = base.add(HOME);
                check(world.setBlockState(home, FFDBlocks.BEE_NEST.getDefaultState()
                        .withProperty(BlockBeehive.FACING, EnumFacing.NORTH), FLAGS), "Cannot place the native FFD nest");
                check(world.getTileEntity(home) instanceof TileEntityBeehive, "Missing native FFD nest tile");
            };
            rows.add(row(bee, base, player, tempt, placeHive));
            if (!tempt) check(world.setBlockState(base.add(HOME), Blocks.AIR.getDefaultState(), FLAGS), "Cannot reset the pad");
        }
        rows.add(PREFIX + "COMPLETE");
    }

    private static void preparePad(World world, BlockPos base) {
        for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z)
            world.getChunkFromBlockCoords(base.add(16 * x, 0, 16 * z));
        for (int x = -RADIUS; x <= RADIUS; ++x) for (int z = -RADIUS; z <= RADIUS; ++z) {
            BlockPos at = base.add(x, 0, z);
            BlockPos floor = at.down();
            world.setBlockState(floor, Blocks.STONE.getDefaultState(), FLAGS);
            check(world.getBlockState(floor).getBlock() == Blocks.STONE, "Missing pad floor at " + floor);
            for (int y = -8; y <= 8; ++y) if (y != -1)
                check(world.isAirBlock(at.up(y)), "Obstructed pad at " + at.up(y));
        }
    }

    static String row(EntityResourcefulBee bee, BlockPos base, EntityPlayer player, boolean tempt, Runnable placeHive) {
        return PREFIX + "ROW " + GSON.toJson(new Flight(bee, base).observe(player, tempt, placeHive));
    }

    private static final class Flight {
        private final EntityResourcefulBee bee;
        private final BlockPos base;
        private final PathNavigate nav;

        Flight(EntityResourcefulBee bee, BlockPos base) {
            this.bee = bee;
            this.base = base;
            bee.setEntityId(ENTITY_ID);
            bee.setLocationAndAngles(base.getX() + 0.5D, base.getY(), base.getZ() + 0.5D, 0, 0);
            bee.prevRotationYawHead = bee.rotationYawHead = 0;
            bee.setHasNectar(true);
            bee.getRNG().setSeed(0L);
            nav = bee.getNavigator();
            check(bee.tasks instanceof ResourcefulBeeGoalTasks && nav instanceof BeePathNavigation,
                    "Expected the installed production goal selector and navigator");
        }

        Map<String, Object> observe(EntityPlayer player, boolean tempt, Runnable placeHive) {
            // Split one living step at the selector/follower boundary to compare the same instant.
            // The bee is not inserted into the world's free-running entity tick list.
            check(bee.ticksExisted == 0 && bee.getHivePos() == null && nav.noPath(), "Not a fresh unassigned bee");
            check(base.add(BAIT).equals(new BlockPos(player)), "Player is not at the alternate destination");
            check(!bee.isBreedingItem(player.getHeldItemMainhand()) && !bee.isBreedingItem(player.getHeldItemOffhand()),
                    "Bait was already active before WANDER");
            while (bee.ticksExisted < 3) { select(); fly(); }
            Path wander = nav.getPath();
            check("wander".equals(owner()) && bee.getHivePos() == null && !nav.noPath()
                    && wander.getCurrentPathIndex() > 0 && wander.getCurrentPathIndex() + 1 < wander.getCurrentPathLength(),
                    "No in-flight WANDER with a progressed, non-final current node and no hive bearing");
            Vec3d atHandoff = bee.getPositionVector();
            int index = wander.getCurrentPathIndex();
            Map<String, Object> opening = frame(wander);
            ItemStack oldHand = player.getHeldItemMainhand();
            try {
                if (tempt) {
                    ItemStack poppy = new ItemStack(Blocks.RED_FLOWER); // meta 0 is the Coal Bee's normal poppy feed
                    check(bee.isBreedingItem(poppy), "Default Coal Bee does not recognize poppy bait");
                    player.setHeldItem(EnumHand.MAIN_HAND, poppy);
                    check(bee.getDistanceSq(player) >= 6.25D && bee.getDistanceSq(player) < 64D,
                            "Bait must issue a new route, not use the tempt clear-path radius or be out of range");
                } else {
                    placeHive.run();
                    bee.setHivePos(base.add(HOME)); // Same address-write that concludes a Dipper hive order.
                }
                check(nav.getPath() == wander && wander.getCurrentPathIndex() == index,
                        "Fixture setup changed the in-flight route before the selector");
                select(); // Age 4: both the Forge and donor selection phases are due.
                Map<String, Object> handoff = frame(wander);
                if (tempt) {
                    check("tempt".equals(owner()) && !nav.noPath() && nav.getPath() != wander
                                    && end(nav.getPath()).equals(base.add(BAIT)) && !end(wander).equals(end(nav.getPath())),
                            "Production Tempt did not replace WANDER with a live route to the actual player");
                    return fields("case", "tempt", "opening", opening, "handoff", handoff);
                }
                check("return".equals(owner()) && !nav.noPath() && nav.getPath() == wander
                                && wander.getCurrentPathIndex() == index,
                        "Return cleared or replaced the in-flight WANDER path/current node during handoff");
                check(end(wander).getZ() > base.getZ() && !end(wander).equals(base.add(HOME).north()),
                        "WANDER must lead away from the new hive, not already be a home route");
                Map<String, Object> progressed = null;
                while (true) {
                    fly();
                    check(nav.getPath() == wander && "return".equals(owner()), "Return interrupted the old flight during follow");
                    if (wander.isFinished()) break;
                    if (progressed == null && wander.getCurrentPathIndex() > index) progressed = frame(wander);
                    check(bee.ticksExisted < 100, "WANDER failed to complete by normal movement");
                    select();
                    check(nav.getPath() == wander && !nav.noPath(), "Return rerouted before the old flight completed");
                }
                check(progressed != null && bee.posZ > atHandoff.z, "No intermediate waypoint progress and motion away from home");
                Map<String, Object> finished = frame(wander);
                do { select(); } while (nav.noPath() && (bee.ticksExisted & 1) == 1);
                check("return".equals(owner()) && !nav.noPath() && nav.getPath() != wander
                                && end(nav.getPath()).equals(base.add(HOME).north()),
                        "Return did not set a live route to the hive entrance after WANDER finished");
                return fields("case", "return", "opening", opening, "handoff", handoff,
                        "progressed", progressed, "finished", finished, "home_route", frame(wander));
            } finally {
                if (tempt) player.setHeldItem(EnumHand.MAIN_HAND, oldHand);
            }
        }

        private void select() {
            ++bee.ticksExisted;
            bee.tasks.onUpdateTasks();
        }

        private void fly() {
            nav.onUpdateNavigation();
            bee.getMoveHelper().onUpdateMoveHelper();
            bee.travel(bee.moveStrafing, bee.moveVertical, bee.moveForward);
        }

        private String owner() {
            String owner = null;
            for (EntityAITasks.EntityAITaskEntry entry : bee.tasks.taskEntries) {
                if (!entry.using || (entry.action.getMutexBits() & 1) == 0) continue;
                check(owner == null, "Multiple active MOVE owners");
                owner = entry.action instanceof BeeWanderGoal ? "wander" : entry.action instanceof BeeReturnGoal ? "return"
                        : entry.action instanceof BeeTemptGoal ? "tempt" : entry.action.getClass().getName();
            }
            return owner;
        }

        private Map<String, Object> frame(Path wander) {
            Path path = nav.getPath();
            BlockPos hive = bee.getHivePos();
            check(path != null && nav.noPath() == path.isFinished(), "Missing path object or inconsistent active flag");
            int index = path.getCurrentPathIndex();
            return fields("age", bee.ticksExisted, "owner", owner(), "hive", hive == null ? null : point(hive.subtract(base)),
                    "same_wander", path == wander, "index", index, "length", path.getCurrentPathLength(),
                    "node", path.isFinished() ? null : point(block(path.getPathPointFromIndex(index)).subtract(base)),
                    "end", point(end(path).subtract(base)),
                    "pos", new double[] {bee.posX - base.getX(), bee.posY - base.getY(), bee.posZ - base.getZ()});
        }
    }

    private static BlockPos end(Path path) { return block(path.getFinalPathPoint()); }
    private static BlockPos block(PathPoint p) { return new BlockPos(p.x, p.y, p.z); }
    private static int[] point(BlockPos p) { return new int[] {p.getX(), p.getY(), p.getZ()}; }

    private static Map<String, Object> fields(Object... entries) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < entries.length; i += 2) map.put((String) entries[i], entries[i + 1]);
        return map;
    }

    private static void check(boolean ok, String detail) { if (!ok) throw new AssertionError(detail); }
}
