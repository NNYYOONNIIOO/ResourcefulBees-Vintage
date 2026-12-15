package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.config.WorldGenConfig;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.DimensionType;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.gen.IChunkGenerator;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.IWorldGenerator;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.GameRegistry;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import javax.annotation.Nullable;
import java.util.Random;

import static com.teamresourceful.resourcefulbees.worldgen.LegacyBeeBiomes.Region;
import static com.teamresourceful.resourcefulbees.worldgen.NestTerrain.Fluid;

/** Forge population adapter for the three fixed 26.3 placed features. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class NaturalBeeNests implements IWorldGenerator {
    enum Placement {
        OVERWORLD(Region.OVERWORLD, 1, 65), NETHER(Region.NETHER, 3, 8), END(Region.END, 2, 32);

        final Region region;
        final int attempts;
        final int chance;

        Placement(Region region, int attempts, int chance) {
            this.region = region;
            this.attempts = attempts;
            this.chance = chance;
        }

        boolean roll(Random random) { return random.nextFloat() < 1.0F / chance; }
    }

    private static final EnumFacing[] FACINGS = {EnumFacing.NORTH, EnumFacing.EAST, EnumFacing.SOUTH, EnumFacing.WEST};
    private static final NaturalBeeNests GENERATOR = new NaturalBeeNests();

    private NaturalBeeNests() {}

    @SubscribeEvent
    public static void registerGenerator(RegistryEvent.Register<EntityEntry> event) {
        // FFD's registered generator has weight 0, ahead of this surface/vegetation pass.
        GameRegistry.registerWorldGenerator(GENERATOR, 1);
    }

    @Override
    public void generate(Random random, int chunkX, int chunkZ, World world, IChunkGenerator generator, IChunkProvider chunks) {
        if (!WorldGenConfig.generateBeeNests || world.isRemote) return;
        DimensionType type = world.provider.getDimensionType();
        Placement placement = type == DimensionType.OVERWORLD ? Placement.OVERWORLD : type == DimensionType.NETHER ? Placement.NETHER
                : type == DimensionType.THE_END ? Placement.END : null;
        BeeSpawnRules rules = BeeNaturalSpawns.rulesFor(world);
        int dimension = world.provider.getDimension();
        boolean customSurface = placement == null;
        if (customSurface) {
            if (rules == null || !rules.hasDimension(dimension)) return;
            placement = Placement.OVERWORLD;
        }
        if (chunks.getLoadedChunk(chunkX, chunkZ) == null) return;
        // FFD wraps Forge generation in its legacy height scope. This generator understands its full height.
        try (FFDHeightHooks.WorldgenHeightScope ignored = FFDHeightHooks.enterExtendedWorldgenHeight()) {
            int minY = FFDHeightHooks.minY(world);
            int maxY = placement == Placement.NETHER ? world.getActualHeight() : FFDHeightHooks.maxYExclusive(world);
            WorldTerrain terrain = new WorldTerrain(world);
            for (int i = 0; i < placement.attempts; i++) {
                if (!placement.roll(random)) continue;
                BlockPos origin = new BlockPos((chunkX << 4) + random.nextInt(16), minY, (chunkZ << 4) + random.nextInt(16));
                Biome biome = LegacyBeeBiomes.biomeAt(world, origin);
                ResourceLocation biomeId = biome.getRegistryName();
                LegacyBeeBiomes.Habitat habitat = customSurface ? new LegacyBeeBiomes.Habitat(Region.OVERWORLD)
                        : rules == null ? LegacyBeeBiomes.find(biomeId)
                        : rules.nestHabitat(biomeId, placement.region);
                if (habitat == null || habitat.region != placement.region || pool(rules, biomeId, world).isEmpty()) continue;

                BlockPos pos = placement == Placement.NETHER
                        ? ceilingSite(terrain, random, origin, minY, maxY)
                        : surfaceSite(terrain, random, origin, minY,
                                Math.min(maxY, terrain.topSection(origin) + 16), maxY);
                if (pos == null) continue;
                EnumFacing facing = facing(terrain, random, pos);
                if (facing == null) continue;
                boolean snow = habitat.hasPrecipitatingSnow(biome);
                Fluid fluid = Fluid.at(terrain.state(pos.down()));
                boolean needsPlatform = fluid == Fluid.WATER || (placement == Placement.NETHER && fluid == Fluid.LAVA);
                IBlockState platform = needsPlatform ? NestTerrain.platform(habitat, snow, facing) : null;
                if (needsPlatform && platform == null) continue; // Never leave a nest floating over a missing platform.

                BlockResourcefulNest nest = PortContent.nest(NestTerrain.material(habitat, snow, random), HiveTier.ONE);
                if (!terrain.set(pos, nest.getDefaultState().withProperty(BlockResourcefulNest.FACING, facing))) continue;
                if (platform != null) platform(terrain, pos.down(), facing, fluid, platform);
                seedOccupants(world, pos, random);
            }
        }
    }

    private static BeeSpawnRules.Pool pool(@Nullable BeeSpawnRules rules, @Nullable ResourceLocation biome, World world) {
        if (rules == null) return BeeSpawnRules.defaultsAt(biome, DefaultBeeSpawns.catalogRareMask(), BeeContent::isDefined);
        DimensionType type = world.provider.getDimensionType();
        int dimension = world.provider.getDimension();
        return type != DimensionType.OVERWORLD && type != DimensionType.NETHER && type != DimensionType.THE_END
                && rules.hasDimension(dimension) ? rules.boundPool(biome, dimension) : rules.nestPool(biome, dimension);
    }

    /** First air above the highest non-air block, including leaves and fluids (not MOTION_BLOCKING). */
    @Nullable
    static BlockPos surfaceSite(Terrain terrain, Random random, BlockPos origin, int minY, int scanTop, int maxY) {
        // The donor draws after its heightmap lookup even when the candidate column has no ground.
        boolean allowsWater = random.nextInt(10) == 0;
        for (int y = scanTop - 1; y >= minY; y--) {
            BlockPos ground = new BlockPos(origin.getX(), y, origin.getZ());
            IBlockState state = terrain.state(ground);
            if (isAir(state)) continue;
            if (!allowsWater && Fluid.at(state) == Fluid.WATER) return null;
            return y + 1 < maxY && NestTerrain.supports(state) && isAir(terrain.state(ground.up())) ? ground.up() : null;
        }
        return null;
    }

    @Nullable
    static BlockPos ceilingSite(Terrain terrain, Random random, BlockPos origin, int minY, int maxY) {
        // Upstream getMaxY() is inclusive; this adapter receives an exclusive upper bound.
        int range = maxY - minY - 21;
        if (range <= 0) return null;
        int start = random.nextInt(range);
        for (int i = 0; i < range; i++) {
            int y = minY + 10 + Math.floorMod(start - i, range);
            BlockPos pos = new BlockPos(origin.getX(), y, origin.getZ());
            if (!isAir(terrain.state(pos))) continue;
            IBlockState ground = terrain.state(pos.down());
            if (!NestTerrain.supports(ground)) continue;
            if (Fluid.at(ground) == Fluid.LAVA && random.nextInt(10) != 0) continue;
            return pos;
        }
        return null;
    }

    @Nullable
    static EnumFacing facing(Terrain terrain, Random random, BlockPos pos) {
        EnumFacing[] exits = new EnumFacing[FACINGS.length];
        int count = 0;
        for (EnumFacing direction : FACINGS) {
            if (isAir(terrain.state(pos.offset(direction)))) exits[count++] = direction;
        }
        return count == 0 ? null : exits[random.nextInt(count)];
    }

    static void platform(Terrain terrain, BlockPos ground, EnumFacing face, Fluid replace, IBlockState state) {
        for (BlockPos pos : new BlockPos[]{ground.offset(face), ground.offset(face.getOpposite()), ground}) {
            if (Fluid.at(terrain.state(pos)) == replace) terrain.set(pos, state);
        }
    }

    static int occupantCount(int max, Random random) { return max <= 0 ? 0 : max - random.nextInt(max); }

    static void seedOccupants(World world, BlockPos pos, Random random) {
        TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof TileResourcefulNest)) return;
        int max = Math.min(WorldGenConfig.hiveMaxBees, HiveTier.ONE.maxBees());
        if (max <= 0) return;
        Biome biome = LegacyBeeBiomes.biomeAt(world, pos);
        BeeSpawnRules.Pool pool = pool(BeeNaturalSpawns.rulesFor(world), biome.getRegistryName(), world);
        // The donor resolves the pool first, but even an empty pool still consumes the count draw.
        int count = occupantCount(max, random);
        if (pool.isEmpty()) return;

        // Initialize the fresh tile through the port's saved-occupant schema. Do not spawn live bees, grant nectar,
        // apply natural-spawn predicates, or use the 600-tick threshold for a bee entering an existing nest.
        NBTTagCompound data = tile.writeToNBT(new NBTTagCompound());
        NBTTagList bees = data.getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < count; i++) {
            ResourceLocation bee = pool.choose(random);
            int duration = BeeContent.definition(bee).hiveTime();
            bees.appendTag(occupantData(bee, duration, random));
        }
        data.setTag("Bees", bees);
        tile.readFromNBT(data);
        world.markChunkDirty(pos, tile);
    }

    private static NBTTagCompound occupantData(ResourceLocation bee, int duration, Random random) {
        NBTTagCompound entity = new NBTTagCompound();
        entity.setString("id", bee.toString());
        NBTTagCompound occupant = new NBTTagCompound();
        occupant.setTag("EntityData", entity);
        occupant.setInteger("TicksInHive", random.nextInt(duration));
        occupant.setInteger("MinOccupationTicks", HiveTier.ONE.minimumOccupation(duration, true));
        return occupant;
    }

    private static boolean isAir(@Nullable IBlockState state) { return state != null && state.getBlock() == Blocks.AIR; }

    /** Missing chunks are not air. Candidate exits and platforms must never load another chunk. */
    interface Terrain {
        @Nullable IBlockState state(BlockPos pos);
        boolean set(BlockPos pos, IBlockState state);
    }

    private static final class WorldTerrain implements Terrain {
        private final World world;

        WorldTerrain(World world) { this.world = world; }

        int topSection(BlockPos pos) {
            Chunk chunk = world.getChunkFromBlockCoords(pos);
            return chunk.getTopFilledSegment();
        }

        @Override public IBlockState state(BlockPos pos) {
            return world.isBlockLoaded(pos) ? world.getBlockState(pos) : null;
        }

        @Override public boolean set(BlockPos pos, IBlockState state) {
            // Don't notify neighbors during population; vanilla 1.12's notifications may generate adjoining chunks.
            return world.setBlockState(pos, state, 2);
        }
    }
}
