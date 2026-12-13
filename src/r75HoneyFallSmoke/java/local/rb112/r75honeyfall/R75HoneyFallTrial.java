package local.rb112.r75honeyfall;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.BlockFluidClassic;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import static local.rb112.r75honeyfall.R75HoneyFallProbe.require;

/** Observes ordinary base ticks and a separate controlled native move; fallDistance is seeded only before spawn. */
final class R75HoneyFallTrial {
    private static final String[] NAMES = {"air", "honey", "rainbow", "water", "lava", "shallow"};
    private static final int FLOOR = 79, DEPTH_ROUNDS = 4;
    private static final float INITIAL_DISTANCE = 18F, MOVE_DISTANCE = 4F;
    private static final double DEEP_FEET = 0.125D, SHALLOW_FEET = 0.75D;
    private static final double MOVE_FROM = 1.5D, MOVE_DY = -0.75D;
    private static final ResourceLocation PIG = new ResourceLocation("minecraft", "pig");

    private final WorldServer world;
    private final Lane[] lanes = new Lane[NAMES.length];
    private long lastTick;
    final JsonArray rounds = new JsonArray();
    int fallEvents;
    private Lane moving;
    private int moveFallEvents;

    R75HoneyFallTrial(WorldServer world, BlockPos player) {
        this.world = world;
        Block rainbow = honey("rainbow_honey_fluid_block");
        Block[] blocks = {Blocks.AIR, honey("honey_fluid_block"), rainbow, Blocks.WATER, Blocks.LAVA, rainbow};
        int originX = (player.getX() & ~15) + 4;
        int originZ = (player.getZ() & ~15) + 5;
        for (int i = 0; i < lanes.length; i++) {
            boolean shallow = "shallow".equals(NAMES[i]);
            BlockPos cell = new BlockPos(originX + 4 * (i % 3), FLOOR + 1, originZ + 5 * (i / 3));
            lanes[i] = spawn(NAMES[i], cell, blocks[i], shallow ? 1 : 0, shallow ? SHALLOW_FEET : DEEP_FEET,
                    INITIAL_DISTANCE);
        }
        lastTick = world.getTotalWorldTime();
        require(lastTick > 0, "Missing native world tick");
    }

    private Lane spawn(String name, BlockPos cell, Block block, int level, double feet, float distance) {
        require(world.isBlockLoaded(cell, false), "Fixture must be in the loaded player chunk");
        put(cell.down(), Blocks.STONE);
        put(cell.up(), Blocks.AIR);
        // The stone collar holds the still source or level-1 test flow over the four ticks.
        put(cell.north(), Blocks.STONE);
        put(cell.south(), Blocks.STONE);
        put(cell.east(), Blocks.STONE);
        put(cell.west(), Blocks.STONE);
        world.setBlockState(cell, block.getStateFromMeta(level), 2);
        EntityLiving pig = new EntityPig(world);
        Entity body = pig;
        require(PIG.equals(EntityList.getKey(body)), "Not a real vanilla pig");
        pig.setNoAI(true); // No navigation; the stationary pigs still run the ordinary Entity base tick.
        pig.enablePersistence();
        body.setNoGravity(true);
        body.setPosition(cell.getX() + 0.5D, cell.getY() + feet, cell.getZ() + 0.5D);
        body.fallDistance = distance;
        require(world.spawnEntity(body) && body.ticksExisted == 0 && body.fallDistance == distance,
                "Cannot start the fresh vanilla pig in lane " + name);
        return new Lane(name, cell, block, level, pig);
    }

    private static Block honey(String name) {
        ResourceLocation id = new ResourceLocation("resourcefulbees", name);
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block instanceof BlockFluidClassic && id.equals(block.getRegistryName()), "Missing RB source block " + id);
        return block;
    }

    private void put(BlockPos pos, Block block) {
        world.setBlockState(pos, block.getDefaultState(), 2);
        require(world.getBlockState(pos).getBlock() == block, "Failed to stage " + pos);
    }

    void beginUpdate(EntityLivingBase entity, boolean canceled) {
        Lane lane = laneOf(entity);
        if (lane == null) return;
        require(!canceled && lane.before == null && world.getTotalWorldTime() == lastTick + 1
                && entity.ticksExisted == rounds.size() + 1, "Missing single world-driven pre-update for " + lane.name);
        lane.before = snapshot(lane);
    }

    void observeFall(EntityLivingBase entity) {
        if (laneOf(entity) != null) fallEvents++;
        if (moving != null && moving.pig == entity) moveFallEvents++;
    }

    private Lane laneOf(EntityLivingBase entity) {
        for (Lane lane : lanes) if (lane != null && lane.pig == entity) return lane;
        return null;
    }

    boolean endTick() {
        long tick = world.getTotalWorldTime();
        require(tick == lastTick + 1, "Skipped a server world tick");
        require(fallEvents == 0, "Unexpected landing event in the stationary base-tick witness");
        JsonObject round = new JsonObject();
        JsonObject observations = new JsonObject();
        round.addProperty("tick", tick);
        round.add("lanes", observations);
        for (Lane lane : lanes) {
            require(lane.before != null && lane.pig.ticksExisted == rounds.size() + 1, "Missed the native update in " + lane.name);
            JsonObject row = new JsonObject();
            row.addProperty("entity_id", ((Entity) lane.pig).getEntityId());
            row.addProperty("age", ((Entity) lane.pig).ticksExisted);
            row.add("cell", cellCoordinates(lane.cell));
            row.add("before", lane.before);
            row.add("after", snapshot(lane));
            observations.add(lane.name, row);
            lane.before = null;
        }
        rounds.add(round);
        lastTick = tick;
        if (rounds.size() < DEPTH_ROUNDS) return false;
        for (Lane lane : lanes) ((Entity) lane.pig).setDead(); // Discard the stationary QA entities, not the recorded world.
        return true;
    }

    /** Same server END callback as the last stationary sample, but new pigs and a separate fixture row. */
    JsonObject measureAirborne() {
        require(rounds.size() == DEPTH_ROUNDS && world.getTotalWorldTime() == lastTick,
                "Expected movement immediately after the stationary witness");
        BlockPos first = lanes[0].cell.south(8);
        JsonObject observations = new JsonObject();
        observations.add("dry_air", measureMove("dry_air", first, Blocks.AIR, 0));
        observations.add("honey_source", measureMove("honey_source", first.east(4), lanes[1].block, 0));
        observations.add("rainbow_shallow", measureMove("rainbow_shallow", first.east(8), lanes[5].block, 1));
        require(world.getTotalWorldTime() == lastTick, "A base tick interrupted the movement witness");
        JsonObject result = new JsonObject();
        result.addProperty("path", "native-entity-move-airborne");
        result.addProperty("mover", MoverType.SELF.name());
        result.addProperty("tick", lastTick);
        result.addProperty("requested_dy", MOVE_DY);
        result.addProperty("fall_events", moveFallEvents);
        result.add("lanes", observations);
        return result;
    }

    private JsonObject measureMove(String name, BlockPos cell, Block block, int level) {
        require(world.isAreaLoaded(cell.add(-1, -1, -1), cell.add(2, 2, 2), false),
                "Movement fixture must be in the loaded player chunk: " + name);
        put(cell.up(2), Blocks.AIR);
        moving = spawn(name, cell, block, level, MOVE_FROM, MOVE_DISTANCE);
        try {
            EntityLivingBase pig = moving.pig;
            JsonObject before = moveSample(moving);
            double startY = pig.getEntityBoundingBox().minY;
            // Call only the public native move. Forge resolves the displacement and dispatches updateFallState.
            pig.move(MoverType.SELF, 0D, MOVE_DY, 0D);
            JsonObject row = new JsonObject();
            row.addProperty("entity_id", ((Entity) pig).getEntityId());
            row.add("cell", cellCoordinates(cell));
            row.addProperty("resolved_dy", pig.getEntityBoundingBox().minY - startY);
            row.add("before", before);
            row.add("after", moveSample(moving));
            return row;
        } finally {
            ((Entity) moving.pig).setDead();
            moving = null;
        }
    }

    private JsonObject moveSample(Lane lane) {
        JsonObject result = snapshot(lane);
        Entity pig = lane.pig;
        result.addProperty("age", pig.ticksExisted);
        result.addProperty("collided", pig.collided);
        result.addProperty("no_clip", pig.noClip);
        result.addProperty("above2", world.getBlockState(lane.cell.up(2)).getBlock().getRegistryName().toString());
        return result;
    }

    private JsonObject snapshot(Lane lane) {
        Entity e = lane.pig;
        require(e.world == world && world.getEntityByID(e.getEntityId()) == e && ((EntityLivingBase) lane.pig).isEntityAlive()
                && lane.pig.isAIDisabled() && e.hasNoGravity() && !e.isRiding() && !e.isBeingRidden(),
                "Unexpected entity state in " + lane.name);
        BlockPos cell = lane.cell;
        IBlockState state = world.getBlockState(cell);
        Block block = state.getBlock();
        int level = block.getMetaFromState(state);
        Block above = world.getBlockState(cell.up()).getBlock(), below = world.getBlockState(cell.down()).getBlock();
        require(block == lane.block && level == lane.level && above == Blocks.AIR && below == Blocks.STONE,
                "Fixture block or source level changed in " + lane.name);
        AxisAlignedBB box = e.getEntityBoundingBox();
        JsonObject result = new JsonObject();
        result.addProperty("distance", e.fallDistance);
        result.addProperty("ground", e.onGround);
        result.addProperty("native_water", e.isInWater()); // Read the flag; do not invoke the mutable water scan.
        result.addProperty("native_lava", e.isInLava());
        result.addProperty("block", block.getRegistryName().toString());
        result.addProperty("level", level);
        result.addProperty("above", above.getRegistryName().toString());
        result.addProperty("below", below.getRegistryName().toString());
        result.add("box", vector(box.minX - cell.getX(), box.minY - cell.getY(), box.minZ - cell.getZ(),
                box.maxX - cell.getX(), box.maxY - cell.getY(), box.maxZ - cell.getZ()));
        result.add("motion", vector(e.motionX, e.motionY, e.motionZ));
        return result;
    }

    private static JsonArray cellCoordinates(BlockPos cell) {
        JsonArray coordinates = new JsonArray();
        coordinates.add(cell.getX());
        coordinates.add(cell.getY());
        coordinates.add(cell.getZ());
        return coordinates;
    }

    private static JsonArray vector(double... values) {
        JsonArray array = new JsonArray();
        for (double value : values) array.add(value);
        return array;
    }

    private static final class Lane {
        final String name;
        final BlockPos cell;
        final Block block;
        final int level;
        final EntityLiving pig;
        JsonObject before;

        Lane(String name, BlockPos cell, Block block, int level, EntityLiving pig) {
            this.name = name;
            this.cell = cell;
            this.block = block;
            this.level = level;
            this.pig = pig;
        }
    }
}
