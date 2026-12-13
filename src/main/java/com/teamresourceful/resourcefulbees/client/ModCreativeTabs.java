package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.enchantment.HiveBreakEnchantment;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.SpecialBeeFoodContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.resources.I18n;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraftforge.client.event.GuiContainerEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.registry.FFDEntities;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Supplier;

/** The five fixed 26.3 creative categories, projected onto the registered 1.12 item forms. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID, value = Side.CLIENT)
public final class ModCreativeTabs {
    // Source order, not registry order. Lookup omits unavailable registrations.
    private static final String[] MAIN = {
            "bee_jar", "bee_box", "bee_box_temp", "honey_dipper", "scraper", "smoker", "bee_locator", "beepedia", "beepedia_creative",
            "waxed_pickaxe", "waxed_axe", "waxed_hoe", "waxed_shovel", "waxed_sword",
            "beekeeper_helmet", "beekeeper_chestplate", "beekeeper_leggings", "beekeeper_boots",
            "wax", "wax_block", "gold_rose_bush", "honeycomb_pottery_sherd", "bee_pottery_sherd",
            "flow_hive", "breeder", "apiary/1", "apiary/2", "apiary/3", "apiary/4",
            "honey_generator", "ender_beecon", "solidification_chamber", "honey_pot", "centrifuge_crank", "centrifuge",
            "waxed_machine_block", "colony_controller", "colony_radius_upgrade", "colony_route_upgrade", "colony_bee_upgrade",
            "energy_cap_upgrade", "energy_xfer_upgrade", "energy_fill_upgrade", "honey_cap_upgrade",
            "breed_time_upgrade", "apiary_pollen_upgrade", "t2_nest_upgrade", "t3_nest_upgrade", "t4_nest_upgrade",
            "honey_glass", "honey_glass_player", "trimmed_waxed_planks", "waxed_planks", "waxed_stairs", "waxed_slab",
            "waxed_fence", "waxed_fence_gate", "waxed_button", "waxed_pressure_plate", "waxed_door", "waxed_trapdoor",
            "waxed_sign", "waxed_hanging_sign", "pollen"
    };
    private static final int TITLE_PADDING = 8;
    private static final String[] HIVE_TAIL = {"apiary/1", "apiary/2", "apiary/3", "apiary/4", "flow_hive"};
    private static final Comparator<Item> BY_ID = Comparator.comparing(item -> item.getRegistryName().toString());

    private ModCreativeTabs() {}

    @SubscribeEvent
    public static void register(ModelRegistryEvent event) {
        // Forge fires this after item registration and before Minecraft indexes creative search.
        if (!ResourcefulBees.defaults().devBeesEnabled()) {
            // ItemFood starts in Foodstuffs in 1.12 even if the mod never sets a group.
            SpecialBeeFoodContent.items().forEach(food -> food.setCreativeTab(null));
        }
        Set<Item> assigned = new HashSet<>();
        register("", ModCreativeTabs::mainItems, () -> stack(item("honey_dipper")), assigned);
        register(".hives", ModCreativeTabs::hiveItems, () -> FFDItems.effectiveStack(FFDItems.BEEHIVE), assigned);
        register(".honey", ModCreativeTabs::honeyItems, () -> FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE), assigned);
        register(".combs", ModCreativeTabs::combItems, () -> FFDItems.effectiveStack(FFDItems.HONEYCOMB), assigned);
        register(".bees", ModCreativeTabs::beeItems, ModCreativeTabs::beeIcon, assigned);
    }

    @SubscribeEvent
    public static void drawFittedTitle(GuiContainerEvent.DrawForeground event) {
        if (!(event.getGuiContainer() instanceof GuiContainerCreative)) return;
        GuiContainerCreative gui = (GuiContainerCreative) event.getGuiContainer();
        CreativeTabs tab = CreativeTabs.CREATIVE_TAB_ARRAY[gui.getSelectedTabIndex()];
        if (!(tab instanceof CatalogTab) || !((CatalogTab) tab).titleEnabled()) return;
        FontRenderer font = Minecraft.getMinecraft().fontRenderer;
        String title = I18n.format(tab.getTranslatedTabLabel());
        float scale = titleScale(gui, font, title);
        if (scale == 1.0F) return;

        // Forge posts this inside the panel's local matrix, before drawing hover tooltips.
        // Keep the full localized title in both places without spilling across the inventory edge.
        RenderHelper.disableStandardItemLighting();
        GlStateManager.pushMatrix();
        try {
            GlStateManager.translate(TITLE_PADDING, 6, 0);
            GlStateManager.scale(scale, scale, 1.0F);
            font.drawString(title, 0, 0, tab.getLabelColor());
        } finally {
            GlStateManager.popMatrix();
            RenderHelper.enableGUIStandardItemLighting();
        }
    }

    private static float titleScale(GuiContainerCreative gui, FontRenderer font, String title) {
        return Math.min(1.0F, (gui.getXSize() - 2 * TITLE_PADDING) / (float) Math.max(1, font.getStringWidth(title)));
    }

    private abstract static class CatalogTab extends CreativeTabs {
        CatalogTab(String label) { super(label); }

        private boolean titleEnabled() { return super.drawInForegroundOfTab(); }

        @Override public boolean drawInForegroundOfTab() {
            Minecraft minecraft = Minecraft.getMinecraft();
            GuiScreen screen = minecraft.currentScreen;
            return titleEnabled() && (!(screen instanceof GuiContainerCreative)
                    || titleScale((GuiContainerCreative) screen, minecraft.fontRenderer,
                            I18n.format(getTranslatedTabLabel())) == 1.0F);
        }
    }

    private static void register(String suffix, Supplier<List<Item>> contents, Supplier<ItemStack> icon, Set<Item> assigned) {
        List<Item> startup = contents.get();
        // 26.3 hides empty categories. 1.12 has no hide flag; registry membership is fixed at startup.
        if (startup.isEmpty()) return;
        CreativeTabs tab = new CatalogTab(ResourcefulBees.MOD_ID + suffix) {
            @Override public ItemStack getTabIconItem() { return icon.get(); }

            @Override public void displayAllRelevantItems(NonNullList<ItemStack> stacks) {
                for (Item item : contents.get()) stacks.add(item.getDefaultInstance());
                // These are NBT variants of the vanilla book, not items owned by this tab.
                if (suffix.isEmpty()) {
                    for (int level = 1; level <= 10; ++level) stacks.add(HiveBreakEnchantment.book(level));
                }
            }
        };
        for (Item item : startup) {
            // 1.12 search has a single display group; Main wins for the shared apiaries and Flow Hive.
            if (!assigned.add(item)) continue;
            if (item instanceof ItemBlock) ((ItemBlock) item).getBlock().setCreativeTab(tab);
            else item.setCreativeTab(tab);
        }
    }

    private static List<Item> mainItems() {
        List<Item> result = new ArrayList<>();
        if (ResourcefulBees.defaults().devBeesEnabled()) addPaths(result, "oreo_cookie", "strawbeerry_milkshake");
        addPaths(result, MAIN);
        return result;
    }

    private static List<Item> hiveItems() {
        List<Item> result = new ArrayList<>();
        PortContent.nests().forEach(nest -> add(result, Item.getItemFromBlock(nest)));
        result.sort(BY_ID);
        addPaths(result, HIVE_TAIL);
        return result;
    }

    private static List<Item> honeyItems() {
        List<Item> result = new ArrayList<>();
        for (HoneyContent.Variant honey : HoneyContent.variants()) {
            add(result, honey.bottle());
            add(result, honey.solidItem());
            add(result, honey.bucket());
        }
        result.sort(BY_ID);
        return result;
    }

    private static List<Item> combItems() {
        List<Item> result = new ArrayList<>();
        PortContent.combs().forEach(comb -> {
            add(result, comb.item());
            if (comb.block() != null) add(result, Item.getItemFromBlock(comb.block()));
        });
        result.sort(BY_ID);
        return result;
    }

    private static List<Item> beeItems() {
        List<Item> result = new ArrayList<>();
        BeeContent.definitions().forEach(bee -> add(result, BeeContent.egg(bee.id())));
        result.sort(BY_ID);
        return result;
    }

    private static void addPaths(List<Item> result, String... paths) {
        for (String path : paths) add(result, item(path));
    }

    private static void add(List<Item> result, Item item) {
        if (item != null && item != Items.AIR && item.getRegistryName() != null
                && ForgeRegistries.ITEMS.getValue(item.getRegistryName()) == item) result.add(item);
    }

    private static Item item(String path) { return ForgeRegistries.ITEMS.getValue(PortContent.id(path)); }

    private static ItemStack stack(Item item) { return item == null ? ItemStack.EMPTY : item.getDefaultInstance(); }

    private static ItemStack beeIcon() {
        // FFD backports the bee as a variant of the shared legacy spawn egg, not a separate item ID.
        if (!EntityList.ENTITY_EGGS.containsKey(FFDEntities.BEE_ID)) return ItemStack.EMPTY;
        ItemStack egg = new ItemStack(Items.SPAWN_EGG);
        ItemMonsterPlacer.applyEntityIdToItemStack(egg, FFDEntities.BEE_ID);
        return egg;
    }
}
