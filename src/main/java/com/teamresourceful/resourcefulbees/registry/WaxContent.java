package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedDoor;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedHangingSign;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedLog;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedSign;
import com.teamresourceful.resourcefulbees.hive.BlockWaxedSlab;
import com.teamresourceful.resourcefulbees.item.ItemWax;
import com.teamresourceful.resourcefulbees.item.ItemWaxedHangingSign;
import com.teamresourceful.resourcefulbees.item.ItemWaxedSign;
import net.minecraft.block.Block;
import net.minecraft.block.BlockButtonWood;
import net.minecraft.block.BlockFence;
import net.minecraft.block.BlockFenceGate;
import net.minecraft.block.BlockPlanks;
import net.minecraft.block.BlockPressurePlate;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockTrapDoor;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemDoor;
import net.minecraft.item.ItemSlab;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.oredict.OreDictionary;
import net.minecraftforge.registries.IForgeRegistry;
import xy177.farmersfuturedelight.api.WaterloggedBlockApi;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class WaxContent {
    private static final Map<String, Block> BLOCKS = new LinkedHashMap<>();
    private static final List<Item> ITEMS = new ArrayList<>();
    private static Item wax;
    private static Item waxedDoor;

    private WaxContent() {}

    @SubscribeEvent
    public static void registerBlocks(RegistryEvent.Register<Block> event) {
        IForgeRegistry<Block> registry = event.getRegistry();
        registerBlock(registry, "wax_block", new WaxBlock(Material.CLAY, MapColor.AIR, SoundType.SNOW, 0.3F, 0.3F));
        for (String name : new String[] {"waxed_planks", "trimmed_waxed_planks", "waxed_machine_block"}) {
            registerBlock(registry, name, new WaxBlock(Material.WOOD, MapColor.WOOD, SoundType.WOOD, 2.0F, 3.0F));
        }
        BlockStairs stairs = new BlockStairs(block("waxed_planks").getDefaultState()) {};
        stairs.setResistance(3F);
        stairs.setHarvestLevel("axe", 0);
        registerBlock(registry, "waxed_stairs", stairs);
        registerBlock(registry, "waxed_slab", new BlockWaxedSlab.Half());
        Block doubleSlab = new BlockWaxedSlab.Double();
        registerBlock(registry, "double_waxed_slab", doubleSlab);
        doubleSlab.setCreativeTab(null);
        for (String name : new String[] {"waxed_log", "stripped_waxed_log"}) {
            Block log = new BlockWaxedLog();
            registerWaxDecoration(registry, name, log);
            // Both block items are registered upstream, but neither is listed in a creative tab.
            log.setCreativeTab(null);
        }
        registerWaxDecoration(registry, "waxed_fence", new WaxedFence());
        registerWaxDecoration(registry, "waxed_fence_gate", new WaxedFenceGate());
        registerWaxDecoration(registry, "waxed_door", new BlockWaxedDoor());
        registerWaxRedstone(registry, "waxed_button", new WaxedButton());
        registerWaxRedstone(registry, "waxed_pressure_plate", new WaxedPressurePlate());
        registerWaxRedstone(registry, "waxed_trapdoor", new WaxedTrapdoor());
        BlockWaxedSign.Standing sign = new BlockWaxedSign.Standing();
        registerWaxDecoration(registry, "waxed_sign", sign);
        sign.setCreativeTab(CreativeTabs.DECORATIONS);
        BlockWaxedSign.Wall wallSign = new BlockWaxedSign.Wall(sign);
        registerWaxDecoration(registry, "waxed_wall_sign", wallSign);
        wallSign.setCreativeTab(null);
        GameRegistry.registerTileEntity(BlockWaxedSign.Tile.class, sign.getRegistryName());

        BlockWaxedHangingSign.Ceiling hanging = new BlockWaxedHangingSign.Ceiling();
        BlockWaxedHangingSign.Wall wallHanging = new BlockWaxedHangingSign.Wall(hanging);
        registerWaxDecoration(registry, "waxed_hanging_sign", hanging);
        registerWaxDecoration(registry, "waxed_wall_hanging_sign", wallHanging);
        hanging.setCreativeTab(CreativeTabs.DECORATIONS);
        wallHanging.setCreativeTab(null).setUnlocalizedName(PortContent.translationPath(hanging.getRegistryName()));
        GameRegistry.registerTileEntity(BlockWaxedHangingSign.Tile.class, hanging.getRegistryName());
        WaterloggedBlockApi.registerRenderedBlock(hanging);
        WaterloggedBlockApi.registerRenderedBlock(wallHanging);
    }

    private static void registerWaxRedstone(IForgeRegistry<Block> registry, String name, Block block) {
        registerWaxDecoration(registry, name, block);
        block.setCreativeTab(CreativeTabs.REDSTONE);
    }

    private static void registerWaxDecoration(IForgeRegistry<Block> registry, String name, Block block) {
        // The legacy setter's 5.0 yields the source's effective blast resistance of 3.0.
        registerBlock(registry, name, block.setHardness(2.0F).setResistance(5.0F));
    }

    private static void registerBlock(IForgeRegistry<Block> registry, String name, Block block) {
        ResourceLocation id = PortContent.id(name);
        block.setRegistryName(id).setUnlocalizedName(PortContent.translationPath(id)).setCreativeTab(CreativeTabs.BUILDING_BLOCKS);
        registry.register(block);
        BLOCKS.put(name, block);
    }

    @SubscribeEvent
    public static void registerItems(RegistryEvent.Register<Item> event) {
        ResourceLocation id = PortContent.id("wax");
        wax = new ItemWax().setRegistryName(id).setUnlocalizedName(PortContent.translationPath(id)).setCreativeTab(CreativeTabs.MATERIALS);
        ITEMS.add(wax);
        BLOCKS.forEach((name, block) -> {
            Item item;
            switch (name) {
                case "double_waxed_slab":
                case "waxed_wall_sign":
                case "waxed_wall_hanging_sign":
                    return;
                case "waxed_sign":
                    item = new ItemWaxedSign((BlockWaxedSign.Standing) block, (BlockWaxedSign.Wall) block("waxed_wall_sign"));
                    break;
                case "waxed_hanging_sign":
                    item = new ItemWaxedHangingSign((BlockWaxedHangingSign.Ceiling) block,
                            (BlockWaxedHangingSign.Wall) block("waxed_wall_hanging_sign"));
                    break;
                case "waxed_slab":
                    item = new ItemSlab(block, (BlockWaxedSlab) block, (BlockWaxedSlab) block("double_waxed_slab")).setHasSubtypes(false);
                    break;
                case "waxed_door":
                    waxedDoor = new ItemDoor(block) {
                        @Override public String getUnlocalizedNameInefficiently(ItemStack stack) {
                            return getUnlocalizedName(stack);
                        }
                    }.setUnlocalizedName(PortContent.translationPath(block.getRegistryName()));
                    item = waxedDoor;
                    break;
                default:
                    item = new ItemBlock(block);
            }
            ITEMS.add(item.setRegistryName(block.getRegistryName()));
        });
        ITEMS.forEach(event.getRegistry()::register);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void registerRecipeTags(RegistryEvent.Register<Item> event) {
        // Do not alias FFD's "wax" ore entry (ordinary honeycomb) to upstream #c:wax.
        OreDictionary.registerOre("itemResourcefulWax", wax);
        OreDictionary.registerOre("blockResourcefulWax", block("wax_block"));
        OreDictionary.registerOre("stairWood", block("waxed_stairs"));
        OreDictionary.registerOre("slabWood", block("waxed_slab"));
        // The snapshot tags the fence and door as wooden, not the gate.
        OreDictionary.registerOre("fenceWood", block("waxed_fence"));
        OreDictionary.registerOre("doorWood", waxedDoor);
        // 1.12 has no c:chains tag. Use the chain that FFD itself selects for its hanging signs.
        ItemStack chain = FFDItems.effectiveStack(FFDItems.IRON_CHAIN);
        if (!chain.isEmpty()) OreDictionary.registerOre("itemResourcefulHangingSignChain", chain);
        registerHoneycomb("itemHoneycomb", FFDItems.effectiveStack(FFDItems.HONEYCOMB));
        registerHoneycomb("blockHoneycomb", FFDItems.effectiveStack(FFDItems.HONEYCOMB_BLOCK));
        for (CombContent comb : PortContent.combs()) {
            OreDictionary.registerOre("itemHoneycomb", comb.item());
            if (comb.block() != null) OreDictionary.registerOre("blockHoneycomb", comb.block());
        }
    }

    private static void registerHoneycomb(String ore, ItemStack stack) {
        if (!stack.isEmpty()) OreDictionary.registerOre(ore, stack);
    }

    @SubscribeEvent
    public static void furnaceFuel(FurnaceFuelBurnTimeEvent event) {
        Item item = event.getItemStack().getItem();
        if (item == wax) event.setBurnTime(400);
        else if (item == Item.getItemFromBlock(block("wax_block"))) event.setBurnTime(4000);
        // 26.3 only gives cookingFuel to wax and its storage block, not to wax wood.
        // Legacy furnaces infer fuel from Material.WOOD or ItemDoor, even without a fuel registration.
        else if (item == waxedDoor || (item instanceof ItemBlock && BLOCKS.containsValue(((ItemBlock) item).getBlock()))) event.setBurnTime(0);
    }

    public static Block block(String name) { return BLOCKS.get(name); }
    public static Item wax() { return wax; }
    public static List<Item> items() { return Collections.unmodifiableList(ITEMS); }

    private static final class WaxedFence extends BlockFence {
        private WaxedFence() {
            super(Material.WOOD, MapColor.WOOD);
            setSoundType(SoundType.WOOD);
        }
    }

    private static final class WaxedFenceGate extends BlockFenceGate {
        private WaxedFenceGate() {
            super(BlockPlanks.EnumType.OAK);
            setSoundType(SoundType.WOOD);
        }
    }

    private static final class WaxedButton extends BlockButtonWood {
        private WaxedButton() {
            setSoundType(SoundType.WOOD);
        }

        @Override
        public MapColor getMapColor(IBlockState state, IBlockAccess world, BlockPos pos) {
            return MapColor.WOOD;
        }
    }

    private static final class WaxedPressurePlate extends BlockPressurePlate {
        // 26.3 senses a 14x4x14 box, one pixel wider at each edge than the 1.12 plate.
        private static final AxisAlignedBB TOUCH_BOX = new AxisAlignedBB(1 / 16.0, 0, 1 / 16.0, 15 / 16.0, 4 / 16.0, 15 / 16.0);

        private WaxedPressurePlate() {
            super(Material.WOOD, Sensitivity.EVERYTHING);
            setSoundType(SoundType.WOOD);
        }

        @Override
        protected int computeRedstoneStrength(World world, BlockPos pos) {
            for (Entity entity : world.getEntitiesWithinAABBExcludingEntity(null, TOUCH_BOX.offset(pos))) {
                if (!entity.doesEntityNotTriggerPressurePlate()) return 15;
            }
            return 0;
        }
    }

    private static final class WaxedTrapdoor extends BlockTrapDoor {
        private WaxedTrapdoor() {
            super(Material.WOOD);
            setSoundType(SoundType.WOOD);
        }
    }

    private static final class WaxBlock extends Block {
        private WaxBlock(Material material, MapColor color, SoundType sound, float hardness, float resistance) {
            super(material, color);
            setSoundType(sound);
            setHardness(hardness);
            setResistance(resistance);
        }
    }
}
