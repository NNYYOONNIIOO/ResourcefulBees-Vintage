package com.teamresourceful.resourcefulbees.registry;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.storage.loot.LootEntryItem;
import net.minecraft.world.storage.loot.LootPool;
import net.minecraft.world.storage.loot.conditions.LootCondition;
import net.minecraft.world.storage.loot.functions.LootFunction;
import net.minecraftforge.event.LootTableLoadEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.common.worldgen.FFDArchaeology;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;

/** Extends FFD's one-roll rare find pool without replacing its original archaeology loot. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class TrailRuinsPotteryLoot {
    private static final ResourceLocation TABLE = FFDArchaeology.TRAIL_RUINS_RARE_LOOT;
    private static final String ASSET = "/assets/" + TABLE.getResourceDomain() + "/loot_tables/" + TABLE.getResourcePath() + ".json";
    private static final String POOL = "find";
    private static final int WEIGHT = 1;
    private static final Item[] SHERDS = {PotteryContent.BEE, PotteryContent.HONEYCOMB};

    private TrailRuinsPotteryLoot() {}

    @SubscribeEvent
    public static void onLootTableLoad(LootTableLoadEvent event) {
        if (!TABLE.equals(event.getName())) return;
        LootPool pool = event.getTable().getPool(POOL);
        if (pool == null) return;
        for (Item sherd : SHERDS) {
            String id = sherd.getRegistryName().toString();
            if (pool.getEntry(id) == null) {
                pool.addEntry(new LootEntryItem(sherd, WEIGHT, 0, new LootFunction[0], new LootCondition[0], id));
            }
        }
    }

    /** FFD's JEI parser reads the classpath asset, not the server's Forge loot event. */
    public static InputStream openForJei(Class<?> owner, String path) {
        InputStream original = owner.getResourceAsStream(path);
        if (original == null || !ASSET.equals(path)) return original;
        try (Reader reader = new InputStreamReader(original, StandardCharsets.UTF_8)) {
            JsonObject table = new JsonParser().parse(reader).getAsJsonObject();
            for (JsonElement element : table.getAsJsonArray("pools")) {
                JsonObject pool = element.getAsJsonObject();
                if (!pool.has("name") || !POOL.equals(pool.get("name").getAsString())) continue;
                for (Item sherd : SHERDS) {
                    String id = sherd.getRegistryName().toString();
                    if (containsItem(pool, id)) continue;
                    JsonObject entry = new JsonObject();
                    entry.addProperty("type", "item");
                    entry.addProperty("name", id);
                    entry.addProperty("weight", WEIGHT);
                    pool.getAsJsonArray("entries").add(entry);
                }
                return new ByteArrayInputStream(table.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException | RuntimeException invalid) {
            FMLLog.log.warn("Could not extend FFD's trail ruins JEI loot table", invalid);
        }
        return owner.getResourceAsStream(path);
    }

    private static boolean containsItem(JsonObject pool, String id) {
        for (JsonElement element : pool.getAsJsonArray("entries")) {
            JsonObject entry = element.getAsJsonObject();
            if (entry.has("name") && id.equals(entry.get("name").getAsString())) return true;
        }
        return false;
    }
}
