package com.teamresourceful.resourcefulbees.item;

import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockPlanks;
import net.minecraft.block.BlockWoodSlab;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;

import javax.annotation.Nullable;
import java.util.function.Supplier;

/** The seven entries in the archived 26.3 NeoForge waxables data map. */
final class WaxTransitions {
    private static final Pair[] PAIRS = {
            new Pair(() -> Blocks.PLANKS, "waxed_planks"),
            new Pair(() -> Blocks.OAK_FENCE, "waxed_fence"),
            new Pair(() -> Blocks.WOODEN_SLAB, "waxed_slab"),
            new Pair(() -> Blocks.OAK_STAIRS, "waxed_stairs"),
            new Pair(() -> Blocks.WOODEN_PRESSURE_PLATE, "waxed_pressure_plate"),
            new Pair(() -> WaxContent.block("waxed_planks"), "trimmed_waxed_planks"),
            new Pair(() -> WaxContent.block("trimmed_waxed_planks"), "waxed_machine_block")
    };

    private WaxTransitions() {}

    @Nullable
    static IBlockState waxedState(IBlockState source) {
        Block block = source.getBlock();
        boolean doubleSlab = block == Blocks.DOUBLE_WOODEN_SLAB;
        if (block == Blocks.PLANKS && source.getValue(BlockPlanks.VARIANT) != BlockPlanks.EnumType.OAK) return null;
        if ((block == Blocks.WOODEN_SLAB || doubleSlab) && source.getValue(BlockWoodSlab.VARIANT) != BlockPlanks.EnumType.OAK) return null;
        Block unwaxed = doubleSlab ? Blocks.WOODEN_SLAB : block;
        for (Pair pair : PAIRS) {
            if (unwaxed == pair.unwaxed.get()) {
                Block target = WaxContent.block(doubleSlab ? "double_waxed_slab" : pair.waxed);
                return target == null ? null : copySharedProperties(source, target.getDefaultState());
            }
        }
        return null;
    }

    @Nullable
    static Block unwaxedBlock(Block source) {
        // The modern single ID matches all slab types; the reverse provider still returns its default half.
        if (source == WaxContent.block("double_waxed_slab")) return Blocks.WOODEN_SLAB;
        for (Pair pair : PAIRS) {
            if (source == WaxContent.block(pair.waxed)) return pair.unwaxed.get();
        }
        return null;
    }

    // withPropertiesOf: copy shared properties (including FFD's optional waterlogged flag), not legacy wood variants.
    static IBlockState copySharedProperties(IBlockState source, IBlockState target) {
        for (IProperty<?> property : source.getPropertyKeys()) {
            if (target.getPropertyKeys().contains(property)) target = copyProperty(source, target, property);
        }
        return target;
    }

    private static <T extends Comparable<T>> IBlockState copyProperty(IBlockState source, IBlockState target, IProperty<T> property) {
        return target.withProperty(property, source.getValue(property));
    }

    private static final class Pair {
        private final Supplier<Block> unwaxed;
        private final String waxed;

        private Pair(Supplier<Block> unwaxed, String waxed) {
            this.unwaxed = unwaxed;
            this.waxed = waxed;
        }
    }
}
