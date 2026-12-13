package com.teamresourceful.resourcefulbees.item;

import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import com.teamresourceful.resourcefulbees.testing.WaxTestRegistries;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFence;
import net.minecraft.block.BlockPlanks;
import net.minecraft.block.BlockPressurePlate;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockWoodSlab;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import java.io.IOException;
import java.util.Collections;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.item.WaxInteractionFixture.POS;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class WaxOffTest {
    @BeforeClass public static void registerWax() { WaxTestRegistries.register(); }

    @Test
    public void allSevenArchivedReverseTransformsUseTheDefaultTargetOnAnyFace() throws IOException {
        JsonObject entries = WaxInteractionFixture.archivedWaxables();
        Map<String, Block> legacy = ImmutableMap.<String, Block>builder()
                .put("minecraft:oak_planks", Blocks.PLANKS)
                .put("minecraft:oak_fence", Blocks.OAK_FENCE)
                .put("minecraft:oak_slab", Blocks.WOODEN_SLAB)
                .put("minecraft:oak_stairs", Blocks.OAK_STAIRS)
                .put("minecraft:oak_pressure_plate", Blocks.WOODEN_PRESSURE_PLATE)
                .put("resourcefulbees:waxed_planks", WaxContent.block("waxed_planks"))
                .put("resourcefulbees:trimmed_waxed_planks", WaxContent.block("trimmed_waxed_planks")).build();
        assertEquals(legacy.size(), entries.entrySet().size());
        for (Map.Entry<String, Block> link : legacy.entrySet()) {
            JsonObject rule = entries.getAsJsonObject(link.getKey()).getAsJsonObject("value");
            assertTrue(link.getKey(), !rule.has("generate_block_transform") || rule.get("generate_block_transform").getAsBoolean());
            Block source = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(rule.get("waxed").getAsString()));
            assertNotNull(source);
            for (EnumHand hand : EnumHand.values()) {
                for (EnumFacing face : EnumFacing.values()) {
                    WaxInteractionFixture use = new WaxInteractionFixture(source.getDefaultState());
                    assertWaxOff(use, link.getValue().getDefaultState(), hand, face);
                }
            }
        }
    }

    @Test
    public void waxedSlabTopAndDoubleBothBecomeOneDryBottomOakHalf() {
        IBlockState oak = Blocks.WOODEN_SLAB.getDefaultState();
        assertSame(BlockPlanks.EnumType.OAK, oak.getValue(BlockWoodSlab.VARIANT));
        assertSame(BlockSlab.EnumBlockHalf.BOTTOM, oak.getValue(BlockSlab.HALF));
        IBlockState top = waxed("waxed_slab").withProperty(BlockSlab.HALF, BlockSlab.EnumBlockHalf.TOP);
        IBlockState doubleSlab = waxed("double_waxed_slab");
        assertFalse(doubleSlab.getPropertyKeys().contains(BlockSlab.HALF));
        for (IBlockState source : new IBlockState[] {top, doubleSlab}) {
            assertWaxOff(new WaxInteractionFixture(source), oak, EnumHand.MAIN_HAND, EnumFacing.UP);
        }
    }

    @Test
    public void stairResetsToNorthBottomAndGetsItsCornerFromNeighbors() {
        IBlockState source = waxed("waxed_stairs").withProperty(BlockStairs.FACING, EnumFacing.SOUTH)
                .withProperty(BlockStairs.HALF, BlockStairs.EnumHalf.TOP)
                .withProperty(BlockStairs.SHAPE, BlockStairs.EnumShape.INNER_RIGHT);
        IBlockState oak = Blocks.OAK_STAIRS.getDefaultState();
        WaxInteractionFixture use = new WaxInteractionFixture(source);
        use.world.states.put(POS.north(), oak.withProperty(BlockStairs.FACING, EnumFacing.WEST));
        assertWaxOff(use, oak, EnumHand.MAIN_HAND, EnumFacing.DOWN);
        assertSame(EnumFacing.NORTH, use.state().getValue(BlockStairs.FACING));
        assertSame(BlockStairs.EnumHalf.BOTTOM, use.state().getValue(BlockStairs.HALF));
        assertSame(BlockStairs.EnumShape.STRAIGHT, use.state().getValue(BlockStairs.SHAPE));
        assertSame(BlockStairs.EnumShape.OUTER_LEFT, use.state().getActualState(use.world, POS).getValue(BlockStairs.SHAPE));
        use.world.states.remove(POS.north());
        assertSame(BlockStairs.EnumShape.STRAIGHT, use.state().getActualState(use.world, POS).getValue(BlockStairs.SHAPE));
    }

    @Test
    public void fenceDoesNotInheritArmsAndRecomputesItsConnections() {
        WaxInteractionFixture use = new WaxInteractionFixture(waxed("waxed_fence").withProperty(BlockFence.NORTH, true));
        use.world.states.put(POS.east(), Blocks.SPRUCE_FENCE.getDefaultState());
        use.world.states.put(POS.west(), Blocks.STONE.getDefaultState());
        use.world.states.put(POS.south(), Blocks.NETHER_BRICK_FENCE.getDefaultState());
        assertWaxOff(use, Blocks.OAK_FENCE.getDefaultState(), EnumHand.MAIN_HAND, EnumFacing.NORTH);
        IBlockState actual = use.state().getActualState(use.world, POS);
        assertFalse(actual.getValue(BlockFence.NORTH));
        assertFalse(actual.getValue(BlockFence.SOUTH));
        assertTrue(actual.getValue(BlockFence.EAST));
        assertTrue(actual.getValue(BlockFence.WEST));
    }

    @Test
    public void pressurePlateStartsUnpoweredAndRequiresLegacySupport() {
        IBlockState source = waxed("waxed_pressure_plate").withProperty(BlockPressurePlate.POWERED, true);
        WaxInteractionFixture supported = new WaxInteractionFixture(source);
        supported.world.states.put(POS.down(), Blocks.OAK_FENCE.getDefaultState());
        assertWaxOff(supported, Blocks.WOODEN_PRESSURE_PLATE.getDefaultState(), EnumHand.MAIN_HAND, EnumFacing.UP);
        assertFalse(supported.state().getValue(BlockPressurePlate.POWERED));

        WaxInteractionFixture unsupported = new WaxInteractionFixture(source);
        unsupported.world.states.remove(POS.down());
        assertWaxOff(unsupported, Blocks.AIR.getDefaultState(), EnumHand.MAIN_HAND, EnumFacing.UP);
    }

    @Test
    public void inverseNeverCopiesTheFfdWetFlag() {
        Block source = WaxContent.block("waxed_fence");
        IBlockState wet = new BlockStateContainer(source, BlockFence.NORTH, BlockFence.SOUTH, BlockFence.EAST,
                BlockFence.WEST, WaterloggedBlockApi.UNIVERSAL_WATERLOGGED).getBaseState()
                .withProperty(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED, true);
        assertTrue(WaterloggedBlockApi.isWaterlogged(wet));
        WaxInteractionFixture use = new WaxInteractionFixture(wet);
        assertWaxOff(use, Blocks.OAK_FENCE.getDefaultState(), EnumHand.MAIN_HAND, EnumFacing.UP);
        assertFalse(WaterloggedBlockApi.isWaterlogged(use.state()));
    }

    @Test
    public void nonAxesAndUnlistedWaxBlocksPassThrough() {
        IBlockState fence = waxed("waxed_fence");
        for (Item tool : new Item[] {Items.IRON_PICKAXE, Items.SHEARS, Items.IRON_HOE}) {
            WaxInteractionFixture use = new WaxInteractionFixture(fence);
            ItemStack held = new ItemStack(tool);
            use.player.setHeldItem(EnumHand.MAIN_HAND, held);
            assertFalse(click(use, EnumHand.MAIN_HAND, EnumFacing.UP).isCanceled());
            assertSame(fence, use.state());
            assertEquals(0, held.getItemDamage());
            assertTrue(use.world.sounds.isEmpty());
        }
        for (String id : new String[] {"wax_block", "waxed_fence_gate", "waxed_door", "waxed_button",
                "waxed_trapdoor", "waxed_sign", "stripped_waxed_log"}) {
            IBlockState source = waxed(id);
            WaxInteractionFixture use = new WaxInteractionFixture(source);
            ItemStack axe = new ItemStack(Items.IRON_AXE);
            use.player.setHeldItem(EnumHand.MAIN_HAND, axe);
            assertFalse(id, click(use, EnumHand.MAIN_HAND, EnumFacing.UP).isCanceled());
            assertSame(id, source, use.state());
            assertEquals(0, axe.getItemDamage());
            assertTrue(use.world.sounds.isEmpty());
        }
    }

    @Test
    public void deniedFailedAndClientClicksDoNotMutateOrDamageTheAxe() {
        IBlockState source = waxed("waxed_fence");
        WaxInteractionFixture server = new WaxInteractionFixture(source);
        ItemStack axe = new ItemStack(Items.IRON_AXE);
        server.player.setHeldItem(EnumHand.MAIN_HAND, axe);
        PlayerInteractEvent.RightClickBlock denied = server.click(EnumHand.MAIN_HAND, EnumFacing.UP);
        denied.setUseItem(Event.Result.DENY);
        WaxAxeInteraction.onAxeUse(denied);
        assertFalse(denied.isCanceled());
        server.world.rejectWrite = true;
        assertFalse(click(server, EnumHand.MAIN_HAND, EnumFacing.UP).isCanceled());
        assertSame(source, server.state());
        assertEquals(0, axe.getItemDamage());
        assertTrue(server.world.sounds.isEmpty());
        assertTrue(server.world.capturedBlockSnapshots.isEmpty());
        assertFalse(server.world.captureBlockSnapshots);

        WaxInteractionFixture client = new WaxInteractionFixture(source, true);
        client.player.setHeldItem(EnumHand.OFF_HAND, axe);
        PlayerInteractEvent.RightClickBlock predicted = click(client, EnumHand.OFF_HAND, EnumFacing.UP);
        assertTrue(predicted.isCanceled());
        assertSame(EnumActionResult.SUCCESS, predicted.getCancellationResult());
        assertSame(source, client.state());
        assertEquals(0, axe.getItemDamage());
        assertTrue(client.world.sounds.isEmpty());
    }

    private static void assertWaxOff(WaxInteractionFixture use, IBlockState target, EnumHand hand, EnumFacing face) {
        ItemStack axe = new ItemStack(Items.IRON_AXE);
        use.player.setHeldItem(hand, axe);
        PlayerInteractEvent.RightClickBlock event = click(use, hand, face);
        assertTrue(event.isCanceled());
        assertSame(EnumActionResult.SUCCESS, event.getCancellationResult());
        assertSame(target, use.state());
        assertEquals(1, axe.getItemDamage());
        assertEquals(11, use.world.flags);
        assertEquals(Collections.singletonList(FFDSounds.AXE_WAX_OFF), use.world.sounds);
        assertTrue(use.world.capturedBlockSnapshots.isEmpty());
        assertFalse(use.world.captureBlockSnapshots);
    }

    private static PlayerInteractEvent.RightClickBlock click(WaxInteractionFixture use, EnumHand hand, EnumFacing face) {
        PlayerInteractEvent.RightClickBlock event = use.click(hand, face);
        WaxAxeInteraction.onAxeUse(event);
        return event;
    }

    private static IBlockState waxed(String name) { return WaxContent.block(name).getDefaultState(); }
}
