package local.rb26.item;

import com.teamresourceful.resourcefulbees.smoke.motion.HoneyContactCase;
import com.teamresourceful.resourcefulbees.smoke.motion.HoneyContactCase.Sample;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

/** Observe the native NeoForge item interaction box through two complete ticks. */
final class HoneyContactReference {
    static void run(ServerLevel world, BlockPos cell, FlowingFluid honey, Path profile) {
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            set(world, cell.offset(x, -1, z), Blocks.STONE.defaultBlockState());
            set(world, cell.offset(x, 0, z), Blocks.AIR.defaultBlockState());
            set(world, cell.offset(x, 1, z), Blocks.AIR.defaultBlockState());
        }
        List<String> rows = new ArrayList<>();
        for (var scene : HoneyContactCase.values()) {
            var state = switch (scene.medium) {
                case HONEY -> honey.getSource(false).createLegacyBlock();
                case WATER -> Blocks.WATER.defaultBlockState();
                case AIR -> Blocks.AIR.defaultBlockState();
            };
            set(world, cell, state);
            if (scene.medium == HoneyContactCase.Medium.HONEY) {
                var fluid = world.getFluidState(cell);
                if (fluid.getType() != honey || !fluid.isSource() || fluid.getHeight(world, cell) != 8F / 9F
                        || fluid.getFlow(world, cell).lengthSqr() != 0) {
                    throw new AssertionError("Expected a stationary honey source at height 8F / 9F");
                }
            }
            var item = new ObservedItem(world, cell, scene);
            for (int tick = 1; tick <= 2; tick++) {
                var start = item.snapshot();
                item.samples = 0;
                item.commonTick();
                item.tick();
                if (!item.isAlive()) throw new AssertionError(scene + ": iron ingot died");
                rows.add(scene.row(tick, item.samples, item.pre, item.post, start, item.snapshot()));
            }
            item.discard();
        }
        rows.add(HoneyContactCase.PASS);
        try {
            Files.writeString(profile.resolve(HoneyContactCase.RESULT), String.join("\n", rows) + "\n", StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void set(ServerLevel world, BlockPos at, BlockState state) {
        if (world.getBlockState(at) != state
                && !world.setBlock(at, state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE)) {
            throw new AssertionError("Could not stage " + at + " / " + state);
        }
    }

    private static final class ObservedItem extends ItemEntity {
        private final BlockPos cell;
        private int samples;
        private Sample pre, post;

        ObservedItem(ServerLevel world, BlockPos cell, HoneyContactCase scene) {
            super(world, cell.getX() + scene.x, cell.getY() + scene.y, cell.getZ() + .5, new ItemStack(Items.IRON_INGOT));
            this.cell = cell;
            setDeltaMovement(scene.vx, scene.vy, 0);
        }

        Sample snapshot() {
            var box = getBoundingBox();
            return new Sample(box.maxX - cell.getX(), box.minY - cell.getY(), onGround(), isInWater());
        }

        @Override protected boolean updateFluidInteraction() {
            boolean found = super.updateFluidInteraction();
            if (samples == 0) pre = snapshot();
            if (samples == 1) post = snapshot();
            samples++;
            return found;
        }
    }
}
