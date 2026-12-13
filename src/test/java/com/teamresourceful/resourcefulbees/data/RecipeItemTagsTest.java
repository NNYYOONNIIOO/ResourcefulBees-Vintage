package com.teamresourceful.resourcefulbees.data;

import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.junit.Assert.*;

public final class RecipeItemTagsTest {
    private static final String DIR = "tags/item";
    private static final ResourceLocation FUEL = new ResourceLocation("r", "nested/fuel");
    private static final ResourceLocation CARBON = new ResourceLocation("r", "carbon");
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void layersAreFrozenAndKeepLegacyVariantsDistinct() throws IOException {
        Path mod = temporary.newFolder("mod").toPath(), packs = temporary.newFolder("packs").toPath();
        Path overlay = packs.resolve("a-overlay");
        write(overlay.resolve("pack.mcmeta"), "{\"pack\":{}}");
        write(mod.resolve("data/r/tags/item/carbon.json"), "{\"values\":[\"minecraft:coal\",\"minecraft:charcoal\"]}");
        write(mod.resolve("data/r/tags/item/nested/fuel.json"), "{\"values\":[\"#r:carbon\"]}");
        Path carbon = overlay.resolve("data/r/tags/item/carbon.json");
        write(carbon, "{\"values\":[{\"id\":\"r:missing\",\"required\":false}],\"remove\":[\"minecraft:coal\"]}");
        Predicate<ItemStack> initial = load(mod, packs).ingredient(FUEL);
        assertTrue(initial.test(new ItemStack(Items.COAL, 17, 1)));
        assertFalse(initial.test(new ItemStack(Items.COAL, 1, 0)));
        assertFalse(initial.test(ItemStack.EMPTY));

        write(carbon, "{\"replace\":true,\"values\":[\"minecraft:coal\"]}");
        Predicate<ItemStack> replacement = load(mod, packs).ingredient(FUEL);
        assertFalse(replacement.test(new ItemStack(Items.COAL, 1, 1)));
        assertTrue(replacement.test(new ItemStack(Items.COAL, 1, 0)));
        assertTrue(initial.test(new ItemStack(Items.COAL, 1, 1)));

        write(carbon, "{\"replace\":true,\"values\":[]}");
        RecipeItemTags empty = load(mod, packs);
        assertTrue(empty.contains(CARBON));
        assertFalse(empty.ingredient(FUEL).test(new ItemStack(Items.COAL)));
        assertThrows(IllegalArgumentException.class, () -> empty.ingredient(new ResourceLocation("r", "unknown")));
        write(carbon, "{\"replace\":true,\"values\":[\"r:required_but_missing\"]}");
        IOException failed = assertThrows(IOException.class, () -> load(mod, packs));
        assertTrue(failed.getMessage(), failed.getMessage().contains("r:required_but_missing"));
        assertTrue(replacement.test(new ItemStack(Items.COAL)));
    }

    @Test public void replacingSmallFlowersUpdatesTheParentInPlaceAndPreservesItsDirectMembers() throws IOException {
        ResourceLocation flowers = new ResourceLocation("minecraft", "flowers");
        ResourceLocation small = new ResourceLocation("minecraft", "small_flowers");
        RecipeItemTags initial = RecipeItemTags.projectWithVanillaFlowers(
                Collections.emptyMap(), LegacyItemIds::resolveItem, file -> false);
        List<String> initialSmall = keys(initial.displayStacks(small));
        List<String> initialParent = keys(initial.displayStacks(flowers));
        assertEquals(Arrays.asList("minecraft:yellow_flower@0", "minecraft:red_flower@0", "minecraft:red_flower@1"),
                initialSmall.subList(0, 3));
        assertEquals(initialSmall, initialParent.subList(0, initialSmall.size()));
        assertEquals(Arrays.asList("minecraft:double_plant@0", "minecraft:double_plant@1",
                        "minecraft:double_plant@5", "minecraft:double_plant@4"),
                initialParent.subList(initialSmall.size(), initialSmall.size() + 4));

        Path packs = temporary.newFolder("flowers-packs").toPath();
        Path overlay = packs.resolve("food");
        write(overlay.resolve("pack.mcmeta"), "{\"pack\":{}}");
        Path file = overlay.resolve("data/minecraft/tags/item/small_flowers.json");
        write(file, "{\"replace\":true,\"values\":[\"minecraft:blue_orchid\",\"minecraft:charcoal\",\"minecraft:poppy\",\"minecraft:blue_orchid\"]}");
        RecipeItemTags replacement = RecipeItemTags.projectWithVanillaFlowers(LegacyDataPacks.scan(
                Collections.emptyList(), packs, Collections.singleton(DIR)).layers(DIR), LegacyItemIds::resolveItem, layer -> false);
        List<String> replacedSmall = Arrays.asList("minecraft:red_flower@1", "minecraft:coal@1", "minecraft:red_flower@0");
        assertEquals(replacedSmall, keys(replacement.displayStacks(small)));
        List<String> replacedParent = new ArrayList<>(replacedSmall);
        replacedParent.addAll(initialParent.subList(initialSmall.size(), initialParent.size()));
        assertEquals(replacedParent, keys(replacement.displayStacks(flowers)));
        assertTrue(replacement.matches(flowers, new ItemStack(Items.COAL, 8, 1)));
        assertFalse(replacement.matches(flowers, new ItemStack(Items.COAL, 1, 0)));
        assertFalse(replacement.matches(flowers, new ItemStack(Blocks.YELLOW_FLOWER)));
        assertTrue(initial.matches(flowers, new ItemStack(Blocks.YELLOW_FLOWER)));
    }

    private static List<String> keys(List<ItemStack> items) {
        return items.stream().map(stack -> stack.getItem().getRegistryName() + "@" + stack.getMetadata())
                .collect(Collectors.toList());
    }

    @Test public void pinnedWaxToolTagKeepsItsNestedWaxReference() throws IOException {
        LegacyDataPacks.Resource file = LegacyDataPacks.bundled(
                "/resourcefulbees-port/item-tags/resourcefulbees/tags/item/waxed_tool_materials.json");
        assertEquals("#c:wax", file.object().getAsJsonArray("values").get(0).getAsString());
    }

    private static RecipeItemTags load(Path mod, Path packs) throws IOException {
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = LegacyDataPacks.scan(
                Collections.singleton(mod), packs, Collections.singleton(DIR)).layers(DIR);
        return RecipeItemTags.projected(layers, Collections.emptyMap(), LegacyItemIds::resolveItem, file -> false);
    }

    private static void write(Path file, String json) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
    }
}
