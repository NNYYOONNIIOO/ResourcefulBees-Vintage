package com.teamresourceful.resourcefulbees.beepedia;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.util.Constants.NBT;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/** A player's discoveries, not part of any individual Beepedia stack. */
public final class BeeDiscovery {
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private final Map<ResourceLocation, Long> firstSeen = new LinkedHashMap<>();

    public OptionalLong when(ResourceLocation id) {
        Long seen = firstSeen.get(id);
        return seen == null ? OptionalLong.empty() : OptionalLong.of(seen);
    }

    public Map<ResourceLocation, Long> entries() { return Collections.unmodifiableMap(firstSeen); }

    boolean discover(ResourceLocation id, long utcEpochSeconds) {
        return firstSeen.putIfAbsent(id, utcEpochSeconds) == null;
    }

    boolean forget(ResourceLocation id) { return firstSeen.remove(id) != null; }

    boolean clear() {
        if (firstSeen.isEmpty()) return false;
        firstSeen.clear();
        return true;
    }

    public NBTTagCompound write() {
        NBTTagCompound book = new NBTTagCompound();
        firstSeen.forEach((id, time) -> book.setLong(id.toString(), time));
        return book;
    }

    public static BeeDiscovery read(NBTTagCompound book) {
        BeeDiscovery data = new BeeDiscovery();
        if (book != null) for (String key : book.getKeySet()) {
            if (book.hasKey(key, NBT.TAG_LONG) && ID.matcher(key).matches()) {
                // Do not discard old discoveries if a formerly registered species is not currently loaded.
                data.discover(new ResourceLocation(key), book.getLong(key));
            }
        }
        return data;
    }
}
