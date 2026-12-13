package com.teamresourceful.resourcefulbees.logistics;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.common.util.Constants.NBT;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Immutable source route, stored independently of the inventories and the travelling carrier. */
public final class CourierRoute {
    public enum Resource { ITEM, FLUID, ENERGY }
    public enum Execution { INSTANT, COURIER }
    public enum FilterMode { NONE, WHITELIST, BLACKLIST }

    public final UUID id;
    public final Resource resource;
    public final Endpoint source, destination;
    public final boolean enabled;
    public final int priority;
    public final Execution execution;
    public final Filter filter;

    public CourierRoute(UUID id, Resource resource, Endpoint source, Endpoint destination,
                        boolean enabled, int priority, Execution execution, Filter filter) {
        this.id = Objects.requireNonNull(id);
        this.resource = Objects.requireNonNull(resource);
        this.source = Objects.requireNonNull(source);
        this.destination = Objects.requireNonNull(destination);
        this.execution = Objects.requireNonNull(execution);
        this.filter = Objects.requireNonNull(filter);
        if (source.equals(destination)) throw new IllegalArgumentException("Identical route endpoints");
        if (priority < 0 || priority > 100) throw new IllegalArgumentException("Route priority must be in [0, 100]");
        this.enabled = enabled;
        this.priority = priority;
    }

    public boolean within(BlockPos origin, int radius) {
        double squared = (double) radius * radius;
        return origin.distanceSq(source.pos) <= squared && origin.distanceSq(destination.pos) <= squared;
    }

    public CourierRoute withEndpoints(Endpoint source, Endpoint destination) {
        return new CourierRoute(id, resource, source, destination, enabled, priority, execution, filter);
    }

    public CourierRoute withSettings(Resource resource, boolean enabled, int priority, Execution execution, Filter filter) {
        return new CourierRoute(id, resource, source, destination, enabled, priority, execution, filter);
    }

    public NBTTagCompound write() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("id", id.toString());
        tag.setString("resourceType", resource.name());
        tag.setTag("source", source.write());
        tag.setTag("destination", destination.write());
        if (!enabled) tag.setBoolean("enabled", false);
        if (priority != 0) tag.setInteger("priority", priority);
        if (execution != Execution.COURIER) tag.setString("execution_mode", execution.name());
        if (!Filter.NONE.equals(filter)) tag.setTag("courier_filter", filter.write());
        return tag;
    }

    public static CourierRoute read(NBTTagCompound tag) {
        requireType(tag, "id", NBT.TAG_STRING);
        requireType(tag, "resourceType", NBT.TAG_STRING);
        requireType(tag, "source", NBT.TAG_COMPOUND);
        requireType(tag, "destination", NBT.TAG_COMPOUND);
        requireOptionalType(tag, "enabled", NBT.TAG_BYTE);
        requireOptionalType(tag, "priority", NBT.TAG_INT);
        requireOptionalType(tag, "execution_mode", NBT.TAG_STRING);
        requireOptionalType(tag, "courier_filter", NBT.TAG_COMPOUND);
        return new CourierRoute(UUID.fromString(tag.getString("id")), Resource.valueOf(tag.getString("resourceType")),
                Endpoint.read(tag.getCompoundTag("source")), Endpoint.read(tag.getCompoundTag("destination")),
                !tag.hasKey("enabled") || tag.getBoolean("enabled"), tag.getInteger("priority"),
                tag.hasKey("execution_mode") ? Execution.valueOf(tag.getString("execution_mode")) : Execution.COURIER,
                tag.hasKey("courier_filter") ? Filter.read(tag.getCompoundTag("courier_filter")) : Filter.NONE);
    }

    private static void requireType(NBTTagCompound tag, String key, int type) {
        if (!tag.hasKey(key, type)) throw new IllegalArgumentException("Missing or invalid route field " + key);
    }

    private static void requireOptionalType(NBTTagCompound tag, String key, int type) {
        if (tag.hasKey(key)) requireType(tag, key, type);
    }

    @Override public boolean equals(Object object) {
        if (!(object instanceof CourierRoute)) return false;
        CourierRoute other = (CourierRoute) object;
        return id.equals(other.id) && resource == other.resource && source.equals(other.source) && destination.equals(other.destination)
                && enabled == other.enabled && priority == other.priority && execution == other.execution && filter.equals(other.filter);
    }
    @Override public int hashCode() { return Objects.hash(id, resource, source, destination, enabled, priority, execution, filter); }

    public static final class Endpoint {
        public final BlockPos pos;
        public final EnumFacing side;

        public Endpoint(BlockPos pos, EnumFacing side) {
            this.pos = Objects.requireNonNull(pos).toImmutable();
            this.side = Objects.requireNonNull(side);
        }

        NBTTagCompound write() {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setIntArray("pos", new int[] {pos.getX(), pos.getY(), pos.getZ()});
            tag.setString("side", side.getName());
            return tag;
        }

        static Endpoint read(NBTTagCompound tag) {
            requireType(tag, "pos", NBT.TAG_INT_ARRAY);
            requireType(tag, "side", NBT.TAG_STRING);
            int[] pos = tag.getIntArray("pos");
            String sideName = tag.getString("side");
            EnumFacing side = EnumFacing.byName(sideName);
            if (pos.length != 3 || side == null || !side.getName().equals(sideName)) throw new IllegalArgumentException("Invalid courier endpoint");
            return new Endpoint(new BlockPos(pos[0], pos[1], pos[2]), side);
        }

        @Override public boolean equals(Object object) {
            if (!(object instanceof Endpoint)) return false;
            Endpoint other = (Endpoint) object;
            return pos.equals(other.pos) && side == other.side;
        }
        @Override public int hashCode() { return Objects.hash(pos, side); }
    }

    public static final class Filter {
        public static final Filter NONE = new Filter(FilterMode.NONE, Collections.emptyList());
        public final FilterMode mode;
        public final List<ResourceLocation> entries;

        public Filter(FilterMode mode, List<ResourceLocation> entries) {
            this.mode = Objects.requireNonNull(mode);
            this.entries = Collections.unmodifiableList(new ArrayList<>(Objects.requireNonNull(entries)));
            for (ResourceLocation entry : this.entries) Objects.requireNonNull(entry, "Missing filter identifier");
        }

        public boolean allows(ResourceLocation id) {
            return mode == FilterMode.NONE || (mode == FilterMode.WHITELIST) == entries.contains(id);
        }

        NBTTagCompound write() {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("mode", mode.name());
            NBTTagList list = new NBTTagList();
            for (ResourceLocation id : entries) list.appendTag(new NBTTagString(id.toString()));
            tag.setTag("entries", list);
            return tag;
        }

        static Filter read(NBTTagCompound tag) {
            requireType(tag, "mode", NBT.TAG_STRING);
            requireType(tag, "entries", NBT.TAG_LIST);
            NBTTagList raw = (NBTTagList) tag.getTag("entries");
            if (!raw.hasNoTags() && raw.getTagType() != NBT.TAG_STRING) throw new IllegalArgumentException("Invalid courier filter entries");
            List<ResourceLocation> ids = new ArrayList<>();
            for (int i = 0; i < raw.tagCount(); i++) {
                String name = raw.getStringTagAt(i);
                if (!name.matches("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+")) throw new IllegalArgumentException("Invalid courier filter identifier: " + name);
                ids.add(new ResourceLocation(name));
            }
            return new Filter(FilterMode.valueOf(tag.getString("mode")), ids);
        }

        @Override public boolean equals(Object object) {
            if (!(object instanceof Filter)) return false;
            Filter other = (Filter) object;
            return mode == other.mode && entries.equals(other.entries);
        }
        @Override public int hashCode() { return Objects.hash(mode, entries); }
    }
}
