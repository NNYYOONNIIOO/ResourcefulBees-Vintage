package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;

import javax.annotation.Nullable;

/** The required JarOccupant.color field, not an optional tint with a missing-value default. */
public final class LegacyJarColor {
    private LegacyJarColor() {}

    public static LegacyColor decodeRequired(@Nullable JsonElement value) {
        if (value == null || value.isJsonNull()) throw new IllegalArgumentException("Missing required jar color");
        if (!value.isJsonObject() && (!value.isJsonPrimitive() || value.getAsJsonPrimitive().isBoolean())) {
            throw new IllegalArgumentException("Invalid jar color: expected an RGB(A) object, packed number or color string");
        }
        return LegacyColor.decode(value);
    }
}
