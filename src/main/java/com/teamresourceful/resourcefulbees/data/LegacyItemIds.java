package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.block.Block;
import net.minecraft.block.BlockPlanks;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemMonsterPlacer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.entity.EntityCat;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/** Item stack projections shared by recipe tags and modern machine inputs/outputs. */
public final class LegacyItemIds {
    private static final ResourceLocation AIR = new ResourceLocation("minecraft", "air");
    private static final Map<String, String> VANILLA_ALIASES = new HashMap<>();
    private static final String[] DYES = {"black", "red", "green", "brown", "blue", "purple", "cyan", "light_gray",
            "gray", "pink", "lime", "yellow", "light_blue", "magenta", "orange", "white"};
    static {
        VANILLA_ALIASES.put("nether_quartz_ore", "quartz_ore");
        VANILLA_ALIASES.put("slime_block", "slime");
        VANILLA_ALIASES.put("popped_chorus_fruit", "chorus_fruit_popped");
    }
    private LegacyItemIds() {}

    public static Predicate<ItemStack> inputMatch(ItemStack item) {
        ItemStack template = item.copy();
        return stack -> inputMatches(template, stack);
    }

    /** Compare a resolved item ID, including flattened subtype metadata, not the input's quantity. */
    static boolean inputMatches(ItemStack template, ItemStack stack) {
        if (template.isEmpty() || stack.isEmpty()) return false;
        if (template.getItem() == Items.SPAWN_EGG && template.hasTagCompound()) {
            // A modern species-specific egg has its own item ID; its 1.12 alias stores the species in NBT.
            return stack.getItem() == Items.SPAWN_EGG && Objects.equals(ItemMonsterPlacer.getNamedIdFrom(template),
                    ItemMonsterPlacer.getNamedIdFrom(stack));
        }
        return ItemStack.areItemsEqualIgnoreDurability(template, stack)
                && (!template.hasTagCompound() || ItemStack.areItemStackTagsEqual(template, stack));
    }

    public static ItemStack requireItem(ResourceLocation id) {
        ItemStack stack = resolveItem(id);
        if (stack.isEmpty()) throw new IllegalArgumentException("Unresolved item " + id);
        return stack;
    }

    static boolean isRegistered(ResourceLocation id) {
        // The literal air item is registered even though making a stack of it produces the empty stack.
        return AIR.equals(id) ? ForgeRegistries.ITEMS.containsKey(id) : !resolveItem(id).isEmpty();
    }

    // A legal resource path for pre-flattening IDs: mod:registry_name/meta/number.
    static int variant(ResourceLocation id) {
        String path = id.getResourcePath();
        int split = path.lastIndexOf("/meta/");
        if (split <= 0) return -1;
        try {
            int meta = Integer.parseInt(path.substring(split + 6));
            return meta >= 0 && meta < 32767 ? meta : -1;
        } catch (NumberFormatException invalid) { return -1; }
    }

    static ResourceLocation baseId(ResourceLocation id) {
        String path = id.getResourcePath();
        return new ResourceLocation(id.getResourceDomain(), path.substring(0, path.lastIndexOf("/meta/")));
    }

    public static ItemStack resolveItem(ResourceLocation id) {
        int meta = variant(id);
        if (meta >= 0) {
            Item variantItem = ForgeRegistries.ITEMS.getValue(baseId(id));
            return variantItem == null || variantItem == Items.AIR ? ItemStack.EMPTY : new ItemStack(variantItem, 1, meta);
        }
        if (id.getResourceDomain().equals("minecraft")) {
            String name = id.getResourcePath();
            switch (name) {
                case "cat_spawn_egg":
                    Item exact = ForgeRegistries.ITEMS.getValue(id);
                    return exact == null || exact == Items.AIR ? ffdCatEgg() : new ItemStack(exact);
                case "charcoal": return new ItemStack(Items.COAL, 1, 1);
                case "lapis_lazuli": return new ItemStack(Items.DYE, 1, 4);
                case "bone_meal": return new ItemStack(Items.DYE, 1, 15);
                case "skeleton_skull": return new ItemStack(Items.SKULL, 1, 0);
                case "wither_skeleton_skull": return new ItemStack(Items.SKULL, 1, 1);
                case "dragon_head": return new ItemStack(Items.SKULL, 1, 5);
                case "bee_nest": return FFDItems.effectiveStack(FFDItems.BEE_NEST);
                case "beehive": return FFDItems.effectiveStack(FFDItems.BEEHIVE);
                case "honeycomb": return FFDItems.effectiveStack(FFDItems.HONEYCOMB);
                case "honeycomb_block": return FFDItems.effectiveStack(FFDItems.HONEYCOMB_BLOCK);
                case "honey_bottle": return FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE);
                case "honey_block": return FFDItems.effectiveStack(FFDItems.HONEY_BLOCK);
                case "echo_shard": return FFDItems.effectiveStack(FFDItems.ECHO_SHARD);
                case "nautilus_shell": return FFDItems.effectiveStack(FFDItems.NAUTILUS_SHELL);
                case "raw_iron": return FFDItems.effectiveStack(FFDItems.RAW_IRON);
                case "raw_gold": return FFDItems.effectiveStack(FFDItems.RAW_GOLD);
                case "netherite_block": return FFDItems.effectiveStack(FFDItems.NETHERITE_BLOCK);
                case "netherite_ingot": return FFDItems.effectiveStack(FFDItems.NETHERITE_INGOT);
                case "netherite_scrap": return FFDItems.effectiveStack(FFDItems.NETHERITE_SCRAP);
                case "crimson_planks":
                case "warped_planks":
                case "mangrove_planks":
                case "bamboo_planks":
                case "cherry_planks":
                case "blackstone":
                case "cobbled_deepslate":
                case "tinted_glass":
                case "iron_chain":
                    ItemStack ffd = exact(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, name));
                    return ffd.isEmpty() ? exact(id) : ffd;
                default:
                    for (int i = 0; i < DYES.length; i++) {
                        if (name.equals(DYES[i] + "_dye")) {
                            ItemStack dye = exact(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, name));
                            return dye.isEmpty() ? new ItemStack(Items.DYE, 1, i) : dye;
                        }
                    }
                    ItemStack flattened = projectWorkbenchMetadata(name);
                    if (!flattened.isEmpty()) return flattened;
                    if (VANILLA_ALIASES.containsKey(name)) id = new ResourceLocation("minecraft", VANILLA_ALIASES.get(name));
            }
        }
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item == null || item == Items.AIR ? LegacyBeeIngredients.mappedBeeItem(id) : new ItemStack(item);
    }

    private static ItemStack exact(ResourceLocation id) {
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item == null || item == Items.AIR || !id.equals(item.getRegistryName()) ? ItemStack.EMPTY : new ItemStack(item);
    }

    private static ItemStack projectWorkbenchMetadata(String name) {
        String woodSuffix = "_planks";
        if (name.endsWith(woodSuffix)) {
            String woodName = name.substring(0, name.length() - woodSuffix.length());
            for (BlockPlanks.EnumType wood : BlockPlanks.EnumType.values()) {
                if (wood.getName().equals(woodName)) return new ItemStack(Blocks.PLANKS, 1, wood.getMetadata());
            }
        }
        String suffix;
        Block glass;
        if (name.endsWith("_stained_glass")) {
            suffix = "_stained_glass";
            glass = Blocks.STAINED_GLASS;
        } else if (name.endsWith("_stained_glass_pane")) {
            suffix = "_stained_glass_pane";
            glass = Blocks.STAINED_GLASS_PANE;
        } else return ItemStack.EMPTY;

        String colorName = name.substring(0, name.length() - suffix.length());
        // A glass block's metadata is not the dye item's damage value. The old enum called light gray "silver".
        for (EnumDyeColor color : EnumDyeColor.values()) {
            if ((color == EnumDyeColor.SILVER ? "light_gray" : color.getName()).equals(colorName)) {
                return new ItemStack(glass, 1, color.getMetadata());
            }
        }
        return ItemStack.EMPTY;
    }

    private static ItemStack ffdCatEgg() {
        // FFD registers this real cat with EntityEntryBuilder.egg, not a
        // dedicated item. If its feature is off, do not substitute a vanilla ocelot.
        ResourceLocation id = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "cat");
        EntityEntry entry = ForgeRegistries.ENTITIES.getValue(id);
        if (entry == null || entry.getEntityClass() != EntityCat.class || entry.getEgg() == null) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(Items.SPAWN_EGG);
        ItemMonsterPlacer.applyEntityIdToItemStack(stack, id);
        return stack;
    }
}
