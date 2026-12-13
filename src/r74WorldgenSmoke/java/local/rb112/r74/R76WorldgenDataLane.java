package local.rb112.r74;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import static local.rb112.r74.R74WorldgenLane.*;

/** Native consumers of live world packs; no parser/publisher calls and no probe-entity insertion. */
final class R76WorldgenDataLane {
    private static final String PACKS = "saves/" + R74WorldgenProbe.WORLD + "/datapacks/";
    private static final String LOW = PACKS + "10-rb-r76-data-low/", HIGH = PACKS + "20-rb-r76-data-high/";
    private static final String MODIFIERS = "data/r76_fixture/neoforge/biome_modifier/";
    private static final String COAL_FILE = "data/resourcefulbees/neoforge/biome_modifier/coal.json";
    private static final String B_TAG = HIGH + "data/r76_fixture/tags/fluid/b.json";
    private static final String CONDITIONAL = HIGH + COAL_FILE, OCEAN_IRON = HIGH + MODIFIERS + "iron_ocean.json";
    private static final String LATER = HIGH + MODIFIERS + "zz_iron_gate.json";
    private static final String[] FIXTURES = {LOW + "pack.mcmeta", LOW + COAL_FILE,
            HIGH + "pack.mcmeta", CONDITIONAL, HIGH + "data/c/tags/fluid/honey.json", B_TAG,
            HIGH + MODIFIERS + "coal_ocean.json", OCEAN_IRON, HIGH + MODIFIERS + "lapis_ocean.json", LATER};
    private static final String[] MUTABLE = {B_TAG, CONDITIONAL, OCEAN_IRON, LATER};
    // Native biome columns already present in the existing R76 location receipt for this seed.
    private static final BlockPos PLAINS = new BlockPos(168, 224, 248), OCEAN = new BlockPos(5239, 224, 5227);
    private static final BlockPos GENERATOR_POS = PLAINS.east(4);
    private static final ResourceLocation COAL = id("coal_bee"), IRON = id("iron_bee"), LAPIS = id("lapis_bee");
    private static final ResourceLocation GENERATOR = id("honey_generator");
    private static final EnumFacing FACE = EnumFacing.EAST;
    private static final int AMOUNT = 128;

    private R76WorldgenDataLane() {}

    static JsonObject capture(WorldServer world, Path root) throws Exception {
        require(world.getMinecraftServer().isCallingFromMinecraftThread() && !world.getMinecraftServer().isDedicatedServer(),
                "R76 needs the native integrated-server thread");
        require(root.equals(root.toRealPath()), "R76 fixture profile was redirected");
        Map<String, byte[]> original = readPack(root);
        world.getChunkProvider().provideChunk(PLAINS.getX() >> 4, PLAINS.getZ() >> 4);
        world.getChunkProvider().provideChunk(OCEAN.getX() >> 4, OCEAN.getZ() >> 4);
        require(world.isBlockLoaded(GENERATOR_POS) && world.getTileEntity(GENERATOR_POS) == null
                && world.getBlockState(GENERATOR_POS).getBlock() == Blocks.AIR, "R76 generator cell must be native air");
        Block block = ForgeRegistries.BLOCKS.getValue(GENERATOR);
        require(block != null && GENERATOR.equals(block.getRegistryName()), "Missing native honey generator block");
        Fluid honey = FluidRegistry.getFluid("resourcefulbees_honey");
        require(honey != null, "Missing registered honey fluid control");
        IBlockState previous = world.getBlockState(GENERATOR_POS);
        JsonObject evidence = new JsonObject();
        evidence.addProperty("scope", "native_fluid_capability_pools_and_directed_check_spawn_not_births");
        evidence.addProperty("seed", world.getSeed());
        evidence.addProperty("dimension", world.provider.getDimension());
        evidence.addProperty("category", category().name());
        evidence.add("original_sha256", digests(original));
        JsonArray steps = new JsonArray();
        evidence.add("steps", steps);

        try {
            put(world, GENERATOR_POS, block.getDefaultState());
            TileEntity generator = world.getTileEntity(GENERATOR_POS);
            require(generator instanceof TileHoneyGenerator, "No native honey generator tile");
            steps.add(observe("startup", world, root, generator, honey, null));

            JsonObject b = parse(original.get(B_TAG));
            b.add("values", strings("#c:honey", "minecraft:lava"));
            rewrite(root, B_TAG, b);
            steps.add(observe("required_edge", world, root, generator, honey, dispatch(world)));

            JsonObject winner = parse(original.get(CONDITIONAL));
            winner.getAsJsonArray("neoforge:conditions").get(0).getAsJsonObject().addProperty("type", "neoforge:never");
            rewrite(root, CONDITIONAL, winner);
            steps.add(observe("disabled", world, root, generator, honey, dispatch(world)));

            JsonObject iron = parse(original.get(OCEAN_IRON));
            JsonObject structure = new JsonObject();
            structure.addProperty("structures", "minecraft:ancient_city");
            iron.add("spawnPredicate", structure);
            rewrite(root, OCEAN_IRON, iron);
            steps.add(observe("unprojectable", world, root, generator, honey, dispatch(world)));

            JsonObject later = parse(original.get(LATER)), position = new JsonObject(), predicate = new JsonObject();
            position.addProperty("y", PLAINS.getY());
            predicate.add("position", position);
            later.add("spawnPredicate", predicate);
            rewrite(root, LATER, later);
            steps.add(observe("later_gate", world, root, generator, honey, dispatch(world)));

            restore(root, original);
            steps.add(observe("restored", world, root, generator, honey, dispatch(world)));
            Map<String, byte[]> repaired = readPack(root);
            for (String name : FIXTURES) require(Arrays.equals(original.get(name), repaired.get(name)), "R76 changed fixture " + name);
            evidence.add("restored_sha256", digests(repaired));
        } catch (Exception | LinkageError | AssertionError failure) {
            try {
                restore(root, original);
                dispatch(world);
            } catch (Exception | LinkageError | AssertionError cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        } finally {
            put(world, GENERATOR_POS, previous);
        }
        return evidence;
    }

    private static JsonObject observe(String stage, WorldServer world, Path root, TileEntity generator, Fluid honey,
            JsonObject reload) throws Exception {
        JsonObject step = new JsonObject(), pack = new JsonObject(), pads = new JsonObject();
        step.addProperty("stage", stage);
        step.addProperty("world_tick", world.getTotalWorldTime());
        if (reload != null) step.add("reload", reload);
        readPack(root).forEach((name, bytes) -> pack.add(name, parse(bytes)));
        step.add("pack", pack);
        pad(pads, "plains_coal", world, PLAINS, COAL);
        pad(pads, "plains_iron", world, PLAINS, IRON);
        pad(pads, "ocean_coal", world, OCEAN, COAL);
        pad(pads, "ocean_iron", world, OCEAN, IRON);
        pad(pads, "ocean_iron_above", world, OCEAN.up(), IRON);
        pad(pads, "ocean_lapis", world, OCEAN, LAPIS);
        step.add("pads", pads);
        step.add("generator", generator(world, generator, honey));
        return step;
    }

    private static void pad(JsonObject pads, String key, WorldServer world, BlockPos pos, ResourceLocation species) {
        pads.add(key, R74WorldgenLane.observe(world, category(), pos, Blocks.AIR.getDefaultState(), species));
    }

    private static JsonObject generator(WorldServer world, TileEntity original, Fluid honey) {
        TileEntity tile = world.getTileEntity(GENERATOR_POS);
        require(tile == original && !tile.isInvalid() && tile.getWorld() == world && GENERATOR_POS.equals(tile.getPos()),
                "R76 reload replaced or detached the native generator");
        IFluidHandler tank = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, FACE);
        require(tank != null, "Missing native fluid handler");
        JsonObject row = new JsonObject(), fills = new JsonObject();
        row.add("pos", position(tile.getPos()));
        row.addProperty("loaded", world.isBlockLoaded(tile.getPos()));
        row.addProperty("block", world.getBlockState(tile.getPos()).getBlock().getRegistryName().toString());
        row.addProperty("tile", tile.getClass().getName());
        row.addProperty("face", FACE.getName());
        row.addProperty("same_tile", tile == original);
        row.addProperty("capacity", properties(tank).getCapacity());
        for (Fluid fluid : new Fluid[]{FluidRegistry.WATER, FluidRegistry.LAVA, honey}) {
            FluidStack input = new FluidStack(fluid, AMOUNT);
            JsonObject fill = new JsonObject();
            fill.addProperty("offered", input.amount);
            fill.add("before", contents(tank));
            fill.addProperty("simulated", tank.fill(input, false));
            fill.add("after_simulated", contents(tank));
            fill.addProperty("filled", tank.fill(input, true));
            fill.add("after_filled", contents(tank));
            fill.add("drained", stack(tank.drain(AMOUNT, true)));
            fill.add("after_drain", contents(tank));
            fills.add(fluid.getName(), fill);
        }
        row.add("fills", fills);
        return row;
    }

    private static IFluidTankProperties properties(IFluidHandler tank) {
        IFluidTankProperties[] properties = tank.getTankProperties();
        require(properties.length == 1 && properties[0] != null, "Expected a single native tank");
        return properties[0];
    }

    private static JsonElement contents(IFluidHandler tank) { return stack(properties(tank).getContents()); }

    private static JsonElement stack(FluidStack fluid) {
        if (fluid == null) return JsonNull.INSTANCE;
        JsonObject row = new JsonObject();
        row.addProperty("fluid", fluid.getFluid().getName());
        row.addProperty("amount", fluid.amount);
        return row;
    }

    private static Map<String, byte[]> readPack(Path root) throws Exception {
        Map<String, byte[]> result = new LinkedHashMap<>();
        for (String name : FIXTURES) result.put(name, Files.readAllBytes(fixtureFile(root, name)));
        return result;
    }

    private static JsonObject digests(Map<String, byte[]> source) throws Exception {
        JsonObject result = new JsonObject();
        for (Map.Entry<String, byte[]> file : source.entrySet()) result.addProperty(file.getKey(), sha256(file.getValue()));
        return result;
    }

    private static void rewrite(Path root, String file, JsonObject value) throws Exception {
        replaceFixture(root, file, encode(value));
    }

    private static void restore(Path root, Map<String, byte[]> original) throws Exception {
        for (String file : MUTABLE) {
            byte[] bytes = original.get(file);
            if (!Arrays.equals(bytes, Files.readAllBytes(fixtureFile(root, file)))) replaceFixture(root, file, bytes);
        }
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
}
