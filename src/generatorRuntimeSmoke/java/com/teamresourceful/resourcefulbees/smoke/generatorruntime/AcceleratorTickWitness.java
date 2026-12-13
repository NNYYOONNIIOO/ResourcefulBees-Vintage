package com.teamresourceful.resourcefulbees.smoke.generatorruntime;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.creative.TileAccelerator;
import com.teamresourceful.resourcefulbees.registry.CreativeMachineContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityFurnace;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.NextTickListEntry;
import net.minecraft.world.WorldServer;

import java.util.List;

/** Observe one native scheduled water interval and the same five registered tile ticks. */
final class AcceleratorTickWitness {
    static void observe(WorldServer world, JsonObject proof, JsonObject rows) {
        BlockPos accelerator = new BlockPos(5, 96, 5);
        BlockPos control = new BlockPos(11, 96, 11);
        world.setSpawnPoint(accelerator);
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        world.getGameRules().setOrCreateGameRule("randomTickSpeed", "0");
        place(world, accelerator, CreativeMachineContent.ACCELERATOR.getDefaultState());
        require(world.getTileEntity(accelerator) instanceof TileAccelerator, "No registered Accelerator tile");
        TileEntityFurnace furnace = furnace(world, accelerator.north()), controlFurnace = furnace(world, control.north());
        // WEST comes after EAST; accelerated chest closing cannot consume the first draw before water.
        TileEntityEnderChest chest = chest(world, accelerator.west()), controlChest = chest(world, control.west());
        BlockPos water = accelerator.east(), controlWater = control.east();
        long start = world.getTotalWorldTime();
        long due = fallingWater(world, water), controlDue = fallingWater(world, controlWater);
        require(due == start + 5 && due == controlDue, "Water lanes did not get matching native +5 scheduled updates");
        proof.addProperty("world_tick", start);
        proof.addProperty("water_due_tick", due);
        for (int i = 1; i <= 5; i++) {
            boolean first = i == 1;
            JsonObject row = new JsonObject();
            GeneratorRuntimeProbe.tick(world, () -> {
                sampleWater(row, "before_tiles", world, water, controlWater);
                if (first) {
                    require(world.loadedEntityList.isEmpty(), "Unexpected entity could consume the seeded draw");
                    // Between scheduled block updates and the first native tile pass, seed the real world's
                    // RNG so its next nextInt(40) is zero. The stock world scheduler is not called again here.
                    world.rand.setSeed(0L);
                }
            });
            if (first) proof.addProperty("first_unused_roll", world.rand.nextInt(40));
            row.addProperty("tick", world.getTotalWorldTime());
            sampleWater(row, "after_tiles", world, water, controlWater);
            row.addProperty("near_furnace", furnace.getField(0));
            row.addProperty("control_furnace", controlFurnace.getField(0));
            row.addProperty("near_lid_tenths", Math.round(chest.lidAngle * 10));
            row.addProperty("control_lid_tenths", Math.round(controlChest.lidAngle * 10));
            rows.add("tick_" + i, row);
        }
    }

    private static long fallingWater(WorldServer world, BlockPos pos) {
        require(world.isAirBlock(pos.down()), "Drop cell must begin as air");
        place(world, pos.up(), Blocks.WATER.getDefaultState());
        place(world, pos, Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 8));
        // Read, do not drain, the scheduler. This entry comes from normal BlockDynamicLiquid placement.
        List<NextTickListEntry> pending = world.getPendingBlockUpdates(world.getChunkFromBlockCoords(pos), false);
        if (pending != null) for (NextTickListEntry update : pending) {
            if (pos.equals(update.position) && update.getBlock() == Blocks.FLOWING_WATER) return update.scheduledTime;
        }
        throw new AssertionError("Missing native water schedule at " + pos);
    }

    private static TileEntityFurnace furnace(WorldServer world, BlockPos pos) {
        TileEntityFurnace tile = tile(world, pos, Blocks.LIT_FURNACE, TileEntityFurnace.class);
        tile.setField(0, 5000);
        return tile;
    }

    private static TileEntityEnderChest chest(WorldServer world, BlockPos pos) {
        TileEntityEnderChest tile = tile(world, pos, Blocks.ENDER_CHEST, TileEntityEnderChest.class);
        tile.lidAngle = 1.0F; // Begin the native close animation with no viewers; no player/GUI is simulated.
        return tile;
    }

    private static <T extends TileEntity> T tile(WorldServer world, BlockPos pos, Block block, Class<T> type) {
        place(world, pos, block.getDefaultState());
        TileEntity tile = world.getTileEntity(pos);
        require(type.isInstance(tile), "Wrong native tile at " + pos);
        return type.cast(tile);
    }

    private static void place(WorldServer world, BlockPos pos, IBlockState state) {
        require(world.isAirBlock(pos) && world.setBlockState(pos, state, 2), "Cannot place fixture at " + pos);
    }

    private static void sampleWater(JsonObject row, String phase, WorldServer world, BlockPos near, BlockPos control) {
        row.addProperty("near_" + phase, blockKey(world.getBlockState(near.down())));
        row.addProperty("control_" + phase, blockKey(world.getBlockState(control.down())));
    }

    private static String blockKey(IBlockState state) {
        Block block = state.getBlock();
        return block.getRegistryName() + "@" + block.getMetaFromState(state);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new AssertionError(message);
    }
}
