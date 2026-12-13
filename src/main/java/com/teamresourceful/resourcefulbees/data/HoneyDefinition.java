package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.item.EnumRarity;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The three independent 26.3 honey sections; fluid effects are fuel costs for the Ender Beecon. */
public final class HoneyDefinition {
    // 26.3 Identifier validates rather than lowercasing (unlike 1.12 ResourceLocation).
    private static final Pattern IDENTIFIER = Pattern.compile("(?:[a-z0-9_.-]*:)?[a-z0-9_./-]*");
    private static final EnumRarity[] BOTTLE_RARITIES = {EnumRarity.COMMON, EnumRarity.UNCOMMON, EnumRarity.RARE, EnumRarity.EPIC};
    private final ResourceLocation id;
    public final Bottle bottle;
    @Nullable public final Solid solid;
    @Nullable public final Liquid liquid;

    private HoneyDefinition(ResourceLocation id, JsonObject raw) {
        this.id = id;
        Bottle bottled = null;
        Solid block = null;
        Liquid fluid = null;
        String stoppedAt = null;
        // DispatchMapCodec keeps the decoded prefix after a section (or its key) has no partial value.
        for (Map.Entry<String, JsonElement> entry : raw.entrySet()) {
            String key = entry.getKey();
            JsonObject data = object(entry.getValue());
            if (data == null || !IDENTIFIER.matcher(key).matches()) {
                stoppedAt = key;
                break;
            }
            switch (key) {
                case "resourcefulbees:bottle/v1": bottled = new Bottle(data); break;
                case "resourcefulbees:block/v1": block = new Solid(data); break;
                case "resourcefulbees:fluid/v1": fluid = new Liquid(data); break;
                default: break; // Unknown object sections have no legacy data to project.
            }
        }
        if (bottled == null) throw new IllegalArgumentException("Missing or invalid resourcefulbees:bottle/v1 object"
                + (stoppedAt == null ? "" : " (honey decoding stopped at " + stoppedAt + ")"));
        bottle = bottled;
        solid = block;
        liquid = fluid;
    }

    public static HoneyDefinition load(BundledDefaults defaults, ResourceLocation id) {
        JsonObject raw = defaults.definition(BundledDefaults.Kind.HONEY, id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown honey " + id));
        try { return new HoneyDefinition(id, raw); }
        catch (RuntimeException invalid) { throw new IllegalArgumentException("Invalid honey " + id, invalid); }
    }

    public ResourceLocation id() { return id; }

    // The book shows default properties for absent forms; registration still uses the nullable sections.
    public Solid displayedSolid() { return solid == null ? Solid.DEFAULT : solid; }
    public Liquid displayedLiquid() { return liquid == null ? Liquid.DEFAULT : liquid; }

    private static boolean missing(@Nullable JsonElement value) { return value == null || value.isJsonNull(); }
    @Nullable private static JsonObject object(@Nullable JsonElement value) {
        return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
    }
    private static JsonObject section(JsonObject owner, String key) {
        JsonObject value = object(owner.get(key));
        return value == null ? new JsonObject() : value;
    }
    @Nullable private static Number number(@Nullable JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber() ? value.getAsNumber() : null;
    }
    private static Number number(JsonObject owner, String key, Number fallback) {
        Number value = number(owner.get(key));
        return value == null ? fallback : value;
    }
    private static Number effectNumber(JsonObject owner, String key, Number fallback) {
        JsonElement raw = owner.get(key);
        if (missing(raw)) return fallback;
        Number value = number(raw);
        if (value == null) throw new IllegalArgumentException("Expected numeric bottle effect " + key);
        return value;
    }
    private static boolean flag(JsonObject owner, String key, boolean fallback) {
        JsonElement raw = owner.get(key);
        return raw != null && raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isBoolean() ? raw.getAsBoolean() : fallback;
    }
    @Nullable private static ResourceLocation identifier(@Nullable JsonElement raw) {
        if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) return null;
        String value = raw.getAsString();
        return IDENTIFIER.matcher(value).matches() ? BeeSelector.parseId(value) : null;
    }
    private static ResourceLocation texture(@Nullable JsonObject rendering, String key, String fallback) {
        ResourceLocation value = rendering == null ? null : identifier(rendering.get(key));
        return value == null ? new ResourceLocation("resourcefulbees", fallback) : value;
    }
    private static LegacyColor optionalColor(JsonObject owner) {
        try { return LegacyColor.decode(owner.get("color")); }
        catch (IllegalArgumentException invalid) { return LegacyColor.WHITE; }
    }
    @Nullable private static LegacyColor renderingColor(@Nullable JsonObject rendering) {
        JsonElement color = rendering == null ? null : rendering.get("color");
        if (missing(color)) return null; // Unlike bottle and solid color, the rendering codec requires this field.
        try { return LegacyColor.decode(color); }
        catch (IllegalArgumentException invalid) { return null; }
    }
    private static EnumRarity bottleRarity(@Nullable JsonElement raw) {
        Number number = number(raw);
        if (number != null) {
            int ordinal = number.intValue();
            if (ordinal >= 0 && ordinal < BOTTLE_RARITIES.length) return BOTTLE_RARITIES[ordinal];
        } else if (raw != null && raw.isJsonPrimitive() && raw.getAsJsonPrimitive().isString()) {
            String name = raw.getAsString().toUpperCase(Locale.ROOT);
            for (EnumRarity rarity : BOTTLE_RARITIES) if (rarity.name().equals(name)) return rarity;
        }
        return EnumRarity.COMMON;
    }

    public static final class Bottle {
        public final LegacyColor tint;
        public final int hunger;
        public final float saturation, consumeSeconds;
        public final int consumeTicks;
        public final boolean alwaysEdible;
        public final EnumRarity rarity;
        public final List<Effect> effects;

        private Bottle(JsonObject data) {
            tint = optionalColor(data);
            rarity = bottleRarity(data.get("rarity"));
            JsonObject food = section(data, "food");
            hunger = number(food, "hunger", 1).intValue();
            saturation = number(food, "saturation", 1F).floatValue();
            consumeSeconds = number(food, "consumeSeconds", 2F).floatValue();
            consumeTicks = (int) (20F * consumeSeconds);
            alwaysEdible = flag(food, "canAlwaysEat", false);
            effects = effects(food.get("effects"));
        }

        private static List<Effect> effects(@Nullable JsonElement raw) {
            if (raw == null || !raw.isJsonArray()) return Collections.emptyList();
            List<Effect> effects = new ArrayList<>();
            for (JsonElement value : raw.getAsJsonArray()) {
                JsonObject data = object(value);
                if (data == null) return Collections.emptyList();
                // listOf().fieldOf("effects").orElse(empty) discards even a partially decoded list.
                try { effects.add(new Effect(data)); }
                catch (IllegalArgumentException invalid) { return Collections.emptyList(); }
            }
            return Collections.unmodifiableList(effects);
        }
    }

    public static final class Effect {
        public final ResourceLocation id;
        public final int duration;
        public final int strength;
        public final float chance;

        private Effect(JsonObject data) {
            ResourceLocation effect = identifier(data.get("effect"));
            if (effect == null) throw new IllegalArgumentException("Expected bottle effect identifier");
            id = effect; // Identifier -> LazyHolder upstream: existence is not checked at decode time.
            duration = effectNumber(data, "duration", 300).intValue();
            strength = effectNumber(data, "strength", 0).intValue();
            chance = effectNumber(data, "chance", 1F).floatValue();
        }
    }

    public static final class Solid {
        private static final Solid DEFAULT = new Solid(new JsonObject());
        public final LegacyColor tint;
        public final float speed;
        public final float jump;

        private Solid(JsonObject data) {
            tint = optionalColor(data);
            speed = number(data, "speedFactor", 0.4F).floatValue();
            jump = number(data, "jumpFactor", 0.5F).floatValue();
        }
    }

    /** A versioned fluid effect; the decoded float is part of its identity, not just its cost. */
    public static final class BeeconCost {
        public final ResourceLocation effect;
        public final float drainAmount;

        private BeeconCost(ResourceLocation effect, float drainAmount) {
            this.effect = effect;
            this.drainAmount = drainAmount;
        }

        @Override public boolean equals(Object obj) {
            if (!(obj instanceof BeeconCost)) return false;
            BeeconCost other = (BeeconCost) obj;
            return effect.equals(other.effect) && Float.compare(drainAmount, other.drainAmount) == 0;
        }

        @Override public int hashCode() { return 31 * effect.hashCode() + Float.floatToIntBits(drainAmount); }
    }

    public static final class Liquid {
        private static final Liquid DEFAULT = new Liquid(new JsonObject());
        public final LegacyColor tint;
        public final ResourceLocation stillTexture;
        public final ResourceLocation flowTexture;
        public final ResourceLocation screenOverlay;
        public final int density, viscosity, temperature, light;
        // Raw display attributes; the 26.3 fluid type applies its own fixed physics constants.
        public final double motionScale;
        public final float fallDistanceModifier;
        public final boolean canCreateSources, canSwim, canDrown, canPush, canExtinguish, supportsBoating, canHydrate;
        public final Set<BeeconCost> beeconCosts;

        private Liquid(JsonObject data) {
            JsonObject rendering = object(data.get("rendering"));
            LegacyColor color = renderingColor(rendering);
            if (color == null) rendering = null;
            tint = color == null ? LegacyColor.WHITE : color;
            stillTexture = texture(rendering, "still", "block/honey/custom_honey_still");
            flowTexture = texture(rendering, "flowing", "block/honey/custom_honey_flow");
            // A screen overlay is a raw resource ID, not an atlas sprite ID.
            screenOverlay = texture(rendering, "overlay", "textures/block/honey/custom_honey_underwater.png");
            JsonObject attrs = section(data, "attributes");
            density = number(attrs, "density", 1000).intValue();
            viscosity = number(attrs, "viscosity", 1000).intValue();
            temperature = number(attrs, "temperature", 300).intValue();
            int lightLevel = number(attrs, "lightLevel", 1).intValue();
            light = lightLevel >= 0 && lightLevel <= 15 ? lightLevel : 1;
            motionScale = number(attrs, "motionScale", 0.014).doubleValue();
            fallDistanceModifier = number(attrs, "fallDistanceModifier", 0.5F).floatValue();
            canCreateSources = flag(attrs, "canConvertToSource", false);
            canSwim = flag(attrs, "canSwimIn", true);
            canDrown = flag(attrs, "canDrownIn", true);
            canPush = flag(attrs, "canPushEntities", true);
            canExtinguish = flag(attrs, "canExtinguish", false);
            supportsBoating = flag(attrs, "supportsBoating", false);
            canHydrate = flag(attrs, "canHydrate", false);
            beeconCosts = beeconCosts(data.get("effects"));
        }

        private static Set<BeeconCost> beeconCosts(@Nullable JsonElement raw) {
            if (raw == null || !raw.isJsonArray()) return Collections.emptySet();
            Set<BeeconCost> effects = new LinkedHashSet<>();
            for (JsonElement value : raw.getAsJsonArray()) {
                JsonObject data = object(value);
                if (data == null) continue;
                ResourceLocation effect = identifier(data.get("effect"));
                Number drain = number(data.get("drainAmount"));
                // Unlike food.effects, the fluid codec preserves the good part of a bad list.
                // Forge resolves IDs at consumption, after mods have registered their potions.
                if (effect != null && drain != null) effects.add(new BeeconCost(effect, drain.floatValue()));
            }
            return Collections.unmodifiableSet(effects);
        }
    }
}
