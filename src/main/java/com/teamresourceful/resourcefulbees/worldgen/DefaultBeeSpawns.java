package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.util.ResourceLocation;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;

import static com.teamresourceful.resourcefulbees.worldgen.LegacyBeeBiomes.Region;
import static com.teamresourceful.resourcefulbees.worldgen.LegacyBeeBiomes.Tag;

/** The bundled custom and optional rare spawn modifiers, in modifier-ID order. */
final class DefaultBeeSpawns {
    enum Selector {
        LAND, NETHER, END, SPOOKY_MUSHROOM, EMERALD, COLD, CRIMSON, WARPED, RARE;

        boolean matches(LegacyBeeBiomes.Habitat biome) {
            switch (this) {
                case LAND: return biome.region == Region.OVERWORLD && !biome.has(Tag.OCEAN);
                case NETHER: return biome.region == Region.NETHER;
                case END: return biome.region == Region.END;
                case SPOOKY_MUSHROOM: return biome.has(Tag.SPOOKY_MUSHROOM);
                case EMERALD: return biome.has(Tag.EMERALD_SPAWN);
                case COLD: return biome.has(Tag.COLD_OVERWORLD) && !biome.has(Tag.OCEAN);
                case CRIMSON: return biome.has(Tag.CRIMSON_FOREST);
                case WARPED: return biome.has(Tag.WARPED_FOREST);
                case RARE: return biome.has(Tag.RARE);
                default: throw new AssertionError(this);
            }
        }
    }

    static final class Rule {
        final String modifier;
        final ResourceLocation species;
        final Selector selector;
        final int weight;
        final int minCount = 1;
        final int maxCount;
        final int maxLight;

        private Rule(String modifier, String species, Selector selector, int maxCount, int maxLight) {
            this.modifier = modifier;
            this.species = new ResourceLocation(ResourcefulBees.MOD_ID, species + "_bee");
            this.selector = selector;
            this.weight = selector == Selector.RARE ? 3 : 8;
            this.maxCount = maxCount;
            this.maxLight = maxLight;
        }
    }

    static final Rule[] RULES = {
            rule("brown_mushroom", "brown_mushroom", Selector.SPOOKY_MUSHROOM),
            rule("coal", "coal", Selector.LAND),
            new Rule("creeper", "beeper", Selector.LAND, 3, 7),
            rule("crimson_mushroom", "crimson_fungus", Selector.CRIMSON),
            rule("diamond", "diamond", Selector.LAND),
            // The shipped LocationPredicate's top-level "y" is ignored; the codec reads position.y.
            new Rule("dungeon", "dungeon", Selector.LAND, 1, 7),
            rule("emerald", "emerald", Selector.EMERALD),
            new Rule("end", "ender", Selector.END, 3, 7),
            rule("gold", "gold", Selector.NETHER),
            rule("icy", "icy", Selector.COLD),
            rule("iron", "iron", Selector.LAND),
            rule("lapis", "lapis", Selector.LAND),
            rule("pigman", "pigman", Selector.NETHER),
            rule("quartz", "nether_quartz", Selector.NETHER),
            rule("red_mushroom", "red_mushroom", Selector.SPOOKY_MUSHROOM),
            rule("redstone", "redstone", Selector.LAND),
            rule("rgbee", "rgbee", Selector.LAND),
            new Rule("skeleton", "skeleton", Selector.LAND, 3, 7),
            rule("warped_mushroom", "warped_fungus", Selector.WARPED),
            new Rule("zombee", "zombee", Selector.LAND, 3, 7)
    };

    static final Rule[] RARE_RULES = {
            new Rule("abbee", "abbee", Selector.RARE, 1, 15),
            new Rule("kitten", "kitten", Selector.RARE, 1, 15),
            new Rule("oreo", "oreo", Selector.RARE, 1, 15),
            new Rule("yeti", "yeti", Selector.RARE, 1, 15)
    };

    private static final Map<LegacyBeeBiomes.Habitat, Map<Integer, List<Rule>>> POOLS = new IdentityHashMap<>();

    private DefaultBeeSpawns() {}

    private static Rule rule(String modifier, String species, Selector selector) {
        return new Rule(modifier, species, selector, 3, 15);
    }

    static List<Rule> activeRules(int rare) {
        List<Rule> all = new ArrayList<>(Arrays.asList(RULES));
        for (int i = 0; i < RARE_RULES.length; ++i) if ((rare & (1 << i)) != 0) all.add(RARE_RULES[i]);
        if (rare != 0) all.sort(Comparator.comparing(rule -> rule.modifier));
        return all;
    }

    static int rareMask(Predicate<ResourceLocation> present) {
        int flags = 0;
        for (int i = 0; i < RARE_RULES.length; ++i) if (present.test(RARE_RULES[i].species)) flags |= 1 << i;
        return flags;
    }

    static int catalogRareMask() {
        return rareMask(id -> BeeContent.isDefined(id) && ("abbee_bee".equals(id.getResourcePath())
                ? BeeContent.supporterBeesEnabled() : BeeContent.devBeesEnabled()));
    }

    static List<Rule> pool(@Nullable LegacyBeeBiomes.Habitat habitat) {
        return pool(habitat, catalogRareMask());
    }

    static List<Rule> availablePool(@Nullable LegacyBeeBiomes.Habitat habitat) {
        List<Rule> active = pool(habitat);
        if (active.isEmpty()) return active;
        List<Rule> available = new ArrayList<>(active.size());
        for (Rule rule : active) if (BeeContent.isDefined(rule.species)) available.add(rule);
        return available;
    }

    static synchronized List<Rule> pool(@Nullable LegacyBeeBiomes.Habitat habitat, int rare) {
        if (habitat == null) return Collections.emptyList();
        int enabled = habitat.has(Tag.RARE) ? rare : 0;
        return POOLS.computeIfAbsent(habitat, biome -> new HashMap<>()).computeIfAbsent(enabled, active -> {
            List<Rule> entries = new ArrayList<>();
            for (Rule rule : activeRules(active)) if (rule.selector.matches(habitat)) entries.add(rule);
            return Collections.unmodifiableList(entries);
        });
    }

    @Nullable
    static Rule choose(List<Rule> pool, Random random) {
        if (pool.isEmpty()) return null;
        int total = 0;
        for (Rule rule : pool) total += rule.weight;
        int draw = random.nextInt(total);
        for (Rule rule : pool) {
            draw -= rule.weight;
            if (draw < 0) return rule;
        }
        throw new AssertionError("Invalid bee weight");
    }
}
