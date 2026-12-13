package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.regex.Pattern;

/** The data for one 26.3 trait ability instance, independent of Minecraft registries. */
public final class BeeAbilityDefinition {
    public enum Type {
        TELEPORT("teleport", "ender_pearl"),
        SLIMY("slimy", "slime_ball"),
        FLAMMABLE("flammable", "blaze_powder"),
        ANGRY("angry", "iron_axe"),
        SCULK("sculk", "sculk_catalyst"),
        SPIDER("spider", "cobweb"),
        CLINGY("clingy", "lead"),
        COURIER("courier", "chest");

        private final ResourceLocation id;
        private final ResourceLocation defaultDisplayItem;

        Type(String path, String defaultDisplayItem) {
            this.id = new ResourceLocation("resourcefulbees", path);
            this.defaultDisplayItem = new ResourceLocation("minecraft", defaultDisplayItem);
        }

        public ResourceLocation id() { return id; }
    }

    private static final Pattern ITEM_OR_TYPE_ID = Pattern.compile("(?:[a-z0-9_.-]*:)?[a-z0-9_./-]+");
    private static final Map<ResourceLocation, BeeAbilityDefinition> BUILTINS = createBuiltins();

    private final ResourceLocation id;
    private final Type type;
    private final ResourceLocation displayItem;
    private final Map<String, Number> parameters;

    private BeeAbilityDefinition(ResourceLocation id, Type type, JsonObject raw) {
        this.id = id;
        this.type = type;
        JsonElement item = optionalField(raw, "displayItem");
        this.displayItem = item == null ? type.defaultDisplayItem : readId(item, "displayItem");
        this.parameters = readParameters(type, raw);
        if (type == Type.CLINGY) {
            if (stopDistance() >= startDistance()) {
                throw new IllegalArgumentException("stopDistance must be less than startDistance");
            }
            if (startDistance() > followRange()) {
                throw new IllegalArgumentException("startDistance must be less than or equal to followRange");
            }
        }
    }

    /**
     * Decode an instance with the caller's ID, which need not match the type ID.
     * @throws IllegalArgumentException if the JSON has an unknown type or invalid fields for that type
     */
    public static BeeAbilityDefinition decode(ResourceLocation id, JsonObject raw) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(raw, "raw");
        try {
            ResourceLocation typeId = readId(raw.get("type"), "type");
            BeeAbilityDefinition builtin = BUILTINS.get(typeId);
            if (builtin == null) {
                throw new IllegalArgumentException("Unknown trait ability type: " + typeId);
            }
            return new BeeAbilityDefinition(id, builtin.type, raw);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Invalid bee ability " + id + ": " + exception.getMessage(), exception);
        }
    }

    /** The eight upstream built-in instances, keyed by their instance IDs. */
    public static Map<ResourceLocation, BeeAbilityDefinition> builtins() { return BUILTINS; }

    public ResourceLocation id() { return id; }
    public Type type() { return type; }

    /** The original item ID; the caller resolves it and handles any 1.12.2/FFD aliases. */
    public ResourceLocation displayItem() { return displayItem; }

    /** Immutable numeric parameters for this type, keyed by their JSON names, with defaults applied. */
    public Map<String, Number> parameters() { return parameters; }

    // Named accessors throw IllegalStateException if the type does not define the field.
    public int cooldown() { return parameter("cooldown").intValue(); }
    public double range() { return parameter("range").doubleValue(); }
    public int particleCount() { return parameter("particleCount").intValue(); }
    public float particleSpread() { return parameter("particleSpread").floatValue(); }
    public float soundVolume() { return parameter("soundVolume").floatValue(); }
    public int duration() { return parameter("duration").intValue(); }
    public double targetRange() { return parameter("targetRange").doubleValue(); }
    public int angerDuration() { return parameter("angerDuration").intValue(); }
    public double followRange() { return parameter("followRange").doubleValue(); }
    public double speedModifier() { return parameter("speedModifier").doubleValue(); }
    public double stopDistance() { return parameter("stopDistance").doubleValue(); }
    public double startDistance() { return parameter("startDistance").doubleValue(); }
    public int itemTransferLimit() { return parameter("itemTransferLimit").intValue(); }
    public int fluidTransferLimit() { return parameter("fluidTransferLimit").intValue(); }
    public int energyTransferLimit() { return parameter("energyTransferLimit").intValue(); }

    private Number parameter(String field) {
        Number value = parameters.get(field);
        if (value == null) {
            throw new IllegalStateException(type.id() + " does not define '" + field + "'");
        }
        return value;
    }

    private static Map<ResourceLocation, BeeAbilityDefinition> createBuiltins() {
        Map<ResourceLocation, BeeAbilityDefinition> result = new LinkedHashMap<>();
        JsonObject defaults = new JsonObject();
        for (Type type : Type.values()) {
            result.put(type.id(), new BeeAbilityDefinition(type.id(), type, defaults));
        }
        return Collections.unmodifiableMap(result);
    }

    private static Map<String, Number> readParameters(Type type, JsonObject raw) {
        Map<String, Number> values = new LinkedHashMap<>();
        switch (type) {
            case TELEPORT:
                values.put("cooldown", readNumber(raw, "cooldown", 1, 72000, 150, Number::intValue));
                values.put("range", readNumber(raw, "range", 1.0D, 64.0D, 8.0D, Number::doubleValue));
                break;
            case SLIMY:
                values.put("particleCount", readNumber(raw, "particleCount", 0, 256, 8, Number::intValue));
                values.put("particleSpread", readNumber(raw, "particleSpread", 0.0F, 16.0F, 0.5F, Number::floatValue));
                values.put("soundVolume", readNumber(raw, "soundVolume", 0.0F, 4.0F, 0.4F, Number::floatValue));
                break;
            case FLAMMABLE:
                values.put("cooldown", readNumber(raw, "cooldown", 1, 72000, 150, Number::intValue));
                values.put("duration", readNumber(raw, "duration", 1, 3600, 3, Number::intValue));
                break;
            case ANGRY:
                values.put("targetRange", readNumber(raw, "targetRange", 0.0D, 256.0D, 20.0D, Number::doubleValue));
                values.put("angerDuration", readNumber(raw, "angerDuration", 1, 72000, 1000, Number::intValue));
                break;
            case CLINGY:
                values.put("followRange", readNumber(raw, "followRange", 1.0D, 64.0D, 12.0D, Number::doubleValue));
                values.put("speedModifier", readNumber(raw, "speedModifier", 0.1D, 4.0D, 1.0D, Number::doubleValue));
                values.put("stopDistance", readNumber(raw, "stopDistance", 0.5D, 16.0D, 2.0D, Number::doubleValue));
                values.put("startDistance", readNumber(raw, "startDistance", 0.5D, 32.0D, 3.0D, Number::doubleValue));
                break;
            case COURIER:
                values.put("itemTransferLimit", readNumber(raw, "itemTransferLimit", 1, 64, 16, Number::intValue));
                values.put("fluidTransferLimit", readNumber(raw, "fluidTransferLimit", 1, 1_000_000, 1000, Number::intValue));
                values.put("energyTransferLimit", readNumber(raw, "energyTransferLimit", 1, 1_000_000, 1000, Number::intValue));
                break;
            case SCULK:
            case SPIDER:
                break;
        }
        return Collections.unmodifiableMap(values);
    }

    // JsonOps' MapLike treats a JSON null like an absent key. A malformed value is not absent.
    private static JsonElement optionalField(JsonObject raw, String field) {
        JsonElement value = raw.get(field);
        return value == null || value.isJsonNull() ? null : value;
    }

    private static ResourceLocation readId(JsonElement value, String field) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected '" + field + "' to be an ID string");
        }
        String text = value.getAsString();
        // 1.12's ResourceLocation lowercases input rather than validating modern ID characters.
        if (!ITEM_OR_TYPE_ID.matcher(text).matches()) {
            throw new IllegalArgumentException("Invalid resource ID for '" + field + "': " + text);
        }
        return BeeSelector.parseId(text);
    }

    private static <N extends Number & Comparable<N>> N readNumber(JsonObject raw, String field,
            N min, N max, N fallback, Function<Number, N> narrow) {
        JsonElement element = optionalField(raw, field);
        if (element == null) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected '" + field + "' to be a JSON number");
        }
        N value;
        try {
            // Codec.INT uses Number.intValue(), not an exact integer parse. FLOAT/DOUBLE also narrow first.
            value = narrow.apply(element.getAsNumber());
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("Invalid number for '" + field + "': " + element, exception);
        }
        // Codec.checkRange compares the boxed values (notably, -0.0 is below +0.0).
        if (value.compareTo(min) < 0 || value.compareTo(max) > 0) {
            throw new IllegalArgumentException("'" + field + "' value " + value + " outside of range [" + min + ", " + max + "]");
        }
        return value;
    }
}
