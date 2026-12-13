package com.teamresourceful.resourcefulbees.trade;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/** In-memory defaults at the two FFD 9963505 profession loader seams; never writes configuration. */
public final class FfdBeekeeperWorkstations {
    private static final String CAREER = "beekeeper";
    private static final JsonObject STOCK_FALLBACK = stockFallback();

    private FfdBeekeeperWorkstations() {}

    public static Collection<VillagerProfession> fallbackCandidates(Collection<VillagerProfession> professions) {
        VillagerProfession beekeeper = registeredBeekeeper();
        if (beekeeper == null) return professions;
        List<VillagerProfession> others = new ArrayList<>(professions);
        others.removeIf(profession -> profession == beekeeper);
        return others;
    }

    public static Iterator<JsonElement> activeMappings(JsonArray persisted) {
        if (registeredBeekeeper() == null) return persisted.iterator();
        JsonArray active = new JsonArray();
        boolean explicit = false;
        for (JsonElement row : persisted) {
            // Do not infer edit history. Recognize only the exact enabled chest row FFD generated.
            if (STOCK_FALLBACK.equals(row)) continue;
            active.add(row);
            explicit |= configuresBeekeeper(row);
        }
        if (!explicit) {
            JsonArray workstations = new JsonArray();
            // ModPOIs in 26.3 selects the registered BeeHolderBlock families and all their states.
            PortContent.nests().forEach(block -> addStation(workstations, block));
            for (ApiaryTier tier : ApiaryTier.values()) addStation(workstations, ApiaryContent.apiary(tier));
            addStation(workstations, FlowHiveContent.FLOW_HIVE);
            addStation(workstations, ColonyContent.CONTROLLER);
            if (workstations.size() != 0) active.add(mapping(workstations));
        }
        return active.iterator();
    }

    private static VillagerProfession registeredBeekeeper() {
        VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(BeekeeperProfession.ID);
        if (profession == null || !BeekeeperProfession.ID.equals(profession.getRegistryName())
                || !Collections.singletonList(CAREER).equals(FFDProfessionWorkstations.careerNames(profession))
                || !(profession.getCareer(0) instanceof BeekeeperProfession.Career)) return null;
        return profession;
    }

    private static boolean configuresBeekeeper(JsonElement row) {
        if (!row.isJsonObject()) return false;
        JsonObject entry = row.getAsJsonObject();
        JsonElement profession = entry.get("profession");
        if (profession == null || !profession.isJsonPrimitive()) return false;
        try {
            if (!BeekeeperProfession.ID.equals(new ResourceLocation(profession.getAsString()))) return false;
        } catch (IllegalArgumentException malformedId) {
            return false; // Leave the other entry for FFD to diagnose in its own per-row guard.
        }
        JsonElement career = entry.get("career");
        // Preserve even a disabled, empty or malformed override for this career. FFD diagnoses invalid JSON.
        return career == null || !career.isJsonPrimitive() || "*".equals(career.getAsString())
                || CAREER.equals(career.getAsString());
    }

    private static void addStation(JsonArray workstations, Block block) {
        if (block == null) return;
        ResourceLocation id = block.getRegistryName();
        if (id == null || ForgeRegistries.BLOCKS.getValue(id) != block) return;
        JsonObject matcher = new JsonObject();
        matcher.addProperty("block", id.toString()); // No metadata/properties: all states, as upstream.
        workstations.add(matcher);
    }

    private static JsonObject mapping(JsonArray workstations) {
        JsonObject entry = new JsonObject();
        entry.addProperty("profession", BeekeeperProfession.ID.toString());
        entry.addProperty("career", CAREER);
        entry.add("workstations", workstations);
        return entry;
    }

    private static JsonObject stockFallback() {
        JsonArray workstations = new JsonArray();
        JsonObject chest = new JsonObject();
        chest.addProperty("block", "minecraft:chest");
        workstations.add(chest);
        JsonObject entry = mapping(workstations);
        entry.addProperty("enabled", true);
        entry.addProperty("generatedFallback", true);
        return entry;
    }
}
