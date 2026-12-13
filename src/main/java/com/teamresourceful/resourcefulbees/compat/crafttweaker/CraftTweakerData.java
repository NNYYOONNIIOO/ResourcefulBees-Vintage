package com.teamresourceful.resourcefulbees.compat.crafttweaker;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import crafttweaker.api.data.DataBool;
import crafttweaker.api.data.DataByte;
import crafttweaker.api.data.DataByteArray;
import crafttweaker.api.data.DataDouble;
import crafttweaker.api.data.DataFloat;
import crafttweaker.api.data.DataInt;
import crafttweaker.api.data.DataIntArray;
import crafttweaker.api.data.DataList;
import crafttweaker.api.data.DataLong;
import crafttweaker.api.data.DataLongArray;
import crafttweaker.api.data.DataMap;
import crafttweaker.api.data.DataShort;
import crafttweaker.api.data.DataString;
import crafttweaker.api.data.IData;

import java.util.Map;

/** Converts the JSON-shaped IData values accepted by the Resourceful Bees ZS API. */
final class CraftTweakerData {
    private CraftTweakerData() {}

    static JsonObject object(IData value, String name) {
        JsonElement result = json(value);
        if (!result.isJsonObject()) throw new IllegalArgumentException(name + " must be a ZenScript map");
        return result.getAsJsonObject();
    }

    private static JsonElement json(IData value) {
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof DataMap) {
            JsonObject result = new JsonObject();
            for (Map.Entry<String, IData> entry : value.asMap().entrySet()) result.add(entry.getKey(), json(entry.getValue()));
            return result;
        }
        if (value instanceof DataList) {
            JsonArray result = new JsonArray();
            for (IData entry : value.asList()) result.add(json(entry));
            return result;
        }
        if (value instanceof DataBool) return new JsonPrimitive(value.asBool());
        if (value instanceof DataByte) return new JsonPrimitive(value.asByte());
        if (value instanceof DataShort) return new JsonPrimitive(value.asShort());
        if (value instanceof DataInt) return new JsonPrimitive(value.asInt());
        if (value instanceof DataLong) return new JsonPrimitive(value.asLong());
        if (value instanceof DataFloat) return new JsonPrimitive(value.asFloat());
        if (value instanceof DataDouble) return new JsonPrimitive(value.asDouble());
        if (value instanceof DataString) return new JsonPrimitive(value.asString());
        if (value instanceof DataByteArray) {
            JsonArray result = new JsonArray();
            for (byte entry : value.asByteArray()) result.add(entry);
            return result;
        }
        if (value instanceof DataIntArray) {
            JsonArray result = new JsonArray();
            for (int entry : value.asIntArray()) result.add(entry);
            return result;
        }
        if (value instanceof DataLongArray) {
            JsonArray result = new JsonArray();
            for (long entry : value.asLongArray()) result.add(entry);
            return result;
        }
        throw new IllegalArgumentException("Unsupported CraftTweaker data value: " + value.getClass().getName());
    }
}
