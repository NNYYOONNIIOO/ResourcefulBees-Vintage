package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.registry.CombContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.FMLCommonHandler;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

/** One candidate's item tags. Uses actual item stacks so flattened metadata remains significant. */
public final class RecipeItemTags {
    private static final ResourceLocation HONEY_BUCKETS = new ResourceLocation("c", "buckets/honey");
    private static final ResourceLocation HONEY_BLOCKS = new ResourceLocation("c", "honey_blocks");
    public static final ResourceLocation HONEY_BOTTLES = new ResourceLocation("c", "honey_bottles");
    private static final ResourceLocation HONEYCOMBS = new ResourceLocation("c", "honeycombs");
    private static final ResourceLocation HONEYCOMB_BLOCKS = new ResourceLocation("c", "storage_blocks/honeycombs");
    private static final Set<ResourceLocation> WORKBENCH_TAGS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            HONEY_BUCKETS, HONEY_BLOCKS, HONEY_BOTTLES, HONEYCOMBS, HONEYCOMB_BLOCKS,
            new ResourceLocation("c", "storage_blocks/wax"), new ResourceLocation("c", "wax"),
            new ResourceLocation("c", "chains"), new ResourceLocation("c", "glass_blocks"),
            new ResourceLocation("c", "glass_panes"), new ResourceLocation("c", "glass_panes/colorless"),
            new ResourceLocation("c", "ingots/iron"), new ResourceLocation("c", "rods/wooden"),
            new ResourceLocation("minecraft", "planks"), new ResourceLocation("minecraft", "stone_tool_materials"),
            new ResourceLocation("resourcefulbees", "t2_nests"), new ResourceLocation("resourcefulbees", "t4_nests"))));
    private static final ResourceLocation BEEHIVES = PortContent.id("beehives");
    private static final ResourceLocation OBSIDIANS = new ResourceLocation("c", "obsidians");
    private static final ResourceLocation NORMAL_OBSIDIAN = new ResourceLocation("c", "obsidians/normal");
    private static final ResourceLocation CRYING_OBSIDIAN = new ResourceLocation("c", "obsidians/crying");
    private static final ResourceLocation VANILLA_CRYING_OBSIDIAN = new ResourceLocation("minecraft", "crying_obsidian");
    private static final ResourceLocation FFD_CRYING_OBSIDIAN = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "crying_obsidian");
    private static final ResourceLocation FLOWERS = new ResourceLocation("minecraft", "flowers");
    private static final ResourceLocation SMALL_FLOWERS = new ResourceLocation("minecraft", "small_flowers");
    private static final RecipeItemTags NONE = new RecipeItemTags(Collections.emptyMap());
    private static volatile RecipeItemTags active = NONE;
    private final Map<ResourceLocation, List<Member>> members;

    private RecipeItemTags(Map<ResourceLocation, List<Member>> members) { this.members = members; }

    public static RecipeItemTags none() { return NONE; }

    static void publish(RecipeItemTags itemTags) { active = itemTags; }

    static RecipeItemTags active() { return active; }

    private static RecipeItemTags effective() {
        // World-independent Forge ingredients are called on both sides, even in one JVM.
        // Client slots and previews must see the server's accepted packet, never its live table.
        return FMLCommonHandler.instance().getEffectiveSide().isServer() ? active : BeeTraitRuntime.clientCraftingTags();
    }

    public static boolean matchesEffective(ResourceLocation id, ItemStack stack) {
        return effective().matches(id, stack);
    }

    public static List<ItemStack> displayEffective(ResourceLocation id) {
        return effective().displayStacksOrEmpty(id);
    }

    static boolean usedByWorkbench(ResourceLocation id) { return WORKBENCH_TAGS.contains(id); }

    Map<ResourceLocation, List<ItemStack>> workbenchDisplays() {
        Map<ResourceLocation, List<ItemStack>> result = new LinkedHashMap<>();
        for (ResourceLocation id : WORKBENCH_TAGS) result.put(id, displayStacksOrEmpty(id));
        return result;
    }

    /** The logical server publishes this with the accepted world resources, including /reload. */
    public static boolean matchesActive(ResourceLocation id, ItemStack stack) {
        return active.matches(id, stack);
    }

    static RecipeItemTags prepare(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers) throws IOException {
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> merged = new LinkedHashMap<>();
        Set<LegacyDataPacks.Resource> baseline = new LinkedHashSet<>();
        Set<ResourceLocation> bundledIds = new LinkedHashSet<>(WORKBENCH_TAGS);
        // Keep glass subtag overlays live without sending these transitive-only tables to the client.
        bundledIds.add(new ResourceLocation("c", "glass_blocks/colorless"));
        bundledIds.add(new ResourceLocation("c", "glass_blocks/cheap"));
        bundledIds.add(new ResourceLocation("c", "glass_blocks/tinted"));
        bundledIds.add(new ResourceLocation("c", "flowers/tall"));
        bundledIds.add(new ResourceLocation("resourcefulbees", "waxed_tool_materials"));
        for (ResourceLocation tag : bundledIds) {
            String path = "/resourcefulbees-port/item-tags/" + tag.getResourceDomain() + "/tags/item/" + tag.getResourcePath() + ".json";
            addBaseline(merged, baseline, tag, LegacyDataPacks.bundled(path));
        }
        // The advancement-only defaults do not become client workbench displays.
        // Upstream beehives contains vanilla hive/nest and every registered RB nest tier directly.
        List<ResourceLocation> hives = new ArrayList<>(Arrays.asList(
                new ResourceLocation("minecraft", "beehive"), new ResourceLocation("minecraft", "bee_nest")));
        PortContent.nests().forEach(nest -> hives.add(nest.getRegistryName()));
        addBaseline(merged, baseline, BEEHIVES, LegacyDataPacks.generatedTag(BEEHIVES, hives));
        addBaseline(merged, baseline, NORMAL_OBSIDIAN, LegacyDataPacks.generatedTag(NORMAL_OBSIDIAN,
                Collections.singletonList(new ResourceLocation("minecraft", "obsidian"))));
        addBaseline(merged, baseline, CRYING_OBSIDIAN, LegacyDataPacks.generatedTag(CRYING_OBSIDIAN,
                Collections.singletonList(VANILLA_CRYING_OBSIDIAN)));
        // Upstream generates these entries from registered content, including user-defined variants.
        // World layers must be able to replace or remove the generated members as well as the static ones.
        generatedItemTags().forEach((id, ids) -> merged.get(id).add(LegacyDataPacks.generatedTag(id, ids)));
        layers.forEach((id, files) -> merged.computeIfAbsent(id, ignored -> new ArrayList<>()).addAll(files));
        // Keep NeoForge's two subtag references live; replacing either child updates ender_beecon.
        return projectWithVanillaFlowers(merged, id -> LegacyItemIds.resolveItem(
                        VANILLA_CRYING_OBSIDIAN.equals(id) ? FFD_CRYING_OBSIDIAN : id), baseline::contains,
                Collections.singletonMap(OBSIDIANS, Arrays.asList(NORMAL_OBSIDIAN, CRYING_OBSIDIAN)));
    }

    private static void addBaseline(Map<ResourceLocation, List<LegacyDataPacks.Resource>> merged,
                                    Set<LegacyDataPacks.Resource> baseline, ResourceLocation tag,
                                    LegacyDataPacks.Resource layer) {
        baseline.add(layer);
        merged.put(tag, new ArrayList<>(Collections.singletonList(layer)));
    }

    private static Map<ResourceLocation, List<ResourceLocation>> generatedItemTags() {
        Map<ResourceLocation, List<ResourceLocation>> tags = new LinkedHashMap<>();
        for (CombContent comb : PortContent.combs()) {
            addGenerated(tags, HONEYCOMBS, comb.item());
            if (comb.block() != null) addGenerated(tags, HONEYCOMB_BLOCKS, comb.block().getRegistryName());
        }
        for (HoneyContent.Variant honey : HoneyContent.variants()) {
            if (honey.definition == null) continue; // Ordinary honey is in the bundled tag layer.
            addGenerated(tags, HONEY_BUCKETS, honey.bucket());
            addGenerated(tags, HONEY_BOTTLES, honey.bottle());
            addGenerated(tags, HONEY_BLOCKS, honey.solidItem());
        }
        return tags;
    }

    private static void addGenerated(Map<ResourceLocation, List<ResourceLocation>> tags, ResourceLocation id, Item item) {
        if (item != null) addGenerated(tags, id, item.getRegistryName());
    }

    private static void addGenerated(Map<ResourceLocation, List<ResourceLocation>> tags, ResourceLocation id, ResourceLocation member) {
        if (member != null) tags.computeIfAbsent(id, ignored -> new ArrayList<>()).add(member);
    }

    static RecipeItemTags projectWithVanillaFlowers(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                                     Function<ResourceLocation, ItemStack> items,
                                                     Predicate<LegacyDataPacks.Resource> legacyProjection) throws IOException {
        return projectWithVanillaFlowers(layers, items, legacyProjection, Collections.emptyMap());
    }

    private static RecipeItemTags projectWithVanillaFlowers(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                                             Function<ResourceLocation, ItemStack> items,
                                                             Predicate<LegacyDataPacks.Resource> legacyProjection,
                                                             Map<ResourceLocation, List<ResourceLocation>> additionalReferences) throws IOException {
        // The pinned FFD has switches for optional flowers and honey. The baseline is the
        // representable part; required references in a world pack are still validated.
        List<ResourceLocation> small = new ArrayList<>(), additional = new ArrayList<>();
        Set<ResourceLocation> smallIds = LegacyBeeIngredients.smallFlowerItemIds();
        Map<ResourceLocation, ItemStack> resolved = new LinkedHashMap<>();
        for (ResourceLocation id : LegacyBeeIngredients.flowerItemIds()) {
            ItemStack stack = resolved.computeIfAbsent(id, items);
            if (!stack.isEmpty()) (smallIds.contains(id) ? small : additional).add(id);
        }
        Map<ResourceLocation, List<ResourceLocation>> builtins = new LinkedHashMap<>();
        builtins.put(SMALL_FLOWERS, small);
        builtins.put(FLOWERS, additional);
        // 26.3 flowers starts with #small_flowers, so a world override of that subtag must propagate.
        Map<ResourceLocation, List<ResourceLocation>> references = new LinkedHashMap<>(additionalReferences);
        references.put(FLOWERS, Collections.singletonList(SMALL_FLOWERS));
        return projected(layers, builtins, references, id -> resolved.computeIfAbsent(id, items), legacyProjection);
    }

    static RecipeItemTags projected(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                    Map<ResourceLocation, List<ResourceLocation>> builtins,
                                    Function<ResourceLocation, ItemStack> items,
                                    Predicate<LegacyDataPacks.Resource> legacyProjection) throws IOException {
        return projected(layers, builtins, Collections.emptyMap(), items, legacyProjection);
    }

    private static RecipeItemTags projected(Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers,
                                            Map<ResourceLocation, List<ResourceLocation>> builtins,
                                            Map<ResourceLocation, List<ResourceLocation>> references,
                                            Function<ResourceLocation, ItemStack> items,
                                            Predicate<LegacyDataPacks.Resource> legacyProjection) throws IOException {
        Map<ResourceLocation, Member> boundItems = new LinkedHashMap<>();
        Map<ResourceLocation, Set<Member>> bound = LegacyTags.resolveWorld(layers, builtins, references,
                id -> boundItems.computeIfAbsent(id, name -> {
                    ItemStack stack = items.apply(name);
                    return stack.isEmpty() ? null : new Member(stack);
                }), legacyProjection);
        Map<ResourceLocation, List<Member>> tags = new LinkedHashMap<>();
        bound.forEach((tag, inputs) -> tags.put(tag, Collections.unmodifiableList(new ArrayList<>(inputs))));
        return new RecipeItemTags(Collections.unmodifiableMap(tags));
    }

    static RecipeItemTags fromDisplayStacks(Map<ResourceLocation, List<ItemStack>> displays) {
        Map<ResourceLocation, List<Member>> tags = new LinkedHashMap<>();
        displays.forEach((id, stacks) -> {
            List<Member> bound = new ArrayList<>(stacks.size());
            for (ItemStack stack : stacks) bound.add(new Member(stack));
            tags.put(id, Collections.unmodifiableList(bound));
        });
        return new RecipeItemTags(Collections.unmodifiableMap(tags));
    }

    public boolean contains(ResourceLocation id) { return members.containsKey(id); }

    boolean isEmpty(ResourceLocation id) { return members.getOrDefault(id, Collections.emptyList()).isEmpty(); }

    // A bee definition is allowed to name a tag which is absent from the current world.
    boolean matches(ResourceLocation tag, ItemStack stack) {
        List<Member> contents = members.get(tag);
        return contents != null && matches(contents, stack);
    }

    List<ItemStack> displayStacksOrEmpty(ResourceLocation id) {
        return contains(id) ? displayStacks(id) : Collections.emptyList();
    }

    public Predicate<ItemStack> ingredient(ResourceLocation id) {
        List<Member> tag = require(id);
        return stack -> matches(tag, stack);
    }

    /** Finite representatives in resolved tag order. The returned stacks are independent of this snapshot. */
    public List<ItemStack> displayStacks(ResourceLocation id) {
        List<ItemStack> stacks = new ArrayList<>();
        for (Member member : require(id)) stacks.add(member.stack.copy());
        return stacks;
    }

    private static boolean matches(List<Member> tag, ItemStack stack) {
        if (stack.isEmpty()) return false;
        for (Member member : tag) if (member.matches.test(stack)) return true;
        return false;
    }

    private List<Member> require(ResourceLocation id) {
        List<Member> tag = members.get(id);
        if (tag == null) throw new IllegalArgumentException("Unknown item tag #" + id);
        return tag;
    }

    private static final class Member {
        final ItemStack stack;
        final Predicate<ItemStack> matches;

        Member(ItemStack stack) {
            this.stack = stack.copy();
            this.matches = LegacyItemIds.inputMatch(stack);
        }

        // Several IDs can project to one legacy member. Keep subtypes and species NBT distinct.
        @Override public boolean equals(Object other) {
            if (!(other instanceof Member)) return false;
            ItemStack that = ((Member) other).stack;
            return ItemStack.areItemsEqual(stack, that) && ItemStack.areItemStackTagsEqual(stack, that);
        }

        @Override public int hashCode() {
            // areItemsEqual uses raw damage; a mod may compute getMetadata() differently.
            return Objects.hash(stack.getItem(), stack.getTagCompound());
        }
    }
}
