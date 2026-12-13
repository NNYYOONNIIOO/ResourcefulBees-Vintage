package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/** Binds server-authored display rows to the stations and renderable entities on this client. */
final class HiveView {
    private HiveView() {}

    static List<Row> rows(List<HiveDisplay> snapshot, Stations stations) {
        List<Row> rows = new ArrayList<>();
        for (HiveDisplay display : snapshot) {
            EntityEntry entry = ForgeRegistries.ENTITIES.getValue(display.bee);
            if (entry == null || !EntityLivingBase.class.isAssignableFrom(entry.getEntityClass())) continue;
            List<ItemStack> machines = display.apiary ? stations.apiary(ApiaryTier.values()[display.tier - 1])
                    : stations.nests(HiveTier.values()[display.tier - 1]);
            if (!machines.isEmpty()) rows.add(new Row(display.bee, machines, display.output(), display.apiary));
        }
        return rows;
    }

    static final class Row {
        final ResourceLocation bee;
        final List<ItemStack> stations;
        final ItemStack output;
        final boolean apiary;

        Row(ResourceLocation bee, List<ItemStack> stations, ItemStack output, boolean apiary) {
            this.bee = bee;
            this.stations = stations;
            this.output = output;
            this.apiary = apiary;
        }
    }

    static final class Stations {
        private final Map<HiveTier, List<ItemStack>> nests = new EnumMap<>(HiveTier.class);
        private final Map<ApiaryTier, ItemStack> apiaries = new EnumMap<>(ApiaryTier.class);

        static Stations registered() {
            Map<ApiaryTier, BlockApiary> blocks = new EnumMap<>(ApiaryTier.class);
            for (ApiaryTier tier : ApiaryTier.values()) blocks.put(tier, ApiaryContent.apiary(tier));
            return new Stations(PortContent.nests(), blocks);
        }

        Stations(Collection<BlockResourcefulNest> nests, Map<ApiaryTier, BlockApiary> apiaries) {
            for (BlockResourcefulNest block : nests) {
                ItemStack stack = new ItemStack(block);
                if (!stack.isEmpty()) this.nests.computeIfAbsent(block.tier(), tier -> new ArrayList<>()).add(stack);
            }
            this.nests.replaceAll((tier, stacks) -> Collections.unmodifiableList(stacks));
            apiaries.forEach((tier, block) -> {
                if (block == null) return;
                ItemStack stack = new ItemStack(block);
                if (!stack.isEmpty()) this.apiaries.put(tier, stack);
            });
        }

        List<ItemStack> nests(HiveTier tier) { return nests.getOrDefault(tier, Collections.emptyList()); }

        List<ItemStack> apiary(ApiaryTier tier) {
            ItemStack station = apiaries.get(tier);
            return station == null ? Collections.emptyList() : Collections.singletonList(station);
        }

        List<ItemStack> catalysts() {
            List<ItemStack> catalysts = new ArrayList<>(nests(HiveTier.ONE));
            catalysts.addAll(apiaries.values());
            return catalysts;
        }
    }
}
