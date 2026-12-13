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
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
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
import java.util.Map;

import static com.teamresourceful.resourcefulbees.item.WaxInteractionFixture.POS;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class WaxForwardTest {
    @BeforeClass public static void registerWax() { WaxTestRegistries.register(); }

    @Test
    public void allSevenArchivedEntriesMapToTheRegisteredBlock() throws IOException {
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
        for (Map.Entry<String, Block> entry : legacy.entrySet()) {
            IBlockState target = WaxTransitions.waxedState(entry.getValue().getDefaultState());
            assertNotNull(entry.getKey(), target);
            String id = entries.getAsJsonObject(entry.getKey()).getAsJsonObject("value").get("waxed").getAsString();
            assertSame(entry.getKey(), ForgeRegistries.BLOCKS.getValue(new ResourceLocation(id)), target.getBlock());
        }
    }

    @Test
    public void eitherItemWaxesEachShapeAndKeepsItsStoredProperties() {
        checkBoth(Blocks.OAK_FENCE.getDefaultState(), waxed("waxed_fence"));
        for (BlockSlab.EnumBlockHalf half : BlockSlab.EnumBlockHalf.values()) {
            checkBoth(Blocks.WOODEN_SLAB.getDefaultState().withProperty(BlockSlab.HALF, half),
                    waxed("waxed_slab").withProperty(BlockSlab.HALF, half));
        }
        checkBoth(Blocks.DOUBLE_WOODEN_SLAB.getDefaultState(), waxed("double_waxed_slab"));
        for (EnumFacing facing : EnumFacing.HORIZONTALS) {
            for (BlockStairs.EnumHalf half : BlockStairs.EnumHalf.values()) {
                checkBoth(Blocks.OAK_STAIRS.getDefaultState().withProperty(BlockStairs.FACING, facing).withProperty(BlockStairs.HALF, half),
                        waxed("waxed_stairs").withProperty(BlockStairs.FACING, facing).withProperty(BlockStairs.HALF, half));
            }
        }
        for (boolean powered : new boolean[] {false, true}) {
            checkBoth(Blocks.WOODEN_PRESSURE_PLATE.getDefaultState().withProperty(BlockPressurePlate.POWERED, powered),
                    waxed("waxed_pressure_plate").withProperty(BlockPressurePlate.POWERED, powered));
        }
    }

    @Test
    public void fenceConnectionsAndStairCornerUseTheExistingNeighbors() {
        WaxInteractionFixture fence = new WaxInteractionFixture(Blocks.OAK_FENCE.getDefaultState());
        fence.world.states.put(POS.east(), Blocks.SPRUCE_FENCE.getDefaultState());
        fence.world.states.put(POS.north(), Blocks.STONE.getDefaultState());
        fence.world.states.put(POS.south(), Blocks.NETHER_BRICK_FENCE.getDefaultState());
        assertEquals(EnumActionResult.SUCCESS, dripWax(fence, EnumHand.MAIN_HAND));
        IBlockState connected = fence.state().getActualState(fence.world, POS);
        assertTrue(connected.getValue(BlockFence.EAST));
        assertTrue(connected.getValue(BlockFence.NORTH));
        assertFalse(connected.getValue(BlockFence.SOUTH));
        assertFalse(connected.getValue(BlockFence.WEST));

        IBlockState stairs = Blocks.OAK_STAIRS.getDefaultState().withProperty(BlockStairs.FACING, EnumFacing.SOUTH)
                .withProperty(BlockStairs.HALF, BlockStairs.EnumHalf.TOP);
        WaxInteractionFixture corner = new WaxInteractionFixture(stairs);
        corner.world.states.put(POS.south(), stairs.withProperty(BlockStairs.FACING, EnumFacing.EAST));
        IBlockState before = stairs.getActualState(corner.world, POS);
        assertSame(BlockStairs.EnumShape.OUTER_LEFT, before.getValue(BlockStairs.SHAPE));
        assertEquals(EnumActionResult.SUCCESS, dripWax(corner, EnumHand.MAIN_HAND));
        assertSame(before.getValue(BlockStairs.SHAPE), corner.state().getActualState(corner.world, POS).getValue(BlockStairs.SHAPE));
    }

    @Test
    public void sharedFfdPropertyIsCopiedWhenPresentOnBothStates() {
        // Simulate just the optional property that the FFD transformer injects, not full wet gameplay.
        Block source = waterloggableShapeFixture();
        Block target = waterloggableShapeFixture();
        IBlockState wet = source.getDefaultState().withProperty(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED, true);
        IBlockState dry = target.getDefaultState().withProperty(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED, false);
        assertTrue(WaxTransitions.copySharedProperties(wet, dry).getValue(WaterloggedBlockApi.UNIVERSAL_WATERLOGGED));
        assertSame(Blocks.STONE.getDefaultState(), WaxTransitions.copySharedProperties(wet, Blocks.STONE.getDefaultState()));
    }

    @Test
    public void noExtraWoodFamiliesOrUnlistedBlocksAreWaxable() {
        for (BlockPlanks.EnumType type : BlockPlanks.EnumType.values()) {
            if (type == BlockPlanks.EnumType.OAK) continue;
            assertNull(WaxTransitions.waxedState(Blocks.PLANKS.getDefaultState().withProperty(BlockPlanks.VARIANT, type)));
            for (Block slab : new Block[] {Blocks.WOODEN_SLAB, Blocks.DOUBLE_WOODEN_SLAB}) {
                assertNull(WaxTransitions.waxedState(slab.getDefaultState().withProperty(BlockWoodSlab.VARIANT, type)));
            }
        }
        for (Block block : new Block[] {Blocks.SPRUCE_FENCE, Blocks.SPRUCE_STAIRS, Blocks.STONE_PRESSURE_PLATE,
                Blocks.TRAPDOOR, Blocks.OAK_FENCE_GATE, Blocks.OAK_DOOR, Blocks.WOODEN_BUTTON, Blocks.LOG,
                WaxContent.block("waxed_machine_block"), WaxContent.block("waxed_log"), WaxContent.block("stripped_waxed_log")}) {
            assertNull(block.getRegistryName().toString(), WaxTransitions.waxedState(block.getDefaultState()));
        }
    }

    @Test
    public void honeycombMatchesTheEffectiveItemAndMetadataAndHonorsDeniedItemUse() {
        WaxInteractionFixture use = new WaxInteractionFixture(Blocks.OAK_FENCE.getDefaultState());
        ItemStack held = new ItemStack(Items.DYE, 2, 4);
        use.player.setHeldItem(EnumHand.MAIN_HAND, held);
        PlayerInteractEvent.RightClickBlock wrongMeta = use.click(EnumHand.MAIN_HAND, EnumFacing.UP);
        ItemWax.waxWithHoneycomb(wrongMeta, () -> new ItemStack(Items.DYE, 1, 3));
        assertFalse(wrongMeta.isCanceled());
        PlayerInteractEvent.RightClickBlock missing = use.click(EnumHand.MAIN_HAND, EnumFacing.UP);
        ItemWax.waxWithHoneycomb(missing, () -> ItemStack.EMPTY);
        assertFalse(missing.isCanceled());
        PlayerInteractEvent.RightClickBlock denied = use.click(EnumHand.MAIN_HAND, EnumFacing.UP);
        denied.setUseItem(Event.Result.DENY);
        ItemWax.waxWithHoneycomb(denied, held::copy);
        assertFalse(denied.isCanceled());
        assertSame(Blocks.OAK_FENCE.getDefaultState(), use.state());
        assertEquals(2, held.getCount());
        assertTrue(use.world.sounds.isEmpty());
    }

    @Test
    public void clientDoesNotMutateAndCreativeAndFailedWritesDoNotConsumeWax() {
        IBlockState oak = Blocks.WOODEN_PRESSURE_PLATE.getDefaultState();
        WaxInteractionFixture client = new WaxInteractionFixture(oak, true);
        assertEquals(EnumActionResult.SUCCESS, dripWax(client, EnumHand.MAIN_HAND));
        assertSame(oak, client.state());
        assertEquals(2, client.player.getHeldItemMainhand().getCount());
        assertTrue(client.world.sounds.isEmpty());

        WaxInteractionFixture creative = new WaxInteractionFixture(oak);
        creative.player.capabilities.isCreativeMode = true;
        assertEquals(EnumActionResult.SUCCESS, dripWax(creative, EnumHand.MAIN_HAND));
        assertSame(waxed("waxed_pressure_plate"), creative.state());
        assertEquals(2, creative.player.getHeldItemMainhand().getCount());

        WaxInteractionFixture rejected = new WaxInteractionFixture(oak);
        rejected.world.rejectWrite = true;
        assertEquals(EnumActionResult.FAIL, dripWax(rejected, EnumHand.MAIN_HAND));
        assertSame(oak, rejected.state());
        assertEquals(2, rejected.player.getHeldItemMainhand().getCount());
        assertTrue(rejected.world.sounds.isEmpty());
    }

    @Test
    public void existingDripWaxPlankChainKeepsItsLegacySoundAndScope() {
        WaxInteractionFixture use = new WaxInteractionFixture(Blocks.PLANKS.getDefaultState());
        for (String name : new String[] {"waxed_planks", "trimmed_waxed_planks", "waxed_machine_block"}) {
            assertEquals(EnumActionResult.SUCCESS, dripWax(use, EnumHand.MAIN_HAND));
            assertSame(waxed(name), use.state());
            assertSame(FFDSounds.HONEYCOMB_WAX_ON, use.world.sounds.get(use.world.sounds.size() - 1));
        }
        assertEquals(EnumActionResult.PASS, dripWax(use, EnumHand.MAIN_HAND));
        assertEquals(3, use.world.sounds.size());
    }

    private static void checkBoth(IBlockState source, IBlockState expected) {
        WaxInteractionFixture drip = new WaxInteractionFixture(source);
        assertEquals(source.toString(), EnumActionResult.SUCCESS, dripWax(drip, EnumHand.MAIN_HAND));
        assertSame(source.toString(), expected, drip.state());
        assertEquals(11, drip.world.flags);
        assertEquals(1, drip.player.getHeldItemMainhand().getCount());
        assertTrue(drip.world.sounds.isEmpty());

        WaxInteractionFixture comb = new WaxInteractionFixture(source);
        // Inject just the provider result: plain JUnit doesn't run FFD's coremod/registry bootstrap.
        ItemStack effectiveProvider = new ItemStack(Items.DYE, 1, 4);
        comb.player.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.DYE, 2, 4));
        PlayerInteractEvent.RightClickBlock event = comb.click(EnumHand.OFF_HAND, EnumFacing.EAST);
        ItemWax.waxWithHoneycomb(event, effectiveProvider::copy);
        assertTrue(event.isCanceled());
        assertEquals(EnumActionResult.SUCCESS, event.getCancellationResult());
        assertSame(source.toString(), expected, comb.state());
        assertEquals(11, comb.world.flags);
        assertEquals(1, comb.player.getHeldItemOffhand().getCount());
        assertEquals(1, comb.world.sounds.size());
        assertSame(FFDSounds.HONEYCOMB_WAX_ON, comb.world.sounds.get(0));
    }

    private static EnumActionResult dripWax(WaxInteractionFixture use, EnumHand hand) {
        use.player.setHeldItem(hand, new ItemStack(WaxContent.wax(), 2));
        return WaxContent.wax().onItemUse(use.player, use.world, POS, hand, EnumFacing.UP, .5F, .5F, .5F);
    }

    private static IBlockState waxed(String name) { return WaxContent.block(name).getDefaultState(); }

    private static Block waterloggableShapeFixture() {
        return new Block(Material.WOOD) {
            @Override protected BlockStateContainer createBlockState() {
                return new BlockStateContainer(this, WaterloggedBlockApi.UNIVERSAL_WATERLOGGED);
            }
        };
    }
}
