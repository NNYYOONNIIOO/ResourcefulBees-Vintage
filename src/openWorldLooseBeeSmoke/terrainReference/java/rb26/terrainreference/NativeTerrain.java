package rb26.terrainreference;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.material.FluidState;

import static rb26.terrainreference.BlindTerrain.MAX_Y;
import static rb26.terrainreference.BlindTerrain.MIN_Y;
import static rb26.terrainreference.BlindTerrain.require;

/** Reads columns before the surface/decoration passes and retains the level's native biome zoom. */
final class NativeTerrain implements BlindTerrain.Surface {
    private static final int HEIGHT = MAX_Y - MIN_Y + 1;
    private final LevelHeightAccessor height = LevelHeightAccessor.create(MIN_Y, HEIGHT);
    private final NoiseBasedChunkGenerator generator;
    private final RandomState random;
    private final BiomeManager biomes;

    NativeTerrain(ServerLevel level, NoiseBasedChunkGenerator generator, RandomState random) {
        this.generator = generator;
        this.random = random;
        var settings = generator.generatorSettings().value().noiseSettings().clampToHeightAccessor(height);
        require(settings.minY() == MIN_Y && settings.height() == HEIGHT, "Noise column does not span Normal build height");
        biomes = level.getBiomeManager().withDifferentSource(level::getUncachedNoiseBiome);
    }

    @Override
    public BlindTerrain.Center center(int x, int z) {
        NoiseColumn column = baseColumn(x, z);
        int y = surfaceY(column);
        require(y <= MAX_Y - 2, "Native surface lacks two in-bounds body cells at " + x + "," + z);
        var floor = new BlockPos(x, y, z);
        var feet = floor.above();
        var head = feet.above();
        var local = new ColumnView(floor, state(column, y), state(column, y + 1), state(column, y + 2));
        boolean dryClear = local.support().getFluidState().isEmpty()
                && local.support().isCollisionShapeFullBlock(local, floor)
                && clear(local, feet) && clear(local, head);
        return new BlindTerrain.Center(feet.getY(), biome(feet), dryClear);
    }

    @Override
    public BlindTerrain.Column column(int x, int z) {
        int y = surfaceY(baseColumn(x, z));
        return new BlindTerrain.Column(y, biome(new BlockPos(x, y, z)));
    }

    private NoiseColumn baseColumn(int x, int z) {
        NoiseColumn column = generator.getBaseColumn(x, z, height, random);
        require(column != null, "Missing native noise column at " + x + "," + z);
        return column;
    }

    private static int surfaceY(NoiseColumn column) {
        return BlindTerrain.surfaceY(y -> state(column, y).isAir());
    }

    private static BlockState state(NoiseColumn column, int y) {
        require(y >= MIN_Y && y <= MAX_Y, "NoiseColumn#getBlock falls back to air outside its bounds");
        BlockState state = column.getBlock(y);
        require(state != null, "Missing native block state at y=" + y);
        return state;
    }

    private String biome(BlockPos position) {
        return biomes.getBiome(position).unwrapKey().orElseThrow().identifier().toString();
    }

    private static boolean clear(ColumnView local, BlockPos position) {
        BlockState state = local.getBlockState(position);
        return state.isAir() && state.getFluidState().isEmpty() && state.getCollisionShape(local, position).isEmpty();
    }

    /** A shape needing unmeasured context fails the scout instead of asking the world for a chunk. */
    private record ColumnView(BlockPos floor, BlockState support, BlockState feet, BlockState head) implements BlockGetter {
        @Override public int getHeight() { return HEIGHT; }
        @Override public int getMinY() { return MIN_Y; }
        @Override public BlockEntity getBlockEntity(BlockPos pos) {
            throw new IllegalStateException("Terrain shape needs block entity context");
        }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public BlockState getBlockState(BlockPos pos) {
            require(pos.getX() == floor.getX() && pos.getZ() == floor.getZ(), "Terrain shape needs a neighboring column");
            return switch (pos.getY() - floor.getY()) {
                case 0 -> support;
                case 1 -> feet;
                case 2 -> head;
                default -> throw new IllegalStateException("Terrain shape needs an unmeasured Y");
            };
        }
    }
}
