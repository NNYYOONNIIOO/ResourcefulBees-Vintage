package local.rb112.r68data.r69;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Two real generators, sharing the coordinator's reload and native world ticks. */
public final class R69GeneratorLane {
    private static final ResourceLocation RECIPE = new ResourceLocation("r69", "honeygen/aaa_partial_fuel");
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees", "honey_fluid_source");
    private static final ResourceLocation RAINBOW = new ResourceLocation("resourcefulbees", "rainbow_honey_fluid_source");
    private static final int INPUT_MB = 25;
    private static final int PACK_DRAIN_MB = 9;
    private static final int PACK_ENERGY_RF = 460;

    private final WorldServer world;
    private final Machine positive, negative;
    private final long filledAt;
    private String firstTickProof;

    public static void writeFixtures(Path pack) throws Exception {
        Path data = pack.resolve("data").resolve(RECIPE.getResourceDomain());
        put(data.resolve("tags/fluid/eligible_fuels.json"), "{\"values\":[\"" + HONEY + "\"]}");
        put(data.resolve("recipe/" + RECIPE.getResourcePath() + ".json"),
                "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":{\"neoforge:ingredient_type\":\"neoforge:components\","
                        + "\"fluids\":\"#r69:eligible_fuels\",\"components\":{}},\"energyFillRate\":" + PACK_ENERGY_RF
                        + ",\"honeyDrainRate\":" + PACK_DRAIN_MB + "}");
    }

    /** Called at world tick END, after the coordinator's real reload. */
    public R69GeneratorLane(WorldServer world, EntityPlayerMP player, BlockPos base) throws Exception {
        require(player.world == world, "Generator witness player is not in the supplied world");
        require(HoneyGeneratorRecipes.current().ids().contains(RECIPE), "Missing reloaded generator fuel " + RECIPE);
        this.world = world;
        filledAt = world.getTotalWorldTime();
        BlockPos positivePos = base.add(7, 0, -4);
        BlockPos negativePos = base.add(10, 0, -2);
        checkSite(world, positivePos);
        checkSite(world, negativePos);
        positive = new Machine(world, positivePos, HONEY);
        negative = new Machine(world, negativePos, RAINBOW);
    }

    public void tick(int offset) throws Exception {
        if (offset == 0 || firstTickProof != null) return;
        require(offset == 1 && world.getTotalWorldTime() == filledAt + 1,
                "Missed the first native generator tick (offset " + offset + ")");
        JsonObject observed = new JsonObject();
        observed.add("positive", positive.sample(world, INPUT_MB - PACK_DRAIN_MB, PACK_ENERGY_RF));
        observed.add("negative", negative.sample(world, INPUT_MB - 5, 125));
        firstTickProof = observed.toString(); // Publish both readings together, before later burns.
    }

    public JsonObject evidence() throws Exception {
        require(firstTickProof != null, "Missing positive and negative first-tick generator proof");
        return new JsonParser().parse(firstTickProof).getAsJsonObject();
    }

    private static void put(Path file, String json) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, (json + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static Chunk loadedChunk(WorldServer world, BlockPos pos) {
        return world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
    }

    private static void checkSite(WorldServer world, BlockPos pos) {
        require(loadedChunk(world, pos) != null && world.isAirBlock(pos), "Generator site is not loaded air: " + pos);
        for (EnumFacing side : EnumFacing.values()) {
            BlockPos neighbor = pos.offset(side);
            Chunk chunk = loadedChunk(world, neighbor);
            require(chunk != null && chunk.getTileEntity(neighbor, Chunk.EnumCreateEntityType.CHECK) == null,
                    "Generator neighbor is unloaded or has a tile: " + neighbor);
        }
    }

    private static TileHoneyGenerator tileAt(WorldServer world, BlockPos pos) {
        Chunk chunk = loadedChunk(world, pos);
        TileEntity tile = chunk == null ? null : chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
        require(tile instanceof TileHoneyGenerator && !tile.isInvalid()
                        && chunk.getBlockState(pos).getBlock() == GeneratorContent.GENERATOR,
                "Missing native generator at " + pos);
        return (TileHoneyGenerator) tile;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class Machine {
        final BlockPos pos;
        final ResourceLocation source;
        final Fluid fluid;
        final TileHoneyGenerator tile;
        final int filled;

        Machine(WorldServer world, BlockPos pos, ResourceLocation source) {
            this.pos = pos;
            this.source = source;
            fluid = HoneyContent.fromUpstream(source);
            require(fluid != null, "Missing registered generator fluid " + source);
            require(world.setBlockState(pos, GeneratorContent.GENERATOR.getDefaultState()), "Could not place generator at " + pos);
            tile = tileAt(world, pos);
            require(tile.tank().getFluidAmount() == 0 && tile.energy().getEnergyStored() == 0, "Generator not empty at " + pos);
            for (int i = 0; i < tile.upgrades().getSlots(); i++) {
                require(tile.upgrades().getStackInSlot(i).isEmpty(), "Unexpected generator upgrade at " + pos);
            }
            IFluidHandler side = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.NORTH);
            require(side != null, "No side fluid handler at " + pos);
            filled = side.fill(new FluidStack(fluid, INPUT_MB), true);
            FluidStack stored = tile.tank().getFluid();
            require(filled == INPUT_MB && stored != null && stored.getFluid() == fluid && stored.amount == INPUT_MB,
                    "Side fill did not store 25 mB of " + source + " at " + pos + ": accepted " + filled);
        }

        JsonObject sample(WorldServer world, int expectedMb, int expectedRf) {
            require(tileAt(world, pos) == tile, "Generator tile changed at " + pos);
            FluidStack stored = tile.tank().getFluid();
            int remaining = tile.tank().getFluidAmount();
            int energy = tile.energy().getEnergyStored();
            require(stored != null && stored.getFluid() == fluid && remaining == expectedMb && energy == expectedRf,
                    "Wrong first-tick generator result for " + source + " at " + pos + ": " + remaining + " mB / " + energy
                            + " RF (expected " + expectedMb + " mB / " + expectedRf + " RF)");
            JsonObject row = new JsonObject();
            row.addProperty("fluid", source.toString());
            row.addProperty("filled_mb", filled);
            row.addProperty("remaining_mb", remaining);
            row.addProperty("energy_rf", energy);
            return row;
        }
    }
}
