package com.teamresourceful.resourcefulbees.centrifuge;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.breeder.LegacyStackTemplate;
import com.teamresourceful.resourcefulbees.solidification.MachineRecipeData;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** The bounded 26.3 component subset that can be carried by centrifuge item outputs in 1.12. */
final class CentrifugeOutputComponents {
    private static final String DAMAGE = "minecraft:damage";
    private static final String CUSTOM_DATA = "minecraft:custom_data";
    private static final String LORE = "minecraft:lore";
    // A name alone can take 12 KiB (modified UTF-8). Leave headroom under the 16 KiB display NBT cap.
    private static final int MAX_OUTPUT_NAME_LENGTH = 4096;
    private static final int MAX_CUSTOM_DATA_BYTES = 2048;
    private static final int MAX_CUSTOM_DATA_DEPTH = 32;
    private static final int MAX_LORE_LINES = 256; // 26.3 ItemLore codec limit
    private static final int MAX_LORE_BYTES = 1536;

    @Nullable private final String name;
    @Nullable private final NBTTagList lore;
    @Nullable private final NBTTagCompound customSnbt;
    private final LegacyStackTemplate vanilla;

    private CentrifugeOutputComponents(@Nullable String name, @Nullable NBTTagList lore,
                                       @Nullable NBTTagCompound customSnbt, LegacyStackTemplate vanilla) {
        this.name = name;
        this.lore = lore;
        this.customSnbt = customSnbt;
        this.vanilla = vanilla;
    }

    @Nullable static CentrifugeOutputComponents read(ResourceLocation item, JsonObject patch) {
        if (patch.entrySet().isEmpty()) return null;
        String name = null;
        NBTTagList lore = null;
        NBTTagCompound customSnbt = null;
        JsonObject vanilla = new JsonObject();
        Set<String> seen = new HashSet<>();
        for (Map.Entry<String, JsonElement> entry : patch.entrySet()) {
            String key = entry.getKey();
            if (key.startsWith("!")) throw new IllegalArgumentException("Unsupported item output component removal " + key);
            String id = MachineRecipeData.identifier(new JsonPrimitive(key), "item output component").toString();
            if (!seen.add(id)) throw new IllegalArgumentException("Duplicate item output component " + id);
            JsonElement value = entry.getValue();
            switch (id) {
                case "minecraft:custom_name":
                    name = literalText(value, "item output name", MAX_OUTPUT_NAME_LENGTH);
                    break;
                case LORE:
                    lore = readLore(value);
                    break;
                case DAMAGE:
                case "minecraft:repair_cost":
                    if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
                        throw new IllegalArgumentException("Expected a number for item output component " + id);
                    }
                    // The shared validator uses the donor's Number.intValue() and then checks the range.
                    vanilla.add(id, value);
                    break;
                case "minecraft:unbreakable":
                    MachineRecipeData.object(value, id);
                    // A 26.3 unit codec ignores members of an object.
                    vanilla.add(id, new JsonObject());
                    break;
                case CUSTOM_DATA:
                    if (value.isJsonObject()) {
                        checkDepth(value, 0);
                        vanilla.add(id, value);
                    } else if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                        try {
                            customSnbt = CentrifugeSnbt.readCompound(value.getAsString(), MAX_CUSTOM_DATA_DEPTH);
                        } catch (IllegalArgumentException invalid) {
                            throw new IllegalArgumentException("Invalid item output " + id + ": " + invalid.getMessage(), invalid);
                        }
                        checkNbtSize(customSnbt, id, MAX_CUSTOM_DATA_BYTES);
                    } else {
                        throw new IllegalArgumentException("Expected a JSON compound or an SNBT string for " + id);
                    }
                    break;
                default:
                    throw new IllegalArgumentException("No 1.12 mapping for item output component " + key);
            }
        }
        // Reuse the registry-independent validation and defensive copy, not the template's count or item lookup.
        JsonObject template = new JsonObject();
        template.addProperty("id", item.toString());
        template.add("components", vanilla);
        return new CentrifugeOutputComponents(name, lore, customSnbt, LegacyStackTemplate.readOutput(template));
    }

    void apply(ItemStack stack) {
        JsonObject patch = vanilla.toJson().getAsJsonObject("components");
        int wear = -1;
        if (patch.has(DAMAGE) && stack.getMaxDamage() > 0) {
            wear = patch.get(DAMAGE).getAsInt();
            // Do not destroy subtype metadata or collapse distinct donor values by clamping native wear.
            if (stack.getHasSubtypes() || wear > stack.getMaxDamage() || wear > Short.MAX_VALUE) {
                throw unmappedWear(stack, wear);
            }
        }
        // With no native wear field this keeps damage in the shared sidecar, including explicit zero.
        LegacyStackTemplate.projectItemComponents(stack, patch);
        if (wear >= 0 && stack.getItemDamage() != wear) throw unmappedWear(stack, wear);
        if (name != null) stack.setStackDisplayName(name);
        if (lore != null) stack.getOrCreateSubCompound("display").setTag("Lore", lore.copy());
        if (customSnbt != null) stack.setTagInfo(CUSTOM_DATA, customSnbt.copy());
        if (patch.has(CUSTOM_DATA)) checkNbtSize(stack.getSubCompound(CUSTOM_DATA), CUSTOM_DATA, MAX_CUSTOM_DATA_BYTES);
    }

    private static IllegalArgumentException unmappedWear(ItemStack stack, int wear) {
        return new IllegalArgumentException("No lossless 1.12 mapping for damage " + wear + " on " + stack.getItem().getRegistryName());
    }

    private static void checkDepth(JsonElement value, int depth) {
        if (depth > MAX_CUSTOM_DATA_DEPTH) throw new IllegalArgumentException("Too deeply nested item output " + CUSTOM_DATA);
        if (value.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : value.getAsJsonObject().entrySet()) checkDepth(entry.getValue(), depth + 1);
        } else if (value.isJsonArray()) {
            for (JsonElement element : value.getAsJsonArray()) checkDepth(element, depth + 1);
        }
    }

    private static void checkNbtSize(NBTTagCompound tag, String component, int limit) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            CompressedStreamTools.write(tag, new DataOutputStream(bytes));
        } catch (IOException invalid) {
            throw new IllegalArgumentException("Cannot encode item output " + component, invalid);
        }
        if (bytes.size() > limit) {
            throw new IllegalArgumentException("Item output " + component + " exceeds " + limit + " NBT bytes");
        }
    }

    private static NBTTagList readLore(JsonElement value) {
        JsonArray entries = value.isJsonArray() ? value.getAsJsonArray() : null;
        if (entries == null || entries.size() == 0 || entries.size() > MAX_LORE_LINES) {
            throw new IllegalArgumentException("Expected 1 to " + MAX_LORE_LINES + " literal lines for item output " + LORE);
        }
        NBTTagList lines = new NBTTagList();
        for (JsonElement line : entries) {
            // Both versions supply the dark-purple italic default. Don't inject formatting codes.
            lines.appendTag(new NBTTagString(literalText(line, "item output " + LORE + " line", MAX_LORE_BYTES)));
        }
        NBTTagCompound encoded = new NBTTagCompound();
        encoded.setTag("Lore", lines);
        checkNbtSize(encoded, LORE, MAX_LORE_BYTES);
        return lines;
    }

    private static String literalText(@Nullable JsonElement value, String field, int maxLength) {
        if (value != null && value.isJsonObject() && value.getAsJsonObject().entrySet().size() == 1) {
            value = value.getAsJsonObject().get("text");
        }
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IllegalArgumentException("Expected a literal string or plain {text: string} for " + field);
        }
        String text = value.getAsString();
        if (text.isEmpty() || text.length() > maxLength
                || text.codePoints().anyMatch(c -> Character.isISOControl(c) || c == '\u00a7'
                        || (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE))) {
            throw new IllegalArgumentException("Expected non-empty plain text of at most " + maxLength + " UTF-16 code units for " + field);
        }
        return text;
    }
}
