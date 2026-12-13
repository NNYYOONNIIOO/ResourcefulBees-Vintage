package com.teamresourceful.resourcefulbees.enchantment;

import net.minecraft.enchantment.Enchantment;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.registry.RegistryNamespaced;
import xy177.farmersfuturedelight.common.enchantment.EnchantmentSwiftSneak;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Invoked only at the implicit loot and legacy trade draws. Explicit loot lists never use these hooks. */
public final class HiveBreakPoolHooks {
    private HiveBreakPoolHooks() {}

    public static boolean noLootChoice(List<Enchantment> candidates) {
        // Use the original no-compatible-enchantment path if excluding Hive Break leaves nothing.
        return candidates.isEmpty() || (candidates.size() == 1 && excluded(candidates.get(0)));
    }

    public static Object lootChoice(List<Enchantment> candidates, int firstIndex, Random random) {
        Enchantment first = candidates.get(firstIndex);
        if (!excluded(first)) return first;
        // The eligible list is unique (registry entries). Choose uniformly, skipping just this index.
        int index = random.nextInt(candidates.size() - 1);
        return candidates.get(index < firstIndex ? index : index + 1);
    }

    public static Object tradeChoice(RegistryNamespaced<ResourceLocation, Enchantment> registry, Random random) {
        Enchantment first = (Enchantment) EnchantmentSwiftSneak.randomTrade(registry, random);
        if (!excluded(first)) return first;
        // Start with FFD's own trade candidates so its Swift Sneak exclusion remains in force.
        List<Enchantment> alternatives = new ArrayList<>();
        EnchantmentSwiftSneak.discoverable(registry).forEachRemaining(candidate -> {
            if (!excluded(candidate)) alternatives.add(candidate);
        });
        // The trade registry always contains vanilla enchantments. The caller still sets level and price.
        return alternatives.get(random.nextInt(alternatives.size()));
    }

    private static boolean excluded(Enchantment enchantment) {
        return HiveBreakEnchantment.ID.equals(enchantment.getRegistryName());
    }
}
