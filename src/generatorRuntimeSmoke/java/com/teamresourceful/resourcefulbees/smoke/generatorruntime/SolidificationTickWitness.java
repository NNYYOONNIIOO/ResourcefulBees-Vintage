package com.teamresourceful.resourcefulbees.smoke.generatorruntime;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;

import java.io.IOException;
import java.util.Collections;

/** Observe only the two adjacent elapsed-tick boundaries in the stock world. */
final class SolidificationTickWitness {
    static final String WRITE = "solidification-write", READ = "solidification-read";
    private static final BlockPos ORDINARY = new BlockPos(7, 96, 8), SHORT = new BlockPos(9, 96, 8);
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees", "honey_fluid_source");
    private static final ResourceLocation RAINBOW = new ResourceLocation("resourcefulbees", "rainbow_honey_fluid_source");

    static void write(WorldServer world, JsonObject proof, JsonObject rows) throws IOException {
        world.setSpawnPoint(ORDINARY);
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        SolidificationRecipes.Prepared original = SolidificationRecipes.current();
        SolidificationRecipes.publish(SolidificationRecipes.prepare(Collections.singletonMap(
                new ResourceLocation("resourcefulbees", "solidification/rainbow_honey_block"), shortRecipe())));
        try {
            placeAndFill(world, ORDINARY, HONEY);
            sample(world, rows, "ordinary_loaded", ORDINARY);
            for (int i = 0; i < 199; i++) tick(world);
            placeAndFill(world, SHORT, RAINBOW);
            sample(world, rows, "short_loaded", SHORT);
            tick(world);
            sample(world, rows, "ordinary_200", ORDINARY);
            sample(world, rows, "short_1", SHORT);
            tick(world);
            sample(world, rows, "ordinary_201", ORDINARY);
            sample(world, rows, "short_2", SHORT);
            proof.addProperty("world_tick", world.getTotalWorldTime());
        } finally {
            SolidificationRecipes.publish(original);
        }
    }

    static void read(WorldServer world, JsonObject proof, JsonObject rows) {
        // The runner first checks the unchanged writer Anvil hashes. No new ticks, placement or fill.
        proof.addProperty("world_tick", world.getTotalWorldTime());
        sample(world, rows, "ordinary_saved", ORDINARY);
        sample(world, rows, "short_saved", SHORT);
    }

    private static JsonObject shortRecipe() {
        JsonObject fluid = new JsonObject(), result = new JsonObject(), recipe = new JsonObject();
        fluid.addProperty("ingredient", RAINBOW.toString());
        fluid.addProperty("amount", 250);
        result.addProperty("id", "minecraft:iron_ingot");
        recipe.addProperty("type", "resourcefulbees:solidification");
        recipe.addProperty("time", 1);
        recipe.add("fluid", fluid);
        recipe.add("result", result);
        return recipe;
    }

    private static void placeAndFill(WorldServer world, BlockPos pos, ResourceLocation input) {
        if (!world.isAirBlock(pos) || !world.setBlockState(pos, SolidificationContent.CHAMBER.getDefaultState())) {
            throw new AssertionError("Cannot place chamber at " + pos);
        }
        IFluidHandler tank = tileAt(world, pos).getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.UP);
        Fluid fluid = HoneyContent.fromUpstream(input);
        if (fluid == null || tank == null || tank.fill(new FluidStack(fluid, 1_000), true) != 1_000) {
            throw new AssertionError("Cannot fill " + pos + " with " + input);
        }
    }

    private static TileSolidificationChamber tileAt(WorldServer world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        if (world.getBlockState(pos).getBlock() != SolidificationContent.CHAMBER
                || !(tile instanceof TileSolidificationChamber) || tile.isInvalid()) {
            throw new AssertionError("Missing registered chamber at " + pos);
        }
        return (TileSolidificationChamber) tile;
    }

    private static void sample(WorldServer world, JsonObject rows, String label, BlockPos pos) {
        TileSolidificationChamber tile = tileAt(world, pos);
        FluidStack fluid = tile.tank().getFluid();
        ItemStack item = tile.output().getStackInSlot(0);
        JsonObject row = new JsonObject();
        row.addProperty("tick", world.getTotalWorldTime());
        row.addProperty("pos", pos.getX() + "," + pos.getY() + "," + pos.getZ());
        row.addProperty("fluid", fluid == null ? "" : fluid.getFluid().getName());
        row.addProperty("mb", tile.tank().getFluidAmount());
        row.addProperty("item", item.isEmpty() ? "" : item.getItem().getRegistryName().toString());
        row.addProperty("damage", item.isEmpty() ? 0 : item.getMetadata());
        row.addProperty("count", item.getCount());
        rows.add(label, row);
    }

    private static void tick(WorldServer world) {
        GeneratorRuntimeProbe.tick(world, () -> {});
    }
}
