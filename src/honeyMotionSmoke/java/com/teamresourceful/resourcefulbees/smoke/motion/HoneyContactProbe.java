package com.teamresourceful.resourcefulbees.smoke.motion;

import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import com.teamresourceful.resourcefulbees.smoke.motion.HoneyContactCase.Sample;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;

/** Observe the two native Forge/FFD contact calls without supplying any contact or movement. */
final class HoneyContactProbe {
    static void run(WorldServer world, BlockHoneyLiquid honey, BiConsumer<BlockPos, IBlockState> set) throws IOException {
        world.getChunkProvider().provideChunk(0, 0);
        BlockPos cell = new BlockPos(7, 64, 7);
        // A level stone floor crosses the wet/dry edge. The source has no downhill neighbor.
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            set.accept(cell.add(x, -1, z), Blocks.STONE.getDefaultState());
            set.accept(cell.add(x, 0, z), Blocks.AIR.getDefaultState());
            set.accept(cell.add(x, 1, z), Blocks.AIR.getDefaultState());
        }
        List<String> rows = new ArrayList<>();
        for (HoneyContactCase scene : HoneyContactCase.values()) {
            IBlockState medium = scene.medium == HoneyContactCase.Medium.HONEY ? honey.getDefaultState()
                    : scene.medium == HoneyContactCase.Medium.WATER ? Blocks.WATER.getDefaultState() : Blocks.AIR.getDefaultState();
            set.accept(cell, medium);
            if (scene.medium == HoneyContactCase.Medium.HONEY && honey.getFlowVector(world, cell).lengthSquared() != 0) {
                throw new AssertionError("Expected a stationary honey source");
            }
            ObservedItem item = new ObservedItem(world, cell, scene);
            for (int tick = 1; tick <= 2; tick++) {
                Sample start = item.snapshot();
                item.samples = 0;
                item.ticksExisted++;
                item.onUpdate();
                if (item.isDead) throw new AssertionError(scene + ": iron ingot died");
                rows.add(scene.row(tick, item.samples, item.pre, item.post, start, item.snapshot()));
            }
            item.setDead();
        }
        rows.add(HoneyContactCase.PASS);
        Files.write(Paths.get(HoneyContactCase.RESULT), (String.join("\n", rows) + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW);
    }

    private static final class ObservedItem extends EntityItem {
        private final BlockPos cell;
        private int samples;
        private Sample pre, post;

        ObservedItem(WorldServer world, BlockPos cell, HoneyContactCase scene) {
            super(world, cell.getX() + scene.x, cell.getY() + scene.y, cell.getZ() + .5, new ItemStack(Items.IRON_INGOT));
            this.cell = cell;
            motionX = scene.vx;
            motionY = scene.vy;
            motionZ = 0;
        }

        Sample snapshot() {
            AxisAlignedBB box = getEntityBoundingBox();
            return new Sample(box.maxX - cell.getX(), box.minY - cell.getY(), onGround, isInWater());
        }

        @Override public boolean handleWaterMovement() {
            boolean wet = super.handleWaterMovement();
            if (samples == 0) pre = snapshot();
            if (samples == 1) post = snapshot();
            samples++;
            return wet;
        }
    }
}
