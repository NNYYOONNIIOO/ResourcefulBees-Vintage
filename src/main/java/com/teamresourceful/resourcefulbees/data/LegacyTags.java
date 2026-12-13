package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.util.ResourceLocation;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** Builds modern tag membership from low-to-high resource layers, without mutating the legacy registries. */
final class LegacyTags {
    private static final int MAX_DEPENDENCY_DEPTH = 128;

    private LegacyTags() {}

    static <T> Map<ResourceLocation, Set<T>> resolve(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                                     Map<ResourceLocation, List<ResourceLocation>> builtins,
                                                     Function<ResourceLocation, T> bind) throws IOException {
        // Recipe removals still match definition entries, not expanded world tag members.
        return resolveAll(definitions(layers, builtins, Collections.emptyMap(), resource -> false, false), bind);
    }

    static <T> Map<ResourceLocation, Set<T>> resolveWorld(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                                          Map<ResourceLocation, List<ResourceLocation>> builtins,
                                                          Map<ResourceLocation, List<ResourceLocation>> builtinReferences,
                                                          Function<ResourceLocation, T> bind,
                                                          Predicate<LegacyDataPacks.Resource> legacyProjection) throws IOException {
        return resolveAll(definitions(layers, builtins, builtinReferences, legacyProjection, true), bind);
    }

    private static <T> Map<ResourceLocation, Set<T>> resolveAll(Map<ResourceLocation, List<Entry>> definitions,
                                                                Function<ResourceLocation, T> bind) throws IOException {
        Resolver<T> resolver = new Resolver<>(definitions, bind);
        for (ResourceLocation id : definitions.keySet()) resolver.resolve(id);
        return Collections.unmodifiableMap(resolver.completed);
    }

    /** Resolve one block tag in its own projection (e.g. the sculk substrate predicate). */
    static <T> Set<T> resolveMembership(ResourceLocation root,
                                        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                        Map<ResourceLocation, List<ResourceLocation>> builtins,
                                        Map<ResourceLocation, List<ResourceLocation>> builtinReferences,
                                        Function<ResourceLocation, T> bind) throws IOException {
        Map<ResourceLocation, List<Entry>> definitions = definitions(layers, builtins, builtinReferences, resource -> false, true);
        return new Resolver<>(definitions, bind).resolve(root);
    }

    private static Map<ResourceLocation, List<Entry>> definitions(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                                                  Map<ResourceLocation, List<ResourceLocation>> builtins,
                                                                  Map<ResourceLocation, List<ResourceLocation>> builtinReferences,
                                                                  Predicate<LegacyDataPacks.Resource> legacyProjection,
                                                                  boolean removeResolvedMembers) throws IOException {
        Map<ResourceLocation, List<Entry>> definitions = new LinkedHashMap<>();
        builtinReferences.forEach((tag, references) -> {
            List<Entry> values = definitions.computeIfAbsent(tag, key -> new ArrayList<>());
            references.forEach(id -> values.add(new Entry(id, true, true, "built-in tag " + tag)));
        });
        builtins.forEach((tag, members) -> {
            List<Entry> values = definitions.computeIfAbsent(tag, key -> new ArrayList<>());
            members.forEach(id -> values.add(new Entry(id, false, true, "built-in tag " + tag)));
        });
        for (Map.Entry<ResourceLocation, List<LegacyDataPacks.Resource>> tag : layers.entrySet()) {
            List<Entry> values = definitions.computeIfAbsent(tag.getKey(), key -> new ArrayList<>());
            for (LegacyDataPacks.Resource layer : tag.getValue()) {
                try {
                    JsonObject json = layer.object();
                    if (booleanValue(json, "replace", false)) values.clear();
                    for (Entry entry : entries(json.get("values"), "values", layer.source())) {
                        // Only generated baseline members may be absent because a legacy backport is disabled.
                        values.add(!entry.tag && entry.required && legacyProjection.test(layer)
                                ? new Entry(entry.id, false, false, entry.source) : entry);
                    }
                    if (json.has("remove")) {
                        for (Entry remove : entries(json.get("remove"), "remove", layer.source())) {
                            if (removeResolvedMembers) {
                                // Pinned NeoForge makes removes optional, even when their IDs are absent.
                                values.add(new Entry(remove.id, remove.tag, false, remove.source, true));
                            } else {
                                values.removeIf(remove::sameTarget);
                            }
                        }
                    }
                } catch (IllegalArgumentException invalid) {
                    throw new IOException("Invalid tag " + tag.getKey() + " in " + layer.source() + ": " + invalid.getMessage(), invalid);
                }
            }
        }
        return definitions;
    }

    private static List<Entry> entries(JsonElement list, String key, String source) {
        if (list == null || !list.isJsonArray()) throw new IllegalArgumentException("Expected an array for " + key);
        List<Entry> entries = new ArrayList<>();
        for (JsonElement value : list.getAsJsonArray()) {
            JsonObject spec = value.isJsonObject() ? value.getAsJsonObject() : null;
            JsonElement reference = spec == null ? value : spec.get("id");
            if (reference == null || !reference.isJsonPrimitive() || !reference.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException("Expected an ID for " + key);
            }
            String text = reference.getAsString();
            boolean tag = text.startsWith("#");
            ResourceLocation id = BeeTraits.modernId(tag ? text.substring(1) : text);
            entries.add(new Entry(id, tag, spec == null || booleanValue(spec, "required", true), source));
        }
        return entries;
    }

    private static boolean booleanValue(JsonObject object, String key, boolean fallback) {
        JsonElement raw = object.get(key);
        if (raw == null) return fallback;
        if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isBoolean()) {
            throw new IllegalArgumentException("Expected boolean for " + key);
        }
        return raw.getAsBoolean();
    }

    private static final class Entry {
        final ResourceLocation id;
        final boolean tag, required, remove;
        final String source;

        Entry(ResourceLocation id, boolean tag, boolean required, String source) {
            this(id, tag, required, source, false);
        }

        Entry(ResourceLocation id, boolean tag, boolean required, String source, boolean remove) {
            this.id = id;
            this.tag = tag;
            this.required = required;
            this.source = source;
            this.remove = remove;
        }

        boolean sameTarget(Entry entry) { return tag == entry.tag && id.equals(entry.id); }
        String target() { return (tag ? "#" : "") + id; }
    }

    private static Map<ResourceLocation, Set<ResourceLocation>> planDependencies(Map<ResourceLocation, List<Entry>> definitions) {
        Map<ResourceLocation, Set<ResourceLocation>> dependencies = new LinkedHashMap<>();
        definitions.keySet().forEach(id -> dependencies.put(id, new LinkedHashSet<>()));
        // Plan from each projection's merged entries. As in 26.3, optional edges must not make
        // a required reference look cyclic. Leave required-only cycles to validation.
        definitions.forEach((id, values) -> {
            for (Entry entry : values) {
                if (entry.tag && entry.required && definitions.containsKey(entry.id)) dependencies.get(id).add(entry.id);
            }
        });
        definitions.forEach((id, values) -> {
            Set<ResourceLocation> direct = dependencies.get(id);
            for (Entry entry : values) {
                if (entry.tag && !entry.required && definitions.containsKey(entry.id) && !direct.contains(entry.id)
                        && !reaches(entry.id, id, dependencies)) direct.add(entry.id);
            }
        });
        return dependencies;
    }

    private static boolean reaches(ResourceLocation start, ResourceLocation target,
                                   Map<ResourceLocation, Set<ResourceLocation>> dependencies) {
        Deque<ResourceLocation> pending = new ArrayDeque<>();
        Set<ResourceLocation> seen = new HashSet<>();
        pending.push(start);
        while (!pending.isEmpty()) {
            ResourceLocation id = pending.pop();
            if (id.equals(target)) return true;
            if (seen.add(id)) pending.addAll(dependencies.get(id));
        }
        return false;
    }

    private static final class Resolver<T> {
        final Map<ResourceLocation, List<Entry>> definitions;
        final Function<ResourceLocation, T> bind;
        final Map<ResourceLocation, Set<ResourceLocation>> dependencies;
        final Map<ResourceLocation, Set<T>> completed = new LinkedHashMap<>();
        final Set<ResourceLocation> visiting = new LinkedHashSet<>();

        Resolver(Map<ResourceLocation, List<Entry>> definitions, Function<ResourceLocation, T> bind) {
            this.definitions = definitions;
            this.bind = bind;
            this.dependencies = planDependencies(definitions);
        }

        Set<T> resolve(ResourceLocation id) throws IOException {
            Set<T> previous = completed.get(id);
            if (previous != null) return previous;
            if (visiting.size() >= MAX_DEPENDENCY_DEPTH) throw new IOException("Tag nesting is too deep at #" + id);
            visiting.add(id);
            try {
                Set<T> values = new LinkedHashSet<>();
                for (Entry entry : definitions.get(id)) {
                    if (entry.tag) {
                        if (dependencies.get(id).contains(entry.id) && !visiting.contains(entry.id)) {
                            Set<T> members = resolve(entry.id);
                            if (entry.remove) values.removeAll(members);
                            else values.addAll(members);
                            continue;
                        }
                    } else {
                        T value = bind.apply(entry.id);
                        if (value != null) {
                            if (entry.remove) values.remove(value);
                            else values.add(value);
                            continue;
                        }
                    }
                    if (entry.required) throw new IOException("Unresolved or cyclic reference " + entry.target()
                            + " in #" + id + " at " + entry.source);
                }
                Set<T> frozen = Collections.unmodifiableSet(values);
                completed.put(id, frozen);
                return frozen;
            } finally {
                visiting.remove(id);
            }
        }
    }
}
