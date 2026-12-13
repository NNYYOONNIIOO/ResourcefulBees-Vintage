package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.data.LegacyJarColor;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/** A 26.3 item/count/component declaration, bound to Forge registries only when used. */
public final class LegacyStackTemplate {
    private static final Logger LOGGER = LogManager.getLogger(LegacyStackTemplate.class);
    private static final ResourceLocation JAR = PortContent.id("bee_jar");
    private static final String JAR_BEE = "resourcefulbees:jar_bee";
    private static final Pattern ID = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");

    private final ResourceLocation itemId;
    private final int count;
    @Nullable private final JsonObject components;

    private LegacyStackTemplate(ResourceLocation itemId, int count, @Nullable JsonObject components) {
        this.itemId = itemId;
        this.count = count;
        this.components = components;
    }

    public static LegacyStackTemplate read(JsonElement element) {
        JsonObject value = element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
        ResourceLocation itemId = id(value == null ? element : value.get("id"), "template item ID");
        JsonElement size = value == null ? null : value.get("count");
        // The pinned ExtraCodecs.intRange first decodes Codec.INT via Number.intValue().
        int count = size == null || size.isJsonNull() ? 1 : numeric(size, "count").getAsInt();
        if (count < 1 || count > 99) throw new IllegalArgumentException("Template count outside [1, 99]: " + count);
        JsonElement patch = value == null ? null : value.get("components");
        JsonObject components = patch == null || patch.isJsonNull() ? null : copy(object(value, "components"));
        return new LegacyStackTemplate(itemId, count, components);
    }

    /** Startup outputs must not silently fall back past an unsupported, even unused, component patch. */
    public static LegacyStackTemplate readOutput(JsonElement element) {
        LegacyStackTemplate template = read(element);
        template.checkOutputComponents();
        return template;
    }

    private void checkOutputComponents() {
        if (components == null) return;
        Set<ResourceLocation> seen = new HashSet<>();
        for (Map.Entry<String, JsonElement> entry : components.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("!")) throw new IllegalArgumentException("Unsupported item component removal " + key);
            ResourceLocation component = id(new JsonPrimitive(key), "item component ID");
            if (!seen.add(component)) throw new IllegalArgumentException("Duplicate item component " + component);
            JsonElement value = entry.getValue();
            try {
                // Check the shared projection's input domain here, without resolving the output item.
                // Item-specific wear and typed occupant binding still use the actual registered stack.
                switch (component.toString()) {
                    case "minecraft:damage":
                    case "minecraft:repair_cost":
                        if (numeric(value, key).getAsInt() < 0) throw new IllegalArgumentException("Expected a non-negative integer");
                        break;
                    case "minecraft:unbreakable":
                        object(components, key);
                        break;
                    case BreederItemComponents.CUSTOM_DATA:
                        LegacyCompoundData.read(value, null);
                        break;
                    case JAR_BEE:
                        if (!itemId.equals(JAR)) throw new IllegalArgumentException("Expected the bee jar item");
                        JsonObject bee = object(components, key);
                        id(bee.get("entity_type"), "jar entity_type");
                        numeric(bee.get("insertion_game_time"), "insertion_game_time");
                        if (!bee.has("display_name") || bee.get("display_name").isJsonNull()) {
                            throw new IllegalArgumentException("Missing jar display_name");
                        }
                        LegacyJarColor.decodeRequired(bee.get("color"));
                        break;
                    default:
                        throw new IllegalArgumentException("Unsupported item component");
                }
            } catch (NBTException | IllegalArgumentException invalid) {
                throw new IllegalArgumentException("Invalid item component " + component + " for " + itemId
                        + ": " + invalid.getMessage(), invalid);
            }
        }
    }

    public ResourceLocation itemId() { return itemId; }
    public int count() { return count; }

    /** Programmatic count replacement, like 26.3 withCount; retains the same private patch. */
    public LegacyStackTemplate withCount(int count) {
        if (count <= 0) throw new IllegalArgumentException("Empty template count " + count);
        return this.count == count ? this : new LegacyStackTemplate(itemId, count, components);
    }

    public JsonObject toJson() {
        JsonObject result = new JsonObject();
        result.addProperty("id", itemId.toString());
        if (count != 1) result.addProperty("count", count);
        if (components != null) result.add("components", copy(components));
        return result;
    }

    private static JsonObject copy(JsonObject value) {
        // Forge's bundled Gson does not expose JsonElement.deepCopy().
        return new JsonParser().parse(value.toString()).getAsJsonObject();
    }

    /**
     * Applies supported vanilla components to a fresh output resolved by another recipe type.
     * Typed payloads such as a bee jar occupant require their owning template loader instead.
     */
    public static void projectItemComponents(ItemStack stack, JsonObject components) {
        BreederItemComponents.apply(stack, components, null);
    }

    /** Creates a fresh variation output, preferring the caller's comb/compat item resolver. */
    public ItemStack createOutput(Function<ResourceLocation, ItemStack> lookup) {
        ItemStack base = lookup.apply(itemId);
        if (base.isEmpty()) base = LegacyItemIds.resolveItem(itemId);
        if (base.isEmpty()) {
            if (components != null && !components.entrySet().isEmpty()) {
                throw new IllegalArgumentException("Unresolved item " + itemId + " for component-bearing output");
            }
            return ItemStack.EMPTY;
        }
        ItemStack stack = base.copy();
        if (components != null && components.has(JAR_BEE)) {
            if (!itemId.equals(JAR) || !(stack.getItem() instanceof ItemBeeJar)) {
                throw new IllegalArgumentException("Unsupported " + JAR_BEE + " item component for " + itemId);
            }
            NBTTagCompound tags = filledJar((ItemBeeJar) stack.getItem(), object(components, JAR_BEE)).getTagCompound();
            // Replace the occupant tag wholesale: a type-only jar must not inherit a captured bee.
            if (tags != null) for (String key : tags.getKeySet()) stack.setTagInfo(key, tags.getTag(key));
        }
        applyOutputPatch(stack);
        // 26.3 decodes up to 99, but create() rejects stacks over the item's real limit.
        if (count > stack.getMaxStackSize()) {
            LOGGER.warn("Cannot create variation output {} with count {} (1.12 item limit {})", itemId, count, stack.getMaxStackSize());
            return ItemStack.EMPTY;
        }
        return stack;
    }

    /** For bee definitions: a missing registry entry has no 1.12 return stack. */
    public ItemStack create() {
        try {
            return bind(false);
        } catch (MissingBee ignored) {
            return ItemStack.EMPTY;
        }
    }

    /** Explicit machine recipes still diagnose unbound items instead of accepting an empty output. */
    ItemStack requireStack() { return bind(true); }

    private ItemStack bind(boolean required) {
        ItemStack stack;
        if (components != null && components.has(JAR_BEE)) {
            if (!itemId.equals(JAR)) throw new IllegalArgumentException("Unsupported " + JAR_BEE + " item component for " + itemId);
            ItemBeeJar jar = BeeContainers.jar();
            if (jar == null) {
                if (required) throw new IllegalArgumentException("Unresolved item " + itemId);
                return ItemStack.EMPTY;
            }
            stack = filledJar(jar, object(components, JAR_BEE));
        } else {
            stack = required ? LegacyItemIds.requireItem(itemId) : LegacyItemIds.resolveItem(itemId);
        }
        if (stack.isEmpty()) return ItemStack.EMPTY;
        applyOutputPatch(stack);
        return stack;
    }

    private void applyOutputPatch(ItemStack stack) {
        stack.setCount(count);
        BreederItemComponents.apply(stack, components, JAR_BEE);
    }

    private static ItemStack filledJar(ItemBeeJar jar, JsonObject bee) {
        ResourceLocation declared = id(bee.get("entity_type"), "jar entity_type");
        ResourceLocation species = RecipeEntityTags.legacyId(declared);
        if (!ForgeRegistries.ENTITIES.containsKey(species)) throw new MissingBee(declared);
        JsonElement entityData = bee.get("entity_data");
        NBTTagCompound snapshot = entityData == null || entityData.isJsonNull() ? null : BreederJarEntityData.project(entityData);
        // Mojang's Codec.LONG decodes the JSON number through Number.longValue().
        long time = numeric(bee.get("insertion_game_time"), "insertion_game_time").getAsLong();
        ITextComponent name = jarName(bee.get("display_name"), declared, species);
        return jar.filledJar(species, name, LegacyJarColor.decodeRequired(bee.get("color")), time, snapshot);
    }

    static ITextComponent jarName(JsonElement value, ResourceLocation declared, ResourceLocation species) {
        if (value == null || value.isJsonNull()) throw new IllegalArgumentException("Missing jar display_name");
        String modern = PortContent.translationPath(declared), legacy = "entity." + PortContent.translationPath(species) + ".name";
        try {
            ITextComponent result = ITextComponent.Serializer.jsonToComponent(translateJarName(value, modern, legacy).toString());
            if (result != null) return result;
        } catch (JsonParseException invalid) {
            throw new IllegalArgumentException("Invalid jar display_name", invalid);
        }
        throw new IllegalArgumentException("Empty jar display_name component list");
    }

    private static JsonElement translateJarName(JsonElement value, String declared, String legacy) {
        if (value.isJsonArray()) return jarNameParts(value, declared, legacy, false);
        if (!value.isJsonObject()) return new JsonPrimitive(text(value, "jar display_name"));
        JsonObject component = new JsonObject();
        value.getAsJsonObject().entrySet().forEach(entry -> {
            String key = entry.getKey();
            JsonElement arg = entry.getValue();
            if ("translate".equals(key)) {
                String translation = text(arg, "jar display_name.translate");
                if (translation.equals("entity." + declared) || translation.equals("entity_type." + declared)) {
                    arg = new JsonPrimitive(legacy);
                }
            } else if ("text".equals(key)) {
                text(arg, "jar display_name.text");
            } else if ("extra".equals(key) || "with".equals(key)) {
                arg = jarNameParts(arg, declared, legacy, "with".equals(key));
            }
            component.add(key, arg);
        });
        return component;
    }

    private static JsonArray jarNameParts(JsonElement value, String declared, String legacy, boolean arguments) {
        if (!value.isJsonArray() || (!arguments && value.getAsJsonArray().size() == 0)) {
            throw new IllegalArgumentException("Expected a " + (arguments ? "list" : "non-empty list") + " in jar display_name");
        }
        JsonArray parts = new JsonArray();
        for (JsonElement part : value.getAsJsonArray()) {
            // The 26.3 translation codec permits primitive arguments, unlike standalone components.
            parts.add(arguments && part.isJsonPrimitive() ? part : translateJarName(part, declared, legacy));
        }
        return parts;
    }

    static ResourceLocation id(JsonElement element, String field) {
        String id = text(element, field);
        if (!ID.matcher(id).matches()) throw new IllegalArgumentException("Invalid " + field + ": " + id);
        int colon = id.indexOf(':');
        // The old string constructor treats one-letter namespaces as minecraft.
        return colon < 0 ? new ResourceLocation("minecraft", id)
                : new ResourceLocation(id.substring(0, colon), id.substring(colon + 1));
    }

    static JsonObject object(JsonObject data, String field) {
        JsonElement element = data.get(field);
        if (element == null || !element.isJsonObject()) throw new IllegalArgumentException("Expected an object for " + field);
        return element.getAsJsonObject();
    }

    static String text(JsonElement element, String field) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a string for " + field);
        }
        return element.getAsString();
    }

    static JsonPrimitive numeric(JsonElement element, String field) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException("Expected a number for " + field);
        }
        return element.getAsJsonPrimitive();
    }

    static int exactInt(JsonElement element, String field) {
        try {
            return numeric(element, field).getAsBigDecimal().intValueExact();
        } catch (ArithmeticException | NumberFormatException invalid) {
            throw new IllegalArgumentException("Expected a 32-bit integer for " + field, invalid);
        }
    }

    static final class MissingBee extends IllegalArgumentException {
        MissingBee(ResourceLocation species) { super("Bee is not registered: " + species); }
    }
}
