package com.teamresourceful.resourcefulbees.trade;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/** The command export is an instance-level bottom layer, not a general-purpose world pack. */
final class BeekeeperExportedTrades {
    private static final String DOMAIN = ResourcefulBees.MOD_ID;
    private static final String DATA = "data/" + DOMAIN + "/";
    private static final String PREFIX = "beekeeper/";
    private static final int[] RANKS = {3, 5};
    static final BeekeeperExportedTrades EMPTY = new BeekeeperExportedTrades(null, Collections.emptyMap());

    @Nullable private final Path root;
    private final Map<ResourceLocation, JsonObject> tags;

    private BeekeeperExportedTrades(@Nullable Path root, Map<ResourceLocation, JsonObject> tags) {
        this.root = root;
        this.tags = tags;
    }

    static BeekeeperExportedTrades read(Path config) throws IOException {
        if (!Files.isDirectory(config, LinkOption.NOFOLLOW_LINKS)) return EMPTY;
        Path root = config.resolve("resources");
        Map<ResourceLocation, JsonObject> tags = new HashMap<>();
        for (int rank : RANKS) {
            ResourceLocation id = new ResourceLocation(DOMAIN, PREFIX + "level_" + rank);
            String relative = resourcePath(BeekeeperProfession.TRADE_TAGS, id);
            LegacyDataPacks.Resource file = LegacyDataPacks.readConfigFile(root, relative);
            if (file == null) continue;
            try {
                JsonObject data = file.object();
                BeekeeperTradeTable.fields(data, "replace", "values");
                JsonElement replace = data.get("replace");
                if (replace == null || !replace.isJsonPrimitive() || !replace.getAsJsonPrimitive().isBoolean() || replace.getAsBoolean()) {
                    throw new IllegalArgumentException("An exported tag must have replace:false");
                }
                for (JsonElement entry : data.getAsJsonArray("values")) {
                    if (!entry.isJsonPrimitive() || !entry.getAsJsonPrimitive().isString()
                            || !entry.getAsString().startsWith(DOMAIN + ":" + PREFIX + rank + "/")) {
                        throw new IllegalArgumentException("An exported tag must reference direct rank " + rank + " trades of " + DOMAIN);
                    }
                }
                tags.put(id, data);
            } catch (RuntimeException invalid) {
                throw new IllegalArgumentException("Invalid exported beekeeper tag " + id + " at " + file.source() + ": "
                        + invalid.getMessage(), invalid);
            }
        }
        return new BeekeeperExportedTrades(root, Collections.unmodifiableMap(tags));
    }

    boolean hasNoTags() { return tags.isEmpty(); }

    @Nullable JsonObject tag(ResourceLocation id) { return tags.get(id); }

    @Nullable LegacyDataPacks.Resource trade(ResourceLocation id) {
        if (root == null || !DOMAIN.equals(id.getResourceDomain())) return null;
        for (int rank : RANKS) {
            if (!id.getResourcePath().startsWith(PREFIX + rank + "/")) continue;
            String relative = resourcePath(BeekeeperProfession.TRADES, id);
            // Resolve only reachable fallback IDs. Hidden or unreferenced files aren't decoded.
            try { return LegacyDataPacks.readConfigFile(root, relative); }
            catch (IOException invalid) {
                throw new IllegalArgumentException("Cannot read exported beekeeper trade " + id + " at " + root.resolve(relative)
                        + ": " + invalid.getMessage(), invalid);
            }
        }
        return null;
    }

    private static String resourcePath(String directory, ResourceLocation id) {
        return DATA + directory + "/" + id.getResourcePath() + ".json";
    }
}
