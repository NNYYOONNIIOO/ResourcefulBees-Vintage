package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.entity.EntityThrownPollen;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.item.LegacyNamedItem;
import net.minecraft.block.Block;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.EntityEntryBuilder;
import net.minecraftforge.fml.common.registry.GameRegistry;
import net.minecraftforge.oredict.OreDictionary;

import java.util.EnumMap;
import java.util.Map;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class ApiaryContent {
    static final int THROWN_POLLEN_TRACKING_ID = 100;
    private static final Map<ApiaryTier, BlockApiary> APIARIES = new EnumMap<>(ApiaryTier.class);
    public static final Item POLLEN_UPGRADE = new LegacyNamedItem().setMaxStackSize(8);
    public static final Item POLLEN = new ItemPollen();

    private ApiaryContent() {}

    public static BlockApiary apiary(ApiaryTier tier) { return APIARIES.get(tier); }
    public static void registerTile() { GameRegistry.registerTileEntity(TileApiary.class, PortContent.id("apiary")); }

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        for (ApiaryTier tier : ApiaryTier.values()) {
            BlockApiary block = new BlockApiary(tier);
            block.setRegistryName(PortContent.id("apiary/" + tier.number())).setUnlocalizedName(PortContent.translationPath(block.getRegistryName()));
            APIARIES.put(tier, block);
            event.getRegistry().register(block);
        }
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        for (BlockApiary block : APIARIES.values()) event.getRegistry().register(new ItemBlock(block).setRegistryName(block.getRegistryName()));
        event.getRegistry().registerAll(named(POLLEN_UPGRADE, "apiary_pollen_upgrade"), named(POLLEN, "pollen"));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST) public static void nestTag(RegistryEvent.Register<Item> event) {
        PortContent.nests().stream().filter(block -> block.tier() == HiveTier.FOUR)
                .forEach(block -> OreDictionary.registerOre("blockResourcefulTierFourNest", block));
    }

    @SubscribeEvent public static void entities(RegistryEvent.Register<EntityEntry> event) {
        event.getRegistry().register(EntityEntryBuilder.<EntityThrownPollen>create().entity(EntityThrownPollen.class)
                .id(PortContent.id("thrown_pollen"), THROWN_POLLEN_TRACKING_ID).name("resourcefulbees.thrown_pollen").tracker(64, 10, true).build());
    }

    private static Item named(Item item, String path) {
        return item.setRegistryName(PortContent.id(path)).setUnlocalizedName("resourcefulbees." + path).setCreativeTab(CreativeTabs.MATERIALS);
    }
}
