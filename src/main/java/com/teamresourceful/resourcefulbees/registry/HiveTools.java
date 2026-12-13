package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.item.ItemScraper;
import com.teamresourceful.resourcefulbees.item.ItemSmoker;
import net.minecraft.block.BlockDispenser;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.dispenser.BehaviorDefaultDispenseItem;
import net.minecraft.dispenser.IBehaviorDispenseItem;
import net.minecraft.dispenser.IBlockSource;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class HiveTools {
    private static Item scraper;
    private static Item smoker;

    private HiveTools() {}

    @SubscribeEvent
    public static void registerItems(RegistryEvent.Register<Item> event) {
        scraper = new ItemScraper().setRegistryName(PortContent.id("scraper"))
                .setUnlocalizedName("resourcefulbees.scraper").setCreativeTab(CreativeTabs.TOOLS);
        smoker = new ItemSmoker().setRegistryName(PortContent.id("smoker"))
                .setUnlocalizedName("resourcefulbees.smoker").setCreativeTab(CreativeTabs.TOOLS);
        event.getRegistry().registerAll(scraper, smoker);
    }

    public static Item scraper() { return scraper; }
    public static Item smoker() { return smoker; }

    public static void registerDispenserBehaviors() {
        BlockDispenser.DISPENSE_BEHAVIOR_REGISTRY.putObject(scraper, new ToolDispenser(true));
        // Wrap FFD's already registered behavior; a non-resource nest still belongs to FFD.
        IBehaviorDispenseItem previous = BlockDispenser.DISPENSE_BEHAVIOR_REGISTRY.getObject(Items.SHEARS);
        ToolDispenser shearing = new ToolDispenser(false);
        BlockDispenser.DISPENSE_BEHAVIOR_REGISTRY.putObject(Items.SHEARS, (source, stack) -> {
            BlockPos target = target(source);
            IBlockState state = source.getWorld().getBlockState(target);
            if (PortConfig.allowShears && state.getBlock() instanceof BlockResourcefulNest
                    && state.getActualState(source.getWorld(), target).getValue(BlockResourcefulNest.HONEY_LEVEL) == 5) {
                return shearing.dispense(source, stack);
            }
            return previous.dispense(source, stack);
        });
    }

    private static BlockPos target(IBlockSource source) {
        return source.getBlockPos().offset(source.getBlockState().getValue(BlockDispenser.FACING));
    }

    private static final class ToolDispenser extends BehaviorDefaultDispenseItem {
        private final boolean scrape;

        private ToolDispenser(boolean scrape) { this.scrape = scrape; }

        @Override
        protected ItemStack dispenseStack(IBlockSource source, ItemStack stack) {
            BlockPos pos = target(source);
            IBlockState state = source.getWorld().getBlockState(pos);
            if (state.getBlock() instanceof BlockResourcefulNest
                    && ((BlockResourcefulNest) state.getBlock()).dispenseHarvest(source.getWorld(), pos, state, scrape)
                    && !scrape && stack.attemptDamageItem(1, source.getWorld().rand, null)) stack.shrink(1);
            return stack;
        }
    }
}
