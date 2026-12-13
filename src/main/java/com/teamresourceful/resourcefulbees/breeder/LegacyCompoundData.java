package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagByte;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagDouble;
import net.minecraft.nbt.NBTTagFloat;
import net.minecraft.nbt.NBTTagInt;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagLong;
import net.minecraft.nbt.NBTTagShort;
import net.minecraft.nbt.NBTTagString;
import net.minecraftforge.common.util.Constants.NBT;

import javax.annotation.Nullable;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** A 26.3 JSON compound stored in a binary form readable by the 1.12 NBT implementation. */
final class LegacyCompoundData {
    private LegacyCompoundData() {}

    static NBTTagCompound read(JsonElement input, @Nullable String skipJsonKey) throws NBTException {
        if (input.isJsonObject()) return compound(input, skipJsonKey);
        if (input.isJsonPrimitive() && input.getAsJsonPrimitive().isString()) {
            return JsonToNBT.getTagFromJson(legacyQuotes(input.getAsString()));
        }
        throw new IllegalArgumentException("Expected a compound or SNBT string");
    }

    private static NBTTagCompound compound(JsonElement object, @Nullable String skipKey) {
        NBTTagCompound result = new NBTTagCompound();
        for (Map.Entry<String, JsonElement> entry : object.getAsJsonObject().entrySet()) {
            if (!entry.getKey().equals(skipKey)) result.setTag(entry.getKey(), value(entry.getValue()));
        }
        return result;
    }

    private static NBTBase value(JsonElement input) {
        if (input.isJsonObject()) return compound(input, null);
        if (input.isJsonArray()) {
            NBTTagList result = new NBTTagList();
            List<NBTBase> entries = new ArrayList<>();
            for (JsonElement element : input.getAsJsonArray()) entries.add(value(element));
            if (entries.isEmpty()) return result;
            byte first = entries.get(0).getId();
            boolean compoundList = first == NBT.TAG_COMPOUND || entries.stream().anyMatch(tag -> tag.getId() != first);
            for (NBTBase tag : entries) {
                // 26.3 serializes heterogeneous list entries as compounds with the empty key.
                // Wrap a real compound with that shape again so its key survives normal decoding.
                if (compoundList && (!(tag instanceof NBTTagCompound) || wrapper((NBTTagCompound) tag))) {
                    NBTTagCompound entry = new NBTTagCompound();
                    entry.setTag("", tag);
                    result.appendTag(entry);
                } else result.appendTag(tag);
            }
            return result;
        }
        if (!input.isJsonPrimitive()) throw new IllegalArgumentException("Null is not an NBT value");
        JsonPrimitive primitive = input.getAsJsonPrimitive();
        if (primitive.isBoolean()) return new NBTTagByte(primitive.getAsBoolean() ? (byte) 1 : (byte) 0);
        if (primitive.isString()) return new NBTTagString(primitive.getAsString());
        BigDecimal number = primitive.getAsBigDecimal();
        try {
            long integer = number.longValueExact();
            if (integer == (byte) integer) return new NBTTagByte((byte) integer);
            if (integer == (short) integer) return new NBTTagShort((short) integer);
            if (integer == (int) integer) return new NBTTagInt((int) integer);
            return new NBTTagLong(integer);
        } catch (ArithmeticException notAnInteger) {
            double decimal = number.doubleValue();
            if (!Double.isFinite(decimal)) throw new IllegalArgumentException("Out-of-range numeric NBT value");
            return (float) decimal == decimal ? new NBTTagFloat((float) decimal) : new NBTTagDouble(decimal);
        }
    }

    static NBTBase listElement(NBTTagList list, int index) {
        NBTBase element = list.get(index);
        return element instanceof NBTTagCompound && wrapper((NBTTagCompound) element)
                ? ((NBTTagCompound) element).getTag("") : element;
    }

    private static boolean wrapper(NBTTagCompound compound) {
        return compound.hasKey("") && compound.getKeySet().size() == 1;
    }

    /** Brigadier accepts single-quoted keys/values. The 1.12 parser only accepts double quotes. */
    private static String legacyQuotes(String text) {
        StringBuilder old = new StringBuilder(text.length());
        char quote = 0;
        for (int i = 0; i < text.length(); i++) {
            char next = text.charAt(i);
            if (quote == 0) {
                if (next == '\'' || next == '"') quote = next;
                old.append(quote == 0 ? next : '"');
            } else if (next == quote) {
                old.append('"');
                quote = 0;
            } else if (next == '\\' && i + 1 < text.length()) {
                char escaped = text.charAt(++i);
                if (escaped != quote && escaped != '\\') throw new IllegalArgumentException("Invalid SNBT escape");
                if (escaped != '\'') old.append('\\');
                old.append(escaped);
            } else {
                if (next == '"') old.append('\\');
                old.append(next);
            }
        }
        if (quote != 0) throw new IllegalArgumentException("Unterminated SNBT string");
        return old.toString();
    }
}
