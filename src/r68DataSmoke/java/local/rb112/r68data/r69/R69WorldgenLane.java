package local.rb112.r68data.r69;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntitySpawnPlacementRegistry;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fml.common.eventhandler.Event;

/** Deliberate ON_GROUND event comparison on two successive floors, not a natural spawn sample. */
public final class R69WorldgenLane {
    private static final ResourceLocation GOLD = new ResourceLocation("resourcefulbees", "gold_bee");
    private static final int SAMPLE = 60;
    private static final long NIGHT = 18000L;
    // No neighbor/observer notifications or client block update for this same-tick fixture.
    private static final int QUIET = 16;

    private final WorldServer world;
    private final BlockPos site;
    private final BlockPos feet;
    private final long start;
    private JsonObject proof;

    public R69WorldgenLane(WorldServer world, EntityPlayerMP player, BlockPos base) throws Exception {
        this.world = world;
        this.site = base.toImmutable();
        this.feet = site.up(2);
        this.start = world.getTotalWorldTime();
        require(player.world == world && world.provider.getDimension() == 0 && world.getWorldType() == WorldType.FLAT,
                "Expected the main lane's private FLAT Overworld and player");
        requireFixtureContext();
    }

    public void tick(int offset) throws Exception {
        if (offset != SAMPLE) return;
        require(proof == null && world.getTotalWorldTime() == start + SAMPLE, "Wrong or duplicate sample tick");
        requireFixtureContext();
        proof = observe();
    }

    public JsonObject evidence() throws Exception {
        require(world.isCallingFromMinecraftThread() && world.getTotalWorldTime() == start + SAMPLE && proof != null,
                "Missing +60 server-thread sample");
        return proof;
    }

    private JsonObject observe() {
        BlockPos floor = feet.down();
        BlockPos eastFloor = floor.east();
        require(world.isAreaLoaded(feet.add(-2, -1, -2), feet.add(2, 1, 2)), "Placement pocket must already be loaded");
        Chunk chunk = world.getChunkProvider().getLoadedChunk(feet.getX() >> 4, feet.getZ() >> 4);
        require(chunk != null && !chunk.isEmpty(), "No loaded candidate column");
        IBlockState originalFloor = world.getBlockState(floor), originalEast = world.getBlockState(eastFloor);
        require(originalFloor.getBlock() == Blocks.AIR && originalEast.getBlock() == Blocks.AIR,
                "Temporary floors must not overwrite existing terrain");

        Entity entity = EntityList.createEntityByIDFromName(GOLD, world);
        require(entity instanceof EntityResourcefulBee && GOLD.equals(EntityList.getKey(entity)), "Missing registered Gold Bee");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.setLocationAndAngles(feet.getX() + 0.5D, feet.getY(), feet.getZ() + 0.5D, 0, 0);
        require(GOLD.equals(bee.definition().id()) && feet.equals(new BlockPos(bee)), "Wrong Gold Bee definition or feet");
        requireUninserted(bee);

        // Gold has no default Plains rule. Temporarily patch this one loaded chunk column, not the biome registry
        // or dimension. Read it back through the real world path used by the production spawn handler.
        byte[] columns = chunk.getBiomeArray();
        int column = ((feet.getZ() & 15) << 4) | (feet.getX() & 15);
        byte originalColumn = columns[column];
        int hell = Biome.getIdForBiome(Biomes.HELL);
        require(hell >= 0 && hell < 255, "Nether Wastes cannot fit in a legacy biome column");
        Biome originalBiome;
        JsonObject ordinary, magma;
        try {
            originalBiome = world.getBiome(feet);
            require(originalBiome != Biomes.HELL, "Expected an ordinary FLAT column before fixture");
            columns[column] = (byte) hell;
            require(world.getBiome(feet) == Biomes.HELL, "Real world did not read the local Gold habitat");
            put(eastFloor, Blocks.MAGMA.getDefaultState());
            put(floor, Blocks.NETHERRACK.getDefaultState());
            ordinary = sample(bee, Blocks.NETHERRACK, Event.Result.ALLOW);
            put(floor, Blocks.MAGMA.getDefaultState());
            magma = sample(bee, Blocks.MAGMA, Event.Result.DENY);
        } finally {
            columns[column] = originalColumn;
            try {
                put(floor, originalFloor);
            } finally {
                put(eastFloor, originalEast);
            }
        }
        boolean restored = world.getBlockState(floor) == originalFloor && world.getBlockState(eastFloor) == originalEast;
        boolean biomeRestored = columns[column] == originalColumn
                && ((originalColumn & 255) == 255 || world.getBiome(feet) == originalBiome);
        require(restored && biomeRestored, "Deliberate placement fixture was not restored");
        requireUninserted(bee);
        requireFixtureContext();

        JsonObject out = new JsonObject();
        out.addProperty("fixture", "deliberate-placed-floor-spawn-event");
        out.addProperty("species", EntityList.getKey(bee).toString());
        out.addProperty("offset", SAMPLE);
        out.addProperty("world_time", world.getWorldTime());
        out.addProperty("do_mob_spawning", world.getGameRules().getBoolean("doMobSpawning"));
        out.add("site", coordinates(site));
        out.add("feet_pos", coordinates(feet));
        out.addProperty("original_biome", originalBiome.getRegistryName().toString());
        out.addProperty("fixture_biome", Biomes.HELL.getRegistryName().toString());
        out.add("ordinary_floor", ordinary);
        out.add("magma_floor", magma);
        out.addProperty("blocks_restored", restored);
        out.addProperty("biome_restored", biomeRestored);
        out.addProperty("bee_inserted", false);
        return out;
    }

    private JsonObject sample(EntityResourcefulBee bee, Block expectedFloor, Event.Result expected) {
        Block floor = world.getBlockState(feet.down()).getBlock();
        Block adjacent = world.getBlockState(feet.down().east()).getBlock();
        Block low = world.getBlockState(feet).getBlock(), high = world.getBlockState(feet.up()).getBlock();
        require(world.getBiome(feet) == Biomes.HELL && floor == expectedFloor && adjacent == Blocks.MAGMA
                && low == Blocks.AIR && high == Blocks.AIR, "Wrong deliberate floor or empty cells");
        EntityLiving.SpawnPlacementType placement = EntitySpawnPlacementRegistry.getPlacementForEntity(bee.getClass());
        boolean onGround = placement == EntityLiving.SpawnPlacementType.ON_GROUND
                && WorldEntitySpawner.canCreatureTypeSpawnAtLocation(placement, world, feet);
        boolean collisionFree = bee.isNotColliding();
        require(onGround && collisionFree, "Native precheck failed above " + floor.getRegistryName());
        float x = (float) bee.posX, y = (float) bee.posY, z = (float) bee.posZ;
        Event.Result event = ForgeEventFactory.canEntitySpawn(bee, world, x, y, z, false);
        Event.Result spawner = ForgeEventFactory.canEntitySpawn(bee, world, x, y, z, true);
        require(event == expected && spawner == Event.Result.DEFAULT, "Wrong native CheckSpawn above "
                + floor.getRegistryName() + ": expected " + expected + "/DEFAULT, got " + event + "/" + spawner);
        requireUninserted(bee);

        JsonObject row = new JsonObject();
        row.addProperty("floor", floor.getRegistryName().toString());
        row.addProperty("adjacent_floor", adjacent.getRegistryName().toString());
        row.addProperty("feet", low.getRegistryName().toString());
        row.addProperty("head", high.getRegistryName().toString());
        row.addProperty("on_ground", onGround);
        row.addProperty("collision_free", collisionFree);
        row.addProperty("event", event.name());
        row.addProperty("spawner_event", spawner.name());
        return row;
    }

    private void put(BlockPos pos, IBlockState state) {
        if (world.getBlockState(pos) == state) return;
        require(world.setBlockState(pos, state, QUIET) && world.getBlockState(pos) == state, "Could not set " + pos + " to " + state);
    }

    private void requireFixtureContext() {
        require(world.isCallingFromMinecraftThread() && !world.getGameRules().getBoolean("doMobSpawning")
                && world.getWorldTime() == NIGHT, "Expected the native server thread with spawning off at frozen midnight");
    }

    private void requireUninserted(EntityResourcefulBee bee) {
        require(world.getEntityByID(bee.getEntityId()) == null && !world.loadedEntityList.contains(bee), "Fixture bee entered the world");
    }

    private static JsonArray coordinates(BlockPos pos) {
        JsonArray values = new JsonArray();
        values.add(pos.getX()); values.add(pos.getY()); values.add(pos.getZ());
        return values;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("[R69 worldgen] " + reason);
    }
}
