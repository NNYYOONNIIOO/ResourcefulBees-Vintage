package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Projects output/return component patches without overwriting legacy subtype or occupant NBT. */
final class BreederItemComponents {
    static final String CUSTOM_DATA = "minecraft:custom_data";
    private BreederItemComponents() {}

    static void apply(ItemStack stack, JsonObject components, String jarComponent) {
        if (components == null) return;
        Set<ResourceLocation> seen = new HashSet<>();
        for (Map.Entry<String, JsonElement> entry : components.entrySet()) {
            String key = entry.getKey();
            if (key.equals(jarComponent)) continue; // Applied by the typed jar loader.
            if (key.startsWith("!")) throw new IllegalArgumentException("Unsupported item component removal " + key);
            ResourceLocation id = LegacyStackTemplate.id(new JsonPrimitive(key), "item component ID");
            if (!seen.add(id)) throw new IllegalArgumentException("Duplicate item component " + id);
            JsonElement value = entry.getValue();
            try {
                switch (id.toString()) {
                    case "minecraft:damage":
                        int damage = nonNegative(value);
                        int max = stack.getMaxDamage();
                        if (max > 0) {
                            int effective = Math.min(damage, max);
                            if (effective > Short.MAX_VALUE) throw new IllegalArgumentException("Damage cannot round-trip in a 1.12 short");
                            stack.setItemDamage(effective);
                        } else {
                            // The modern stack can carry this component even without max damage. Old
                            // damage would change metadata (e.g. dye color), not the effective wear.
                            stack.getOrCreateSubCompound("resourcefulbees:template_components").setInteger(id.toString(), damage);
                        }
                        break;
                    case "minecraft:repair_cost": {
                        int cost = nonNegative(value);
                        if (cost != 0) {
                            stack.setRepairCost(cost);
                        } else {
                            // 26.3 folds zero into the item default; a legacy RepairCost:0 tag blocks merging.
                            NBTTagCompound tag = stack.getTagCompound();
                            if (tag != null && tag.hasKey("RepairCost")) {
                                tag.removeTag("RepairCost");
                                if (tag.hasNoTags()) stack.setTagCompound(null);
                            }
                        }
                        break;
                    }
                    case "minecraft:unbreakable":
                        // In the pinned codec this is a unit object; extra fields are ignored.
                        if (!value.isJsonObject()) throw new IllegalArgumentException("Expected an object");
                        stack.setTagInfo("Unbreakable", new NBTTagByte((byte) 1));
                        break;
                    case CUSTOM_DATA:
                        // Component custom data is independent of the vanilla component-derived
                        // fields, including NBT with reserved names such as Unbreakable or JarBee.
                        stack.setTagInfo(CUSTOM_DATA, LegacyCompoundData.read(value, null));
                        break;
                    default:
                        throw new IllegalArgumentException("Unsupported item component");
                }
            } catch (NBTException | IllegalArgumentException invalid) {
                throw new IllegalArgumentException("Invalid item component " + id + " for " + stack.getItem().getRegistryName()
                        + ": " + invalid.getMessage(), invalid);
            }
        }
    }

    private static int nonNegative(JsonElement value) {
        if (!value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) throw new IllegalArgumentException("Expected a number");
        // Codec.INT in the pinned JsonOps truncates/wraps using Number.intValue(), then validates.
        int result = value.getAsInt();
        if (result < 0) throw new IllegalArgumentException("Expected a non-negative integer");
        return result;
    }
}
