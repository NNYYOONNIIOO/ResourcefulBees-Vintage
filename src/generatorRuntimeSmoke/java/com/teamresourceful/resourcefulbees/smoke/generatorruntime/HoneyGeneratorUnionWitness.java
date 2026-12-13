package com.teamresourceful.resourcefulbees.smoke.generatorruntime;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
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

/** Uses the caller's world reload, single tick and Anvil save. */
final class HoneyGeneratorUnionWitness {
    private static final int INPUT_MB = 25;

    private HoneyGeneratorUnionWitness() {}

    static void stage(Path worldRecipesRoot) throws IOException {
        // Sort ahead of the bundled fuels without replacing any of their IDs or editing their tags.
        Path namespace = worldRecipesRoot.resolve("r67_generator");
        Path recipe = namespace.resolve("recipe/honeygen/aaa_holder_union.json");
        Path tag = namespace.resolve("tags/fluid/union_normal.json");
        Files.createDirectories(recipe.getParent());
        Files.createDirectories(tag.getParent());
        String values = "{\"values\":[\"" + Fuel.NORMAL.source + "\"]}";
        String json = "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":{\"type\":\"neoforge:or\",\"values\":["
                + "\"#r67_generator:union_normal\",{\"type\":\"neoforge:or\",\"values\":[[\"" + Fuel.RAINBOW.source + "\"],"
                + "\"" + Fuel.CATNIP.source + "\"]}]},\"energyFillRate\":340,\"honeyDrainRate\":7}";
        Files.write(tag, values.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
        Files.write(recipe, json.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    static void prepare(WorldServer world) {
        for (Fuel fuel : Fuel.values()) {
            Fluid fluid = HoneyContent.fromUpstream(fuel.source);
            if (fluid == null) throw new AssertionError("Missing generator fuel " + fuel.source);
            if (!world.isAirBlock(fuel.pos) || !world.setBlockState(fuel.pos, GeneratorContent.GENERATOR.getDefaultState())) {
                throw new AssertionError("Cannot place generator at " + fuel.pos);
            }
            IFluidHandler tank = tileAt(world, fuel.pos).getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.UP);
            if (tank == null || tank.fill(new FluidStack(fluid, INPUT_MB), true) != INPUT_MB) {
                throw new AssertionError("Cannot fill generator at " + fuel.pos + " with " + fuel.source);
            }
        }
    }

    static JsonObject sample(WorldServer world) {
        JsonObject rows = new JsonObject();
        for (Fuel fuel : Fuel.values()) {
            TileHoneyGenerator tile = tileAt(world, fuel.pos);
            JsonObject row = new JsonObject();
            row.addProperty("mb", tile.tank().getFluidAmount());
            row.addProperty("rf", tile.energy().getEnergyStored());
            rows.add(fuel.key, row);
        }
        return rows;
    }

    private static TileHoneyGenerator tileAt(WorldServer world, BlockPos pos) {
        // Cold sampling must not generate a missing chunk or create a replacement tile.
        Chunk chunk = world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        TileEntity tile = chunk == null ? null : chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
        if (!(tile instanceof TileHoneyGenerator) || tile.isInvalid() || chunk.getBlockState(pos).getBlock() != GeneratorContent.GENERATOR) {
            throw new AssertionError("Missing the registered generator and its tile at " + pos);
        }
        return (TileHoneyGenerator) tile;
    }

    private enum Fuel {
        NORMAL("normal", "honey", 5), RAINBOW("rainbow", "rainbow_honey", 7),
        CATNIP("catnip", "catnip_honey", 9), STARRY("starry", "starry_honey", 11);

        final String key;
        final ResourceLocation source;
        final BlockPos pos;

        Fuel(String key, String stem, int x) {
            this.key = key;
            source = new ResourceLocation("resourcefulbees", stem + "_fluid_source");
            pos = new BlockPos(x, 96, 5);
        }
    }
}
