package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.creative.TileAccelerator;
import com.teamresourceful.resourcefulbees.creative.TileCreativeGenerator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.energy.CapabilityEnergy;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.fml.common.FMLLog;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

import static com.teamresourceful.resourcefulbees.registry.CreativeMachineContent.ACCELERATOR;
import static com.teamresourceful.resourcefulbees.registry.CreativeMachineContent.GENERATOR;
import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class CreativeMachineChecks {
    static void models(Minecraft client) {
        ModelManager manager = client.getRenderItem().getItemModelMesher().getModelManager();
        require(client.getBlockRendererDispatcher().getModelForState(GENERATOR.getDefaultState()) != manager.getMissingModel(),
                "Creative generator missing its original model");
    }

    static void verify(WorldServer world, BlockPos pos) {
        require(Item.getItemFromBlock(GENERATOR) == Items.AIR && Item.getItemFromBlock(ACCELERATOR) == Items.AIR,
                "Creative block-only machines gained an item form");
        List<BlockPos> fixtures = new ArrayList<>();
        try {
            world.setBlockState(pos, GENERATOR.getDefaultState());
            fixtures.add(pos);
            TileCreativeGenerator generator = (TileCreativeGenerator) world.getTileEntity(pos);
            require(generator != null && !generator.hasCapability(CapabilityEnergy.ENERGY, EnumFacing.UP), "Creative generator exposed storage or lacks a tile");
            Receiver[] receivers = new Receiver[6];
            for (EnumFacing side : EnumFacing.values()) {
                // Only the original query-side must work. The WEST fixture deliberately exposes the other side.
                EnumFacing expectedSide = side == EnumFacing.WEST ? side.getOpposite() : side;
                receivers[side.getIndex()] = new Receiver(expectedSide, side == EnumFacing.DOWN ? 10000 : Integer.MAX_VALUE);
                at(world, fixtures, pos.offset(side), receivers[side.getIndex()]);
            }
            generator.update();
            for (EnumFacing side : EnumFacing.values()) {
                int expected = side == EnumFacing.DOWN || side == EnumFacing.WEST ? 0 : Integer.MAX_VALUE;
                require(receivers[side.getIndex()].energy.getEnergyStored() == expected, "Unexpected creative RF transaction at " + side);
            }
            // Replacing a neighbor must not leave the generator writing to a stale receiver.
            Receiver replacement = new Receiver(EnumFacing.DOWN, Integer.MAX_VALUE);
            world.setTileEntity(pos.down(), replacement);
            generator.update();
            require(replacement.energy.getEnergyStored() == Integer.MAX_VALUE && receivers[EnumFacing.DOWN.getIndex()].energy.getEnergyStored() == 0,
                    "Creative generator used a stale capability");
        } finally { clear(world, fixtures); }
        FMLLog.log.info("[coal smoke] Verified creative generator registry, six directions, all-or-nothing maximal RF and neighbor replacement");

        try {
            world.setBlockState(pos, ACCELERATOR.getDefaultState());
            fixtures.add(pos);
            TileAccelerator accelerator = (TileAccelerator) world.getTileEntity(pos);
            require(accelerator != null, "Accelerator lacks a tile");
            Counter simple = new Counter(false);
            Counter failing = new Counter(true);
            Counter remote = new Counter(false);
            at(world, fixtures, pos.west(), simple);
            at(world, fixtures, pos.down(), failing);
            at(world, fixtures, pos.south(2), remote);
            world.setBlockState(pos.east(), ACCELERATOR.getDefaultState());
            fixtures.add(pos.east());
            accelerator.update();
            require(simple.calls == 384 && failing.calls == 1 && remote.calls == 0,
                    "Accelerator did not tick only adjacent eligible tiles or propagated a neighbor exception");
            require(world.getTileEntity(pos.east()) instanceof TileAccelerator, "Neighbor accelerator disappeared");
        } finally { clear(world, fixtures); }
        FMLLog.log.info("[coal smoke] Verified accelerator's 384 extra ticks, adjacency, recursion guard and exception isolation");
    }

    private static void at(WorldServer world, List<BlockPos> fixtures, BlockPos pos, TileEntity tile) {
        world.setBlockState(pos, Blocks.DISPENSER.getDefaultState());
        fixtures.add(pos);
        world.setTileEntity(pos, tile);
    }

    private static void clear(WorldServer world, List<BlockPos> fixtures) {
        for (BlockPos pos : fixtures) world.setBlockToAir(pos);
        fixtures.clear();
    }

    private static final class Receiver extends TileEntity {
        private final EnergyStorage energy;
        private final EnumFacing side;
        private Receiver(EnumFacing side, int limit) {
            this.side = side;
            energy = new EnergyStorage(limit);
        }
        @Override @Nullable public <T> T getCapability(Capability<T> capability, @Nullable EnumFacing from) {
            if (capability == CapabilityEnergy.ENERGY && from == side) return CapabilityEnergy.ENERGY.cast(energy);
            return super.getCapability(capability, from);
        }
    }

    private static final class Counter extends TileEntity implements ITickable {
        private final boolean fails;
        private int calls;
        private Counter(boolean fails) { this.fails = fails; }
        @Override public void update() {
            calls++;
            if (fails) throw new IllegalStateException("intentional incompatible neighbor");
        }
    }
}
