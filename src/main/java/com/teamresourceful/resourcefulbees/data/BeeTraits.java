package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import net.minecraft.util.ResourceLocation;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/** A bee's trait/v1 profile and the union of the traits it references. No legacy registry lookups during decoding. */
public final class BeeTraits {
    private static final Pattern MODERN_ID = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    public final int auraRange;
    public final int sculkCharge;
    public final Set<ResourceLocation> ids;
    public final Set<Effect> stingEffects;
    public final Set<String> damageImmunities;
    public final Set<ResourceLocation> potionImmunities;
    public final Set<Damage> damageTypes;
    public final Set<ResourceLocation> abilities;
    public final Set<ResourceLocation> particles;
    public final Set<Aura> auras;

    BeeTraits(BundledDefaults defaults, JsonObject raw) {
        this(raw, id -> defaults.definition(BundledDefaults.Kind.TRAIT, id).orElse(null));
    }

    private BeeTraits(JsonObject raw, Function<ResourceLocation, JsonObject> definitions) {
        this(range(raw, "auraRange", 3, 20, BeeConfig.beeAuraRange),
                range(raw, "sculkCharge", 10, 1000, BeeConfig.beeSculkCharge),
                raw.has("traits") ? set(raw.get("traits"), BeeTraits::id) : Collections.emptySet(), definitions);
    }

    static BeeTraits fromBase(JsonObject raw, Map<ResourceLocation, JsonObject> definitions) {
        return new BeeTraits(raw, definitions::get);
    }

    JsonObject encodeBase() {
        JsonObject raw = new JsonObject();
        raw.addProperty("auraRange", auraRange);
        raw.addProperty("sculkCharge", sculkCharge);
        JsonArray traits = new JsonArray();
        for (ResourceLocation id : ids) traits.add(new JsonPrimitive(id.toString()));
        raw.add("traits", traits);
        return raw;
    }

    BeeTraits resolve(Map<ResourceLocation, JsonObject> definitions) {
        return new BeeTraits(auraRange, sculkCharge, ids, definitions::get);
    }

    static Set<ResourceLocation> abilityReferences(JsonObject trait) {
        return field(trait, "specialAbilities", value -> modernId(string(value)));
    }

    private BeeTraits(int auraRange, int sculkCharge, Set<ResourceLocation> ids,
                      Function<ResourceLocation, JsonObject> definitions) {
        this.auraRange = auraRange;
        this.sculkCharge = sculkCharge;
        this.ids = ids;
        Set<Effect> stingEffects = new LinkedHashSet<>();
        Set<String> damageImmunities = new LinkedHashSet<>();
        Set<ResourceLocation> potionImmunities = new LinkedHashSet<>();
        Set<Damage> damageTypes = new LinkedHashSet<>();
        Set<ResourceLocation> abilities = new LinkedHashSet<>();
        Set<ResourceLocation> particles = new LinkedHashSet<>();
        Set<Aura> auras = new LinkedHashSet<>();
        for (ResourceLocation id : ids) {
            // An absent trait contributes no data in the pinned TraitRegistry.
            JsonObject data = definitions.apply(id);
            if (data == null) continue;
            TraitDetail detail = new TraitDetail(data);
            stingEffects.addAll(detail.stingEffects);
            damageImmunities.addAll(detail.damageImmunities);
            potionImmunities.addAll(detail.potionImmunities);
            damageTypes.addAll(detail.damageTypes);
            abilities.addAll(detail.abilities);
            particles.addAll(detail.particles);
            auras.addAll(detail.auras);
        }
        this.stingEffects = Collections.unmodifiableSet(stingEffects);
        this.damageImmunities = Collections.unmodifiableSet(damageImmunities);
        this.potionImmunities = Collections.unmodifiableSet(potionImmunities);
        this.damageTypes = Collections.unmodifiableSet(damageTypes);
        this.abilities = Collections.unmodifiableSet(abilities);
        this.particles = Collections.unmodifiableSet(particles);
        this.auras = Collections.unmodifiableSet(auras);
    }

    public boolean hasTraits() {
        return !stingEffects.isEmpty() || !damageImmunities.isEmpty() || !potionImmunities.isEmpty()
                || !damageTypes.isEmpty() || !abilities.isEmpty() || !particles.isEmpty() || !auras.isEmpty();
    }

    public boolean canPoison() { return damageTypes.isEmpty() && stingEffects.isEmpty(); }

    private static <T> Set<T> set(JsonElement array, Function<JsonElement, T> parser) {
        Set<T> result = new LinkedHashSet<>();
        for (JsonElement element : array.getAsJsonArray()) result.add(parser.apply(element));
        return Collections.unmodifiableSet(result);
    }

    private static <T> Set<T> field(JsonObject raw, String name, Function<JsonElement, T> parser) {
        return raw.has(name) ? orElse(() -> set(raw.get(name), parser), Collections.emptySet()) : Collections.emptySet();
    }

    private static ResourceLocation id(JsonElement raw) { return BeeSelector.parseId(string(raw)); }

    private static ResourceLocation damageSourceId(JsonElement raw) { return modernId(string(raw)); }

    private static ResourceLocation potionId(JsonElement raw) {
        // Validate before 1.12's ResourceLocation lowercases the ID. Keep valid mod IDs late-bound:
        // startup profiles may be decoded before Forge's Potion registry event.
        String value = string(raw);
        return modernId(value.startsWith(":") ? "minecraft" + value : value);
    }

    static ResourceLocation modernId(String value) {
        // Unlike the legacy ResourceLocation, the upstream codec rejects uppercase paths (e.g. Starry's "MAGIC").
        if (!MODERN_ID.matcher(value).matches()) {
            throw new IllegalArgumentException("Invalid modern ID: " + value);
        }
        return BeeSelector.parseId(value);
    }

    private static String string(JsonElement raw) {
        if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) throw new IllegalArgumentException("Not a string");
        return raw.getAsString();
    }

    private static int range(JsonObject raw, String key, int min, int max, int fallback) {
        if (!raw.has(key)) return fallback;
        JsonElement element = raw.get(key);
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Not a number: " + key);
        int value = element.getAsInt();
        if (value < min || value > max) throw new IllegalArgumentException("Out of range: " + key);
        return value;
    }

    private static <T> T orElse(Supplier<T> read, T fallback) {
        try { return read.get(); }
        catch (NullPointerException | IllegalArgumentException | IllegalStateException | ClassCastException invalid) { return fallback; }
    }

    /** The seven sections of one trait (the gameplay profile instead merges multiple traits). */
    public static final class TraitDetail {
        public final Set<Effect> stingEffects;
        public final Set<String> damageImmunities;
        public final Set<ResourceLocation> potionImmunities;
        public final Set<Damage> damageTypes;
        public final Set<ResourceLocation> abilities;
        public final Set<ResourceLocation> particles;
        public final Set<Aura> auras;

        public TraitDetail(JsonObject data) {
            stingEffects = field(data, "potionDamageEffects", value -> new Effect(value.getAsJsonObject()));
            damageImmunities = field(data, "damageImmunities", BeeTraits::string);
            potionImmunities = field(data, "potionImmunities", BeeTraits::potionId);
            damageTypes = field(data, "damageTypes", value -> new Damage(value.getAsJsonObject()));
            abilities = abilityReferences(data);
            particles = field(data, "particleType", BeeTraits::id);
            auras = field(data, "auras", value -> new Aura(value.getAsJsonObject()));
        }
    }

    public static final class Effect {
        public static final ResourceLocation LUCK = new ResourceLocation("minecraft", "luck");
        public final ResourceLocation id;
        public final int strength;

        private Effect(JsonObject raw) {
            id = orElse(() -> potionId(raw.get("effect")), LUCK);
            strength = orElse(() -> range(raw, "strength", 0, 4, 1), 1);
        }

        @Override public boolean equals(Object other) {
            return other instanceof Effect && strength == ((Effect) other).strength && id.equals(((Effect) other).id);
        }
        @Override public int hashCode() { return Objects.hash(id, strength); }
    }

    public static final class Damage {
        public final String type;
        public final int amplifier;

        private Damage(JsonObject raw) {
            type = raw.has("damageType") ? string(raw.get("damageType")) : "";
            amplifier = range(raw, "amplifier", 0, Integer.MAX_VALUE, 0);
        }

        @Override public boolean equals(Object other) {
            return other instanceof Damage && amplifier == ((Damage) other).amplifier && type.equals(((Damage) other).type);
        }
        @Override public int hashCode() { return Objects.hash(type, amplifier); }
    }

    public static final class Aura {
        public enum Type {
            // ResourcefulLib's EnumCodec accepts ordinals; keep the 26.3 AuraType order.
            BURNING, POTION, HEALING, EXPERIENCE, DAMAGING, EXPERIENCE_DRAIN;

            private static final Type[] BY_ORDINAL = values();

            private static Type decode(JsonElement raw) {
                if (raw != null && raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isNumber()) {
                    // Codec.INT narrows the Number before EnumCodec checks the ordinal bounds.
                    int ordinal = raw.getAsNumber().intValue();
                    if (ordinal >= 0 && ordinal < BY_ORDINAL.length) return BY_ORDINAL[ordinal];
                    throw new IllegalArgumentException("Unknown aura ordinal: " + ordinal);
                }
                return valueOf(string(raw).toUpperCase(Locale.ROOT));
            }
        }
        public final Type type;
        public final ResourceLocation damageSource;
        public final boolean damageHasEntity;
        public final int damageStrength;
        public final Effect potion;
        public final int modifier;
        public final boolean calmingDisabled;

        private Aura(JsonObject raw) {
            type = Type.decode(raw.get("aura"));
            JsonObject damage = orElse(() -> raw.get("damageEffect").getAsJsonObject(), new JsonObject());
            damageSource = orElse(() -> damageSourceId(damage.get("source")), new ResourceLocation("minecraft", "generic"));
            damageHasEntity = orElse(() -> BeeCombat.flag(damage, "hasEntity", false), false);
            damageStrength = orElse(() -> range(damage, "strength", 0, 20, 0), 0);
            potion = new Effect(orElse(() -> raw.get("potionEffect").getAsJsonObject(), new JsonObject()));
            modifier = orElse(() -> range(raw, "modifier", Integer.MIN_VALUE, Integer.MAX_VALUE, 0), 0);
            calmingDisabled = orElse(() -> BeeCombat.flag(raw, "calmingDisabled", false), false);
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Aura)) return false;
            Aura aura = (Aura) other;
            return type == aura.type && damageSource.equals(aura.damageSource) && damageHasEntity == aura.damageHasEntity
                    && damageStrength == aura.damageStrength && potion.equals(aura.potion) && modifier == aura.modifier
                    && calmingDisabled == aura.calmingDisabled;
        }
        @Override public int hashCode() { return Objects.hash(type, damageSource, damageHasEntity, damageStrength, potion, modifier, calmingDisabled); }
    }
}
