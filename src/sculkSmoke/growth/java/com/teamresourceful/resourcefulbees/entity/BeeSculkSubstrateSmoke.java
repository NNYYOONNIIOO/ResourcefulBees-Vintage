package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.smoke.growth.SculkGrowthEvidence;
import net.minecraft.block.Block;
import net.minecraft.block.BlockSandStone;
import net.minecraft.block.BlockStone;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.block.BlockSculkVein;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.vibration.SculkSpread;

import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

/** Runs only inside the dedicated-side Forge growth probe, after the actual block registries have loaded. */
public final class BeeSculkSubstrateSmoke {
    private static final String FFD = "farmers_future_delight";
    private static final int CHARGE = 6;
    private static final long CONVERSION_SEED = 2L;

    private BeeSculkSubstrateSmoke() {}

    public static void verify(WorldServer world, BlockPos pad) {
        Set<IBlockState> projection = projectedStates();
        Set<IBlockState> savedStates = new LinkedHashSet<>();
        int checked = 0;
        for (Block block : ForgeRegistries.BLOCKS) {
            String namespace = block.getRegistryName().getResourceDomain();
            if (!FFD.equals(namespace) && !"minecraft".equals(namespace)) continue;
            for (IBlockState state : block.getBlockState().getValidStates()) {
                boolean expected = projection.contains(state);
                if (BeeSculkCursor.isReplaceableSubstrate(state) != expected) {
                    throw new AssertionError("Expected eligibility " + expected + " for registered state " + state);
                }
                if (expected) savedStates.add(block.getStateFromMeta(block.getMetaFromState(state)));
                ++checked;
            }
        }
        for (String missing : Arrays.asList("cinnabar", "sulfur", "pale_moss_block")) {
            require(!ForgeRegistries.BLOCKS.containsKey(new ResourceLocation("minecraft", missing))
                            && !ForgeRegistries.BLOCKS.containsKey(new ResourceLocation(FFD, missing)),
                    "Previously missing tag member is now registered: " + missing);
        }

        BlockPos nativePad = pad.east(16);
        world.getChunkFromBlockCoords(pad);
        world.getChunkFromBlockCoords(nativePad);
        require(world.isAreaLoaded(pad, 3, false) && world.isAreaLoaded(nativePad, 3, false), "Pads are not loaded");
        for (IBlockState state : savedStates) compareConversion(world, pad, nativePad, state, true);
        compareConversion(world, pad, nativePad, Blocks.COBBLESTONE.getDefaultState(), false);
        compareConversion(world, pad, nativePad, FFDBlocks.COBBLED_DEEPSLATE.getDefaultState(), false);
        compareConversion(world, pad, nativePad, FFDBlocks.POLISHED_BASALT.getDefaultState(), false);
        verifyMovement(world, pad);
        SculkGrowthEvidence.note("substrate", "Compared %s registered states to the 26.3 projection, including %s saved substrate states"
                + " converted in world with native cursor/RNG agreement", checked, savedStates.size());
    }

    private static Set<IBlockState> projectedStates() {
        // Independent fixture: expand 26.3's fixed sculk_replaceable tag, not FFD's predicate.
        // Full legacy IDs below account for coarse dirt/podzol, both sands and all 16 dyed terracottas.
        Set<IBlockState> expected = new HashSet<>();
        for (Block block : Arrays.asList(Blocks.DIRT, Blocks.GRASS, Blocks.MYCELIUM, Blocks.HARDENED_CLAY,
                Blocks.STAINED_HARDENED_CLAY, Blocks.NETHERRACK, Blocks.SAND, Blocks.GRAVEL,
                Blocks.SOUL_SAND, Blocks.CLAY, Blocks.END_STONE)) {
            expected.addAll(block.getBlockState().getValidStates());
        }
        for (BlockStone.EnumType type : Arrays.asList(BlockStone.EnumType.STONE, BlockStone.EnumType.GRANITE,
                BlockStone.EnumType.DIORITE, BlockStone.EnumType.ANDESITE)) {
            expected.add(Blocks.STONE.getDefaultState().withProperty(BlockStone.VARIANT, type));
        }
        expected.add(Blocks.SANDSTONE.getStateFromMeta(0));
        expected.add(Blocks.RED_SANDSTONE.getStateFromMeta(0));
        for (String path : ("basalt blackstone calcite crimson_nylium deepslate dripstone_block moss_block mud "
                + "muddy_mangrove_roots rooted_dirt smooth_basalt soul_soil tuff warped_nylium").split(" ")) {
            ResourceLocation id = new ResourceLocation(FFD, path);
            require(ForgeRegistries.BLOCKS.containsKey(id), "Missing pinned terrain block " + id);
            expected.addAll(ForgeRegistries.BLOCKS.getValue(id).getBlockState().getValidStates());
        }
        return expected;
    }

    private static void compareConversion(WorldServer world, BlockPos beePad, BlockPos nativePad, IBlockState substrate,
                                          boolean converts) {
        buildPad(world, beePad, substrate);
        buildPad(world, nativePad, substrate);
        world.rand.setSeed(CONVERSION_SEED);
        BeeSculkCursor bee = new BeeSculkCursor(beePad, CHARGE);
        bee.update(world, beePad);
        long next = world.rand.nextLong();
        world.rand.setSeed(CONVERSION_SEED);
        SculkSpread.Cursor nativeCursor = new SculkSpread.Cursor(nativePad, CHARGE);
        nativeCursor.update(world, nativePad);
        require(next == world.rand.nextLong(), "Different RNG consumption for " + substrate);

        IBlockState result = converts ? FFDBlocks.SCULK.getDefaultState() : substrate;
        require(world.getBlockState(beePad.east()).equals(result), "Wrong converted state for " + substrate);
        require(!converts || bee.charge == CHARGE - 1, "Wrong conversion cost for " + substrate);
        require(relativeNbt(bee.write(), beePad).equals(relativeNbt(nativeCursor.write(), nativePad)),
                "Different cursor state for " + substrate + ": " + bee.write() + " vs " + nativeCursor.write());
        for (BlockPos offset : BlockPos.getAllInBoxMutable(new BlockPos(-2, -2, -2), new BlockPos(2, 2, 2))) {
            BlockPos a = beePad.add(offset);
            BlockPos b = nativePad.add(offset);
            require(world.getBlockState(a).equals(world.getBlockState(b)), "Different blocks for " + substrate + " at " + offset);
        }
        clear(world, beePad);
        clear(world, nativePad);
    }

    private static void buildPad(WorldServer world, BlockPos pad, IBlockState substrate) {
        require(world.setBlockState(pad.down(), Blocks.OBSIDIAN.getDefaultState(), 3)
                        && world.setBlockState(pad.east(), substrate, 3),
                "Could not place substrate " + substrate + " at " + pad);
    }

    private static NBTTagCompound relativeNbt(NBTTagCompound cursor, BlockPos pad) {
        cursor.setLong("Pos", BlockPos.fromLong(cursor.getLong("Pos")).subtract(pad).toLong());
        return cursor;
    }

    private static void clear(WorldServer world, BlockPos pad) {
        for (BlockPos pos : BlockPos.getAllInBoxMutable(pad.add(-2, -2, -2), pad.add(2, 2, 2))) {
            if (!world.isAirBlock(pos)) world.setBlockToAir(pos);
        }
    }

    private static void verifyMovement(WorldServer world, BlockPos pad) {
        // Two adjacent veins with down faces. The origin has nothing to convert. Seed 1 visits EAST first.
        BlockPos east = pad.east();
        BlockPos west = pad.west();
        IBlockState chiseled = Blocks.SANDSTONE.getDefaultState().withProperty(BlockSandStone.TYPE, BlockSandStone.EnumType.CHISELED);
        require(world.setBlockState(east.down(), chiseled, 3)
                        && world.setBlockState(west.down(), Blocks.SANDSTONE.getDefaultState(), 3)
                        && BlockSculkVein.growFace(world, east, EnumFacing.DOWN, false)
                        && BlockSculkVein.growFace(world, west, EnumFacing.DOWN, false), "Could not build movement fixture");
        world.rand.setSeed(1);
        SculkSpread.Cursor nativeCursor = new SculkSpread.Cursor(pad, CHARGE);
        nativeCursor.update(world, pad);
        require(nativeCursor.pos.equals(east), "Native control did not prefer the chiseled sandstone vein");
        world.rand.setSeed(1);
        BeeSculkCursor bee = new BeeSculkCursor(pad, CHARGE);
        bee.update(world, pad);
        require(bee.pos.equals(west) && bee.charge == CHARGE, "Bee cursor did not prefer the ordinary sandstone vein");
        require(world.getBlockState(east.down()).equals(chiseled), "Chiseled sandstone was changed on movement");
        SculkGrowthEvidence.note("substrate", "Movement seed 1: native cursor chose chiseled sandstone, bee chose ordinary sandstone");
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
