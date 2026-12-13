package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.item.ItemBeeBox;
import com.teamresourceful.resourcefulbees.item.ItemBeeEgg;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import mezz.jei.Internal;
import mezz.jei.api.ingredients.IIngredientRegistry;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.Locale;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextFormatting;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Audit live names separately from screenshot/model acceptance, with no English fallback in the oracle. */
final class ZhNameCoverageChecks {
    private static final String LOCALE = "zh_cn";
    private static final ResourceLocation COURIER = PortContent.id("courier_bee");
    private static final ResourceLocation RGBEE = PortContent.id("rgbee_bee");
    private static final String EMPTY_JAR = "item.resourcefulbees.bee_jar_empty";
    private static final String FILLED_JAR = "item.resourcefulbees.bee_jar_filled";
    private static final String JAR_OCCUPANT = "item.resourcefulbees.bee_box.entity_name";

    private final Minecraft client;
    private final Locale zhOnly = new Locale();
    private final List<String> failures = new ArrayList<>();
    private int items, stacks, blocks, fluids, bees, jars;
    private boolean coveredCourier;

    private ZhNameCoverageChecks(Minecraft client) { this.client = client; }

    static void verify(Minecraft client) { new ZhNameCoverageChecks(client).run(); }

    private void run() {
        ResourceLocation path = PortContent.id("lang/" + LOCALE + ".lang");
        try (IResource resource = client.getResourceManager().getResource(path)) {
            FMLLog.log.info("[zh names] {} from {}", path, resource.getResourcePackName());
        } catch (IOException e) {
            throw new AssertionError("Missing active language resource " + path, e);
        }
        // Use Forge's own parser and resource-pack ordering, but do not load en_us into this Locale.
        // I18n.hasKey alone can't distinguish a Chinese entry from an English fallback.
        zhOnly.loadLocaleDataFiles(client.getResourceManager(), Collections.singletonList(LOCALE));
        auditItems();
        auditBlocksAndFluids();
        auditBees();
        if (items == 0 || stacks == 0 || blocks == 0 || fluids == 0 || bees == 0 || jars != bees || !coveredCourier) {
            failures.add("Incomplete registration coverage (required bundled bee: " + COURIER + ")");
        }
        String totals = items + " items, " + stacks + " inventory stacks, " + blocks + " blocks, "
                + fluids + " fluids, " + bees + " bundled entity/JEI names, " + jars + " filled jars";
        if (!failures.isEmpty()) {
            Collections.sort(failures);
            for (String failure : failures) FMLLog.log.error("[zh names] {}", failure);
            throw new AssertionError("[zh names] " + failures.size() + " failures across " + totals);
        }
        FMLLog.log.info("[zh names] PASS: {}; included {}", totals, COURIER);
    }

    private void auditItems() {
        for (Item item : ForgeRegistries.ITEMS.getValuesCollection()) {
            ResourceLocation id = item.getRegistryName();
            if (!ownedByPort(id)) continue;
            // The JEI world probe injects a local bee definition, which is not shipped or localized.
            if (item instanceof ItemBeeEgg && !BeeContent.hasBundledType(((ItemBeeEgg) item).beeId())) continue;
            items++;
            NonNullList<ItemStack> variants = NonNullList.create();
            item.getSubItems(CreativeTabs.SEARCH, variants);
            variants.removeIf(ItemStack::isEmpty);
            if (variants.isEmpty()) variants.add(new ItemStack(item)); // Also cover non-creative registrations.
            for (ItemStack stack : variants) {
                stacks++;
                String label = "item " + id + "@" + stack.getMetadata();
                String key;
                if (item instanceof ItemBeeJar) {
                    key = EMPTY_JAR;
                } else if (item instanceof ItemBeeBox || item instanceof ItemHoneyDipper) {
                    key = item.getUnlocalizedName(stack); // These translate the bare key themselves.
                } else if (item instanceof ItemBeeEgg) {
                    key = item.getUnlocalizedName() + ".name";
                } else {
                    key = item.getUnlocalizedNameInefficiently(stack) + ".name";
                }
                checkStack(label, stack, translation(label, key));
            }
        }
    }

    private void auditBlocksAndFluids() {
        for (Block block : ForgeRegistries.BLOCKS.getValuesCollection()) {
            ResourceLocation id = block.getRegistryName();
            if (!ownedByPort(id)) continue;
            blocks++;
            String label = "block " + id;
            checkName(label, block.getLocalizedName(), translation(label, block.getUnlocalizedName() + ".name"), false);
        }
        for (Fluid fluid : FluidRegistry.getRegisteredFluids().values()) {
            FluidStack stack = new FluidStack(fluid, 1000);
            // Fluid names aren't Forge ResourceLocations; the registered fluid block also provides ownership.
            if (!ResourcefulBees.MOD_ID.equals(FluidRegistry.getModId(stack))
                    && (fluid.getBlock() == null || !ownedByPort(fluid.getBlock().getRegistryName()))) continue;
            fluids++;
            String label = "fluid " + fluid.getName();
            checkName(label, stack.getLocalizedName(), translation(label, fluid.getUnlocalizedName(stack)), false);
        }
    }

    private void auditBees() {
        IIngredientRegistry registry = Internal.getIngredientRegistry();
        Map<ResourceLocation, EntityIngredient> registered = new HashMap<>();
        for (EntityIngredient ingredient : registry.getAllIngredients(JEICompat.ENTITY)) registered.put(ingredient.id, ingredient);
        ItemBeeJar jar = BeeContainers.jar();
        String jarName = translation("filled jar container name", FILLED_JAR);
        checkName("filled jar container name", I18n.format(FILLED_JAR), jarName, false);
        for (BeeDefinition bee : BeeContent.definitions()) {
            ResourceLocation id = bee.id();
            if (!BeeContent.hasBundledType(id)) continue;
            bees++;
            coveredCourier |= COURIER.equals(id);
            String label = "bee " + id;
            boolean allowsRgb = RGBEE.equals(id);
            String translationName = EntityList.getTranslationName(id);
            Entity entity = EntityList.createEntityByIDFromName(id, client.world); // Never add it to the world.
            if (!ForgeRegistries.ENTITIES.containsKey(id) || translationName == null || entity == null) {
                failures.add(label + ": missing Forge entity registration or translation identity");
                continue;
            }
            String expected = translation(label, "entity." + translationName + ".name");
            if (COURIER.equals(id) || allowsRgb) FMLLog.log.info("[zh names] {}: {}", id, expected);
            checkName(label + " entity", entity.getDisplayName().getUnformattedText(), expected, allowsRgb);
            EntityIngredient ingredient = registered.get(id);
            if (ingredient == null) {
                failures.add(label + ": absent from JEI's entity ingredient registry");
            } else {
                checkName(label + " JEI name", registry.getIngredientHelper(ingredient).getDisplayName(ingredient), expected, allowsRgb);
                List<String> tooltip = registry.getIngredientRenderer(ingredient).getTooltip(client, ingredient, ITooltipFlag.TooltipFlags.NORMAL);
                checkName(label + " JEI tooltip title", firstLine(tooltip), expected, allowsRgb);
            }
            String jarLabel = "filled jar " + id;
            ItemStack filled = jar.displayJar(id, bee.jarColor());
            if (!ItemBeeJar.isFilled(filled) || !id.equals(ItemBeeJar.species(filled))) {
                failures.add(jarLabel + ": wrong type or not filled");
                continue;
            }
            jars++;
            if (expected != null && jarName != null) {
                String suffix = translation(jarLabel, JAR_OCCUPANT, expected);
                if (suffix != null) {
                    if (!suffix.contains(expected)) failures.add(jarLabel + ": " + JAR_OCCUPANT + " omits the bee name");
                    checkStack(jarLabel, filled, jarName + suffix);
                }
            }
        }
    }

    private String translation(String label, String key, Object... args) {
        if (!zhOnly.hasKey(key)) {
            failures.add(label + ": missing explicit zh_cn key " + key + " (active: " + I18n.format(key, args) + ")");
            return null;
        }
        String expected = zhOnly.formatMessage(key, args);
        if (expected.trim().isEmpty() || key.equals(expected) || expected.startsWith("Format error:")) {
            failures.add(label + ": unusable zh_cn value for " + key + " = " + expected);
            return null;
        }
        String active = I18n.format(key, args);
        if (!expected.equals(active)) {
            failures.add(label + ": active I18n differs for " + key + " (expected '" + expected + "', got '" + active + "')");
        }
        return expected;
    }

    private void checkStack(String label, ItemStack stack, String expected) {
        checkName(label, stack.getDisplayName(), expected, false);
        checkName(label + " tooltip title", firstLine(stack.getTooltip(client.player, ITooltipFlag.TooltipFlags.NORMAL)), expected, false);
    }

    private void checkName(String label, String actual, String expected, boolean allowsRgb) {
        if (expected == null) return; // The missing locale entry is already reported.
        String name = actual == null ? "" : TextFormatting.getTextWithoutFormattingCodes(actual).trim();
        String wanted = TextFormatting.getTextWithoutFormattingCodes(expected).trim();
        if (!wanted.equals(name)) {
            failures.add(label + ": expected zh_cn '" + wanted + "', got '" + name + "'");
        } else if (!(allowsRgb && "RGBee".equals(name))
                && name.codePoints().noneMatch(cp -> Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN)) {
            failures.add(label + ": name has no Chinese characters: '" + name + "'");
        }
    }

    private static String firstLine(List<String> tooltip) { return tooltip.isEmpty() ? null : tooltip.get(0); }

    private static boolean ownedByPort(ResourceLocation id) {
        return id != null && ResourcefulBees.MOD_ID.equals(id.getResourceDomain());
    }
}
