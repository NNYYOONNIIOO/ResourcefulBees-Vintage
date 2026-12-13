package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLLog;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

/** Typed views of the upstream v1 bee sections used by the legacy registry. */
public final class BeeDefinition {
    private static final String MISSING_TEXTURE = "missing_texture";
    private static final Pattern RESOURCE_NAMESPACE = Pattern.compile("[a-z0-9_.-]*");
    private static final Pattern RESOURCE_PATH = Pattern.compile("[a-z0-9/._-]*");

    private final ResourceLocation id;
    private final BeeCombat combat;
    private final BeeTraits traits;
    private final BeeSelector flowers;
    private final BeeSelector entityFlowers;
    private final ResourceLocation honeycomb;
    private final int hiveTime;
    private final ResourceLocation mutation;
    private final int mutationLimit;
    private final BeeSelector feedItems;
    private final LegacyStackTemplate feedReturnItem;
    private final AtomicBoolean warnedInvalidFeedReturn = new AtomicBoolean();
    private final int feedAmount;
    private final int breedDelay;
    private final int childGrowthDelay;
    private final List<Family> families;
    private final ResourceLocation model;
    private final ResourceLocation animation;
    private final String authoredTexture;
    private final List<Layer> layers;
    private final LegacyColor eggColor;
    private final LegacyColor jarColor;
    private final float sizeModifier;

    private BeeDefinition(BundledDefaults defaults, ResourceLocation id, JsonObject raw) {
        this.id = id;
        combat = new BeeCombat(section(raw, "combat"));
        traits = new BeeTraits(defaults, section(raw, "trait"));
        JsonObject core = raw.getAsJsonObject("resourcefulbees:core/v1");
        // CoreData.DEFAULT has no block flowers; only a present section gets the codec's poppy default.
        String defaultFlower = core == null ? null : "minecraft:poppy";
        if (core == null) core = new JsonObject();
        flowers = BeeSelector.read(core.get("flower"), defaultFlower);
        entityFlowers = BeeSelector.read(core.get("entityFlower"), null);
        String variation = string(core, "honeycombVariation", "");
        honeycomb = variation.isEmpty() ? null : BeeSelector.parseId(variation);
        hiveTime = integer(core, "maxTimeInHive", 2400);

        JsonObject mutationData = section(raw, "mutation");
        mutation = mutationData.entrySet().isEmpty() ? null : BeeSelector.parseId(mutationData.get("mutation").getAsString());
        mutationLimit = mutation == null ? 0 : integer(mutationData, "count", 10);
        if (mutation != null && mutationLimit <= 0) throw new IllegalArgumentException("Non-positive mutation count");

        // An absent section uses BreedData.DEFAULT, not the codec's defaults for an empty object.
        JsonObject breeding = raw.getAsJsonObject("resourcefulbees:breeding/v1");
        feedItems = BeeSelector.read(breeding == null ? null : breeding.get("feedItems"), "minecraft:poppy");
        if (breeding == null) {
            feedReturnItem = null;
            feedAmount = 0;
            breedDelay = 0;
            childGrowthDelay = 0;
            this.families = Collections.emptyList();
        } else {
            JsonElement returned = breeding.get("feedReturnItem");
            feedReturnItem = returned == null || returned.isJsonNull() ? null : LegacyStackTemplate.read(returned);
            feedAmount = integer(breeding, "feedAmount", 1);
            breedDelay = integer(breeding, "breedDelay", 6000);
            childGrowthDelay = integer(breeding, "childGrowthDelay", -24000);
            List<Family> families = new ArrayList<>();
            JsonElement declarations = breeding.get("families");
            if (declarations != null && !declarations.isJsonNull()) {
                for (JsonElement family : declarations.getAsJsonArray()) families.add(new Family(family.getAsJsonObject()));
            }
            this.families = Collections.unmodifiableList(families);
        }

        JsonObject rendering = section(raw, "rendering");
        model = renderId(rendering, "model", "resourcefulbees:base");
        animation = renderId(rendering, "animation", "resourcefulbees:bee");
        authoredTexture = renderString(rendering, "texture", null);
        if (authoredTexture != null && !RESOURCE_PATH.matcher(authoredTexture).matches()) {
            throw new IllegalArgumentException("Invalid base bee texture path: " + authoredTexture);
        }
        sizeModifier = renderSize(rendering.get("sizeModifier"));
        layers = readLayers(rendering.get("layers"));
        JsonElement rawColors = rendering.get("colors");
        JsonObject colors = rawColors == null || rawColors.isJsonNull() ? new JsonObject() : rawColors.getAsJsonObject();
        eggColor = LegacyColor.decode(colors.get("spawnEgg"));
        jarColor = LegacyColor.decode(colors.get("jarColor"));
        if (hiveTime < 600 || (breeding != null && feedAmount < 1) || breedDelay < 0 || childGrowthDelay > 0) {
            throw new IllegalArgumentException("Hive or breeding value outside upstream range");
        }
    }

    public static BeeDefinition load(BundledDefaults defaults, ResourceLocation id) {
        JsonObject raw = defaults.definition(BundledDefaults.Kind.BEE, id)
                .orElseThrow(() -> new IllegalArgumentException("Unknown bundled bee " + id));
        return decode(defaults, id, raw);
    }

    public static BeeDefinition decode(BundledDefaults defaults, ResourceLocation id, JsonObject raw) {
        try {
            return new BeeDefinition(defaults, id, raw);
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Cannot decode bee definition " + id + ": " + invalid.getMessage(), invalid);
        }
    }

    private static JsonObject section(JsonObject raw, String name) {
        String key = "resourcefulbees:" + name + "/v1";
        return raw.has(key) ? raw.getAsJsonObject(key) : new JsonObject();
    }

    private static List<Layer> readLayers(JsonElement raw) {
        // RenderData's orElse applies to the entire "layers" field, not to each entry or the rendering section.
        if (raw == null || !raw.isJsonArray()) return Collections.emptyList();
        JsonArray authored = raw.getAsJsonArray();
        List<Layer> layers = new ArrayList<>(authored.size());
        Set<DecodedLayer> seen = new HashSet<>();
        for (JsonElement layer : authored) {
            if (!layer.isJsonObject()) return Collections.emptyList();
            try {
                DecodedLayer decoded = new DecodedLayer(layer.getAsJsonObject());
                if (seen.add(decoded)) layers.add(decoded.layer);
            } catch (IllegalArgumentException invalid) {
                return Collections.emptyList();
            }
        }
        return Collections.unmodifiableList(layers);
    }

    private static String string(JsonObject raw, String name, String fallback) { return raw != null && raw.has(name) ? raw.get(name).getAsString() : fallback; }
    private static int integer(JsonObject raw, String name, int fallback) { return raw.has(name) ? raw.get(name).getAsInt() : fallback; }

    private static String renderString(JsonObject fields, String name, String fallback) {
        JsonElement value = fields.get(name);
        if (value == null || value.isJsonNull()) return fallback;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a string for bee rendering " + name);
        }
        return value.getAsString();
    }

    private static ResourceLocation renderId(JsonObject fields, String name, String fallback) {
        String value = renderString(fields, name, fallback);
        int colon = value.indexOf(':');
        if (!validIdentifier(value, colon)) {
            throw new IllegalArgumentException("Invalid bee rendering " + name + " identifier: " + value);
        }
        return BeeSelector.parseId(colon == 0 ? value.substring(1) : value);
    }

    private static boolean validIdentifier(String value, int colon) {
        return (colon < 0 || RESOURCE_NAMESPACE.matcher(value.substring(0, colon)).matches())
                && RESOURCE_PATH.matcher(value.substring(colon + 1)).matches();
    }

    private static float renderSize(JsonElement value) {
        if (value == null || value.isJsonNull()) return 1.0F;
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected a number for bee rendering sizeModifier");
        }
        float size = value.getAsFloat();
        if (!(size >= 0.5F && size <= 2.0F)) throw new IllegalArgumentException("Bee sizeModifier outside [0.5, 2.0]");
        return size;
    }

    public ResourceLocation id() { return id; }
    public BeeCombat combat() { return combat; }
    public BeeTraits traits() { return traits; }
    public BeeSelector flowers() { return flowers; }
    public BeeSelector entityFlowers() { return entityFlowers; }
    public boolean matchesFlower(ResourceLocation blockId) { return flowers.ids().contains(blockId); }
    public Optional<ResourceLocation> honeycomb() { return Optional.ofNullable(honeycomb); }
    public int hiveTime() { return hiveTime; }
    public Optional<ResourceLocation> mutation() { return Optional.ofNullable(mutation); }
    public int mutationLimit() { return mutationLimit; }
    public BeeSelector feedItems() { return feedItems; }
    public Optional<LegacyStackTemplate> feedReturnItem() { return Optional.ofNullable(feedReturnItem); }
    public ItemStack createFeedReturnStack() {
        if (feedReturnItem == null) return ItemStack.EMPTY;
        try {
            return feedReturnItem.create();
        } catch (IllegalArgumentException unsupported) {
            // A valid modern component may have no legacy projection. Do not crash feeding or the book.
            if (warnedInvalidFeedReturn.compareAndSet(false, true)) {
                FMLLog.log.warn("[Resourceful Bees] Cannot project feed return for {}: {}", id, unsupported.getMessage());
            }
            return ItemStack.EMPTY;
        }
    }
    public int feedAmount() { return feedAmount; }
    public int breedDelay() { return breedDelay; }
    public int childGrowthDelay() { return childGrowthDelay; }
    public List<Family> families() { return families; }
    public ResourceLocation model() { return model; }
    public ResourceLocation animation() { return animation; }
    public String texture() { return authoredTexture == null ? MISSING_TEXTURE : authoredTexture; }
    public boolean hasAuthoredTexture() { return authoredTexture != null; }
    public List<Layer> layers() { return layers; }
    public float sizeModifier() { return sizeModifier; }
    public int eggColor() { return eggColor.rgb(); }
    public LegacyColor jarColor() { return jarColor; }

    public static final class Family {
        private final ResourceLocation first;
        private final ResourceLocation second;
        private final double weight;
        private final double chance;

        private Family(JsonObject raw) {
            first = parent(raw, "parent1");
            second = parent(raw, "parent2");
            weight = optionalNumber(raw, "weight", 10.0D, Double.MAX_VALUE);
            chance = optionalNumber(raw, "chance", 1.0D, 1.0D);
        }

        private static ResourceLocation parent(JsonObject raw, String key) {
            JsonElement value = raw.get(key);
            if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Expected a breeding parent ID for " + key);
            }
            String id = value.getAsString();
            int colon = id.indexOf(':');
            // Identifier validates before the old ResourceLocation constructor can silently lowercase it.
            if (!validIdentifier(id, colon)) {
                throw new IllegalArgumentException("Invalid breeding parent ID for " + key + ": " + id);
            }
            return BeeSelector.parseId(id);
        }

        private static double optionalNumber(JsonObject raw, String key, double fallback, double max) {
            JsonElement value = raw.get(key);
            if (value == null || value.isJsonNull()) return fallback;
            if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                throw new IllegalArgumentException("Expected a number for breeding " + key);
            }
            double number = value.getAsDouble();
            // Codec.doubleRange uses Double's order, so -0.0 is below 0.0 and NaN is above max.
            if (Double.compare(number, 0.0D) < 0 || Double.compare(number, max) > 0) {
                throw new IllegalArgumentException("Invalid breeding " + key + ": " + number);
            }
            return number;
        }

        public ResourceLocation first() { return first; }
        public ResourceLocation second() { return second; }
        public double weight() { return weight; }
        public double chance() { return chance; }
    }

    // Keep the authored texture path alongside the runtime layer for 26.3 record equality.
    private static final class DecodedLayer {
        // A null path denotes LayerTexture.MISSING_TEXTURE (the same normal and angry identifier).
        // A path, even "missing_texture", yields the authored normal/"_angry" pair.
        private final String authoredTexture;
        private final Layer layer;

        private DecodedLayer(JsonObject raw) {
            authoredTexture = Layer.readString(raw.get("texture"), null);
            layer = new Layer(raw, authoredTexture == null ? MISSING_TEXTURE : authoredTexture, LegacyColor.decode(raw.get("color")));
        }

        @Override
        public boolean equals(Object obj) {
            if (!(obj instanceof DecodedLayer)) return false;
            DecodedLayer other = (DecodedLayer) obj;
            return Objects.equals(authoredTexture, other.authoredTexture)
                    && layer.color.equals(other.layer.color)
                    && layer.effect == other.layer.effect
                    && layer.pollen == other.layer.pollen
                    && Float.compare(layer.pulseFrequency, other.layer.pulseFrequency) == 0
                    && layer.bone.equals(other.layer.bone);
        }

        @Override
        public int hashCode() {
            return Objects.hash(authoredTexture, layer.color, layer.effect, layer.pollen, layer.pulseFrequency, layer.bone);
        }
    }

    public static final class Layer {
        public enum Effect { NONE, ENCHANTED, GLOW }

        private final String texture;
        private final LegacyColor color;
        private final Effect effect;
        private final boolean pollen;
        private final float pulseFrequency;
        private final String bone;

        private Layer(JsonObject raw, String texture, LegacyColor color) {
            if (!RESOURCE_PATH.matcher(texture).matches()) throw new IllegalArgumentException("Invalid bee layer texture");
            this.texture = texture;
            this.color = color;
            effect = readEffect(raw.get("layerEffect"));
            JsonPrimitive isPollen = optionalPrimitive(raw.get("isPollen"));
            if (isPollen != null && !isPollen.isBoolean()) throw new IllegalArgumentException("Invalid bee layer isPollen");
            pollen = isPollen != null && isPollen.getAsBoolean();
            pulseFrequency = readPulseFrequency(raw.get("pulseFrequency"));
            bone = readString(raw.get("bone"), "body");
        }

        private static JsonPrimitive optionalPrimitive(JsonElement raw) {
            if (raw == null || raw.isJsonNull()) return null;
            if (!raw.isJsonPrimitive()) throw new IllegalArgumentException("Invalid bee layer value");
            return raw.getAsJsonPrimitive();
        }

        private static String readString(JsonElement raw, String fallback) {
            JsonPrimitive value = optionalPrimitive(raw);
            if (value == null) return fallback;
            if (!value.isString()) throw new IllegalArgumentException("Expected a bee layer string");
            return value.getAsString();
        }

        private static float readPulseFrequency(JsonElement raw) {
            JsonPrimitive value = optionalPrimitive(raw);
            if (value == null) return 0.0F;
            if (!value.isNumber()) throw new IllegalArgumentException("Expected a bee layer pulse frequency number");
            float frequency = value.getAsFloat();
            if (!(frequency >= 5.0F && frequency <= 100.0F)) throw new IllegalArgumentException("Bee layer pulse frequency outside [5, 100]");
            return frequency;
        }

        private static Effect readEffect(JsonElement raw) {
            if (raw == null || raw.isJsonNull()) return Effect.NONE;
            if (raw.isJsonPrimitive()) {
                JsonPrimitive value = raw.getAsJsonPrimitive();
                if (value.isString()) return Effect.valueOf(value.getAsString().toUpperCase(Locale.ROOT));
                if (value.isNumber()) {
                    // The upstream EnumCodec uses Codec.INT, then the declared LayerEffect order.
                    switch (value.getAsInt()) {
                        case 0: return Effect.NONE;
                        case 1: return Effect.ENCHANTED;
                        case 2: return Effect.GLOW;
                        default: break;
                    }
                }
            }
            throw new IllegalArgumentException("Invalid bee layerEffect: " + raw);
        }

        public String texture() { return texture; }
        public LegacyColor color() { return color; }
        public Effect effect() { return effect; }
        public boolean pollen() { return pollen; }
        public float pulseFrequency() { return pulseFrequency; }
        public String bone() { return bone; }
    }
}
