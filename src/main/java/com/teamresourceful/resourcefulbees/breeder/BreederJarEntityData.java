package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTPrimitive;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.UUID;

/** Projects a TypedEntityData compound into the 1.12 jar's existing EntityData snapshot. */
final class BreederJarEntityData {
    private BreederJarEntityData() {}

    static NBTTagCompound project(JsonElement input) {
        try {
            NBTTagCompound data = LegacyCompoundData.read(input, "CustomName");
            if (data.hasNoTags() || !data.hasKey("id", NBT.TAG_STRING)) throw new IllegalArgumentException("Missing typed entity id");
            ResourceLocation declared = LegacyStackTemplate.id(new JsonPrimitive(data.getString("id")), "entity_data.id");
            ResourceLocation typed = RecipeEntityTags.legacyId(declared);
            if (!ForgeRegistries.ENTITIES.containsKey(typed)) throw new IllegalArgumentException("Unregistered typed entity " + declared);
            data.setString("id", typed.toString());

            if (data.getBoolean("AgeLocked")
                    && EntityBee.class.isAssignableFrom(ForgeRegistries.ENTITIES.getValue(typed).getEntityClass())) {
                // The top-level flag keeps the age in the jar; FFD reads ForgeData once the bee is out.
                NBTTagCompound forgeData = data.getCompoundTag("ForgeData");
                forgeData.setBoolean("ffdAgeLocked", true);
                data.setTag("ForgeData", forgeData);
            }

            if (data.hasKey("UUID")) {
                int[] uuid = coordinates(data.getTag("UUID"), 4);
                data.setUniqueId("UUID", new UUID(((long) uuid[0] << 32) | (uuid[1] & 0xffffffffL),
                        ((long) uuid[2] << 32) | (uuid[3] & 0xffffffffL)));
                data.removeTag("UUID");
            }
            if (data.hasKey("flower_pos")) {
                int[] pos = coordinates(data.getTag("flower_pos"), 3);
                NBTTagCompound flower = new NBTTagCompound();
                flower.setInteger("X", pos[0]);
                flower.setInteger("Y", pos[1]);
                flower.setInteger("Z", pos[2]);
                data.setTag("FlowerPos", flower);
                data.removeTag("flower_pos");
            }
            if (input.isJsonObject() && input.getAsJsonObject().has("CustomName")) {
                // Old entity names are plain strings, even though the jar label is still a text component.
                data.setString("CustomName", LegacyStackTemplate.jarName(input.getAsJsonObject().get("CustomName"), declared, typed)
                        .getUnformattedText());
            }
            if (data.hasKey("feedCount", NBT.TAG_ANY_NUMERIC)) {
                data.setInteger("FeedCount", data.getInteger("feedCount"));
                data.removeTag("feedCount");
            }
            return data;
        } catch (NBTException | IllegalArgumentException failure) {
            throw new IllegalArgumentException("Invalid jar entity_data: " + failure.getMessage(), failure);
        }
    }

    private static int[] coordinates(NBTBase tag, int length) {
        if (tag instanceof NBTTagIntArray) {
            int[] raw = ((NBTTagIntArray) tag).getIntArray();
            if (raw.length == length) return raw;
        } else if (tag instanceof NBTTagList) {
            NBTTagList list = (NBTTagList) tag;
            if (list.tagCount() == length) {
                int[] result = new int[length];
                for (int i = 0; i < length; i++) {
                    NBTBase part = LegacyCompoundData.listElement(list, i);
                    if (!(part instanceof NBTPrimitive)) throw new IllegalArgumentException("Expected an integer array");
                    NBTPrimitive number = (NBTPrimitive) part;
                    double exact = number.getDouble();
                    if (exact < Integer.MIN_VALUE || exact > Integer.MAX_VALUE || exact != (int) exact) {
                        throw new IllegalArgumentException("Expected 32-bit array coordinates");
                    }
                    result[i] = (int) exact;
                }
                return result;
            }
        }
        throw new IllegalArgumentException("Expected an integer array of length " + length);
    }
}
