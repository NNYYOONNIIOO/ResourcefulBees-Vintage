package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** A complete, validated trait/ability snapshot; preparing it never mutates the active data or Forge registries. */
public final class BeeTraitData {
    public static final int MAX_PACKET_BYTES = 512 * 1024;
    static final String TRAITS = "resourcefulbees/traits";
    static final String ABILITIES = "resourcefulbees/abilities";

    private final Map<ResourceLocation, JsonObject> traits;
    private final Map<ResourceLocation, BeeAbilityDefinition> abilities;
    private final Map<ResourceLocation, BeeTraits> profiles;
    private final byte[] packet;

    private BeeTraitData(Map<ResourceLocation, JsonObject> traits, Map<ResourceLocation, BeeAbilityDefinition> abilities,
                         Map<ResourceLocation, BeeTraits> profiles, byte[] packet) {
        this.traits = Collections.unmodifiableMap(traits);
        this.abilities = Collections.unmodifiableMap(abilities);
        this.profiles = Collections.unmodifiableMap(profiles);
        this.packet = packet;
    }

    public static BeeTraitData prepare(Path config, Path worldPacks, Collection<Path> modSources, BundledDefaults startup,
                                       Collection<BeeDefinition> bees) throws IOException {
        Map<String, Map<ResourceLocation, LegacyDataPacks.Resource>> packs = LegacyDataPacks.load(modSources, worldPacks, TRAITS, ABILITIES);
        return prepare(config, startup, bees, packs.get(TRAITS), packs.get(ABILITIES));
    }

    static BeeTraitData prepare(Path config, BundledDefaults startup, Collection<BeeDefinition> bees,
                                Map<ResourceLocation, LegacyDataPacks.Resource> traitSources,
                                Map<ResourceLocation, LegacyDataPacks.Resource> abilitySources) throws IOException {
        Map<ResourceLocation, JsonObject> traits = BundledDefaults.loadLocalTraits(config,
                startup.devBeesEnabled(), startup.supporterBeesEnabled());
        traitSources.forEach((id, resource) -> traits.put(id, resource.object()));
        Map<ResourceLocation, JsonObject> abilityJson = new LinkedHashMap<>();
        abilitySources.forEach((id, resource) -> abilityJson.put(id, resource.object()));
        Map<ResourceLocation, JsonObject> bases = new LinkedHashMap<>();
        for (BeeDefinition bee : bees) bases.put(bee.id(), bee.traits().encodeBase());
        return compile(traits, abilityJson, bases, traitSources, abilitySources);
    }

    public static BeeTraitData fromPacket(byte[] packet) throws IOException {
        checkSize(packet);
        JsonObject raw;
        try (Reader reader = new InputStreamReader(new ByteArrayInputStream(packet), StandardCharsets.UTF_8.newDecoder())) {
            raw = BundledDefaults.readObject(reader, "server trait snapshot");
        }
        return compile(readMap(raw, "traits"), readMap(raw, "abilities"), readMap(raw, "profiles"),
                Collections.emptyMap(), Collections.emptyMap());
    }

    private static BeeTraitData compile(Map<ResourceLocation, JsonObject> traits, Map<ResourceLocation, JsonObject> abilityJson,
                                        Map<ResourceLocation, JsonObject> bases,
                                        Map<ResourceLocation, LegacyDataPacks.Resource> traitSources,
                                        Map<ResourceLocation, LegacyDataPacks.Resource> abilitySources) throws IOException {
        Map<ResourceLocation, BeeAbilityDefinition> abilities = new LinkedHashMap<>(BeeAbilityDefinition.builtins());
        for (Map.Entry<ResourceLocation, JsonObject> entry : abilityJson.entrySet()) {
            ResourceLocation id = entry.getKey();
            String origin = origin(id, abilitySources);
            if (abilities.containsKey(id)) throw new IOException("Datapack ability conflicts with built-in ability " + id + origin);
            try {
                abilities.put(id, BeeAbilityDefinition.decode(id, entry.getValue()));
            } catch (IllegalArgumentException invalid) {
                throw new IOException("Invalid bee ability " + id + origin + ": " + invalid.getMessage(), invalid);
            }
        }
        for (Map.Entry<ResourceLocation, JsonObject> trait : traits.entrySet()) {
            for (ResourceLocation id : BeeTraits.abilityReferences(trait.getValue())) {
                if (!abilities.containsKey(id)) {
                    throw new IOException("Trait " + trait.getKey() + origin(trait.getKey(), traitSources) + " references unknown ability " + id);
                }
            }
        }
        Map<ResourceLocation, BeeTraits> profiles = new LinkedHashMap<>();
        for (Map.Entry<ResourceLocation, JsonObject> base : bases.entrySet()) {
            try {
                profiles.put(base.getKey(), BeeTraits.fromBase(base.getValue(), traits));
            } catch (RuntimeException invalid) {
                throw new IOException("Cannot rebind traits for " + base.getKey(), invalid);
            }
        }
        return new BeeTraitData(traits, abilities, profiles, encode(traits, abilityJson, bases));
    }

    private static String origin(ResourceLocation id, Map<ResourceLocation, LegacyDataPacks.Resource> sources) {
        LegacyDataPacks.Resource source = sources.get(id);
        return source == null ? "" : " in " + source.source();
    }

    private static byte[] encode(Map<ResourceLocation, JsonObject> traits, Map<ResourceLocation, JsonObject> abilities,
                                 Map<ResourceLocation, JsonObject> profiles) throws IOException {
        JsonObject raw = new JsonObject();
        raw.add("traits", writeMap(traits));
        raw.add("abilities", writeMap(abilities));
        raw.add("profiles", writeMap(profiles));
        byte[] result = raw.toString().getBytes(StandardCharsets.UTF_8);
        checkSize(result);
        return result;
    }

    private static void checkSize(byte[] bytes) throws IOException {
        if (bytes.length == 0 || bytes.length > MAX_PACKET_BYTES) {
            throw new IOException("Trait snapshot length is outside 1.." + MAX_PACKET_BYTES + " bytes: " + bytes.length);
        }
    }

    private static JsonObject writeMap(Map<ResourceLocation, JsonObject> entries) {
        JsonObject raw = new JsonObject();
        entries.forEach((id, json) -> raw.add(id.toString(), json));
        return raw;
    }

    private static Map<ResourceLocation, JsonObject> readMap(JsonObject raw, String key) throws IOException {
        JsonElement data = raw.get(key);
        if (data == null || !data.isJsonObject()) throw new IOException("Missing trait snapshot object " + key);
        Map<ResourceLocation, JsonObject> values = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : data.getAsJsonObject().entrySet()) {
            final ResourceLocation id;
            try { id = BeeTraits.modernId(entry.getKey()); }
            catch (IllegalArgumentException invalid) { throw new IOException("Invalid trait snapshot ID " + entry.getKey(), invalid); }
            if (!id.toString().equals(entry.getKey()) || !entry.getValue().isJsonObject()) {
                throw new IOException("Invalid trait snapshot entry " + key + "/" + entry.getKey());
            }
            values.put(id, entry.getValue().getAsJsonObject());
        }
        return values;
    }

    public int abilityCount() { return abilities.size(); }
    public Set<ResourceLocation> traitIds() { return traits.keySet(); }
    @Nullable public BeeAbilityDefinition ability(ResourceLocation id) { return abilities.get(id); }
    public BeeTraits profile(BeeDefinition bee) { return profiles.getOrDefault(bee.id(), bee.traits()); }
    public byte[] packet() { return packet.clone(); }

    @Nullable public JsonObject trait(ResourceLocation id) {
        JsonObject raw = traits.get(id);
        return raw == null ? null : new JsonParser().parse(raw.toString()).getAsJsonObject();
    }
}
