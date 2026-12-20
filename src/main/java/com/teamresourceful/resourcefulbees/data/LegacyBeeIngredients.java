package com.teamresourceful.resourcefulbees.data;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.block.Block;
import net.minecraft.block.BlockAnvil;
import net.minecraft.block.BlockCauldron;
import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.BlockFlowerPot;
import net.minecraft.block.BlockStem;
import net.minecraft.block.BlockTorch;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.EnumDyeColor;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBed;
import net.minecraft.tileentity.TileEntityFlowerPot;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import javax.annotation.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Explicit 26.3 -> 1.12.2 flattening and default tag resolution for built-in bees. */
public final class LegacyBeeIngredients {
    static final String BLOCK_TAG_DIRECTORY = "tags/block";
    private static final Map<ResourceLocation, Set<ResourceLocation>> BLOCK_TAGS = new LinkedHashMap<>();
    private static final Map<ResourceLocation, Set<ResourceLocation>> ITEM_TAGS = new LinkedHashMap<>();
    private static final ResourceLocation FLOWERS = mc("flowers"), SMALL_FLOWERS = mc("small_flowers");
    private static final ResourceLocation LEGACY_BED = mc("bed");
    private static final ResourceLocation CROPS = mc("crops");
    private static final ResourceLocation BEE_GROWABLES = mc("bee_growables");
    private static final ResourceLocation MUSHROOM_GROW_BLOCK = mc("mushroom_grow_block");
    private static final ResourceLocation MUSHROOM_LIGHT_OVERRIDE = mc("overrides_mushroom_light_requirement");
    private static final Set<ResourceLocation> NON_CROP_GROWABLES = ids("sweet_berry_bush", "cave_vines", "cave_vines_plant");
    private static final Map<ResourceLocation, EnumDyeColor> BED_VARIANTS = new LinkedHashMap<>();
    private static final ResourceLocation[] BED_IDS = new ResourceLocation[EnumDyeColor.values().length];
    private static final String[] RED_FLOWERS = {"poppy", "blue_orchid", "allium", "azure_bluet", "red_tulip",
            "orange_tulip", "white_tulip", "pink_tulip", "oxeye_daisy"};
    private static final String[] TALL_FLOWERS = {"sunflower", "lilac", "", "", "rose_bush", "peony"};
    private static final String[] DIRT_VARIANTS = {"dirt", "coarse_dirt", "podzol"};
    // All three pillar axes share one flattened ID; the first is the inventory/default axis.
    private static final String[] QUARTZ_VARIANTS = {"quartz_block", "chiseled_quartz_block",
            "quartz_pillar", "quartz_pillar", "quartz_pillar"};
    // Source IDs backed by the shipped FFD dependency. Other 26.3 flowers are not added here.
    private static final String[] FFD_FLOWERS = {"cornflower", "lily_of_the_valley", "wither_rose", "golden_dandelion",
            "flowering_azalea_leaves", "flowering_azalea", "spore_blossom", "pitcher_plant", "mangrove_propagule",
            "cherry_leaves", "pink_petals", "torchflower", "open_eyeblossom", "closed_eyeblossom", "cactus_flower"};
    private static final Set<String> FFD_ID_ALIASES = new LinkedHashSet<>(Arrays.asList(
            "bone_block", "netherite_block", "crimson_fungus", "warped_fungus", "crimson_nylium", "warped_nylium",
            "sweet_berry_bush", "cave_vines",
            "cave_vines_plant", "torchflower_crop", "pitcher_crop", "sculk_catalyst"));

    static {
        Collections.addAll(FFD_ID_ALIASES, FFD_FLOWERS);

        // Preserve each modern tag member so a world pack can select individual dyes.
        // In 1.12 the dye is stored in the tile entity and in the separate ItemBed's metadata.
        for (EnumDyeColor color : EnumDyeColor.values()) {
            ResourceLocation id = mc((color == EnumDyeColor.SILVER ? "light_gray" : color.getName()) + "_bed");
            BED_VARIANTS.put(id, color);
            BED_IDS[color.getMetadata()] = id;
        }
        BLOCK_TAGS.put(mc("beds"), Collections.unmodifiableSet(BED_VARIANTS.keySet()));
        // The pinned block and item tags share this order (expand small_flowers first).
        // Leave unavailable newer vanilla entries out, without aliasing them to different flowers.
        Set<ResourceLocation> smallFlowers = ids("dandelion", "open_eyeblossom");
        smallFlowers.addAll(ids(RED_FLOWERS));
        smallFlowers.addAll(ids("cornflower", "lily_of_the_valley", "wither_rose", "torchflower", "closed_eyeblossom", "golden_dandelion"));
        Set<ResourceLocation> allFlowers = new LinkedHashSet<>(smallFlowers);
        allFlowers.addAll(ids("sunflower", "lilac", "peony", "rose_bush", "pitcher_plant", "flowering_azalea_leaves", "flowering_azalea",
                "mangrove_propagule", "cherry_leaves", "pink_petals", "chorus_flower", "spore_blossom", "cactus_flower"));
        ITEM_TAGS.put(SMALL_FLOWERS, Collections.unmodifiableSet(smallFlowers));
        ITEM_TAGS.put(FLOWERS, Collections.unmodifiableSet(allFlowers));
        BLOCK_TAGS.put(SMALL_FLOWERS, ITEM_TAGS.get(SMALL_FLOWERS));
        BLOCK_TAGS.put(FLOWERS, ITEM_TAGS.get(FLOWERS));
        Set<ResourceLocation> crops = ids("beetroots", "carrots", "potatoes", "wheat", "melon_stem", "pumpkin_stem",
                "torchflower_crop", "pitcher_crop");
        BLOCK_TAGS.put(CROPS, Collections.unmodifiableSet(crops));
        Set<ResourceLocation> growables = new LinkedHashSet<>(crops);
        growables.addAll(NON_CROP_GROWABLES);
        BLOCK_TAGS.put(BEE_GROWABLES, Collections.unmodifiableSet(growables));
        for (String metal : new String[] {"diamond", "emerald", "gold", "iron", "lapis", "netherite", "redstone"}) {
            BLOCK_TAGS.put(new ResourceLocation("c", "storage_blocks/" + metal), ids(metal + "_block"));
        }
        // The fixed 26.3 runtime matches only the two small mushroom blocks for Slimy Bee.
        BLOCK_TAGS.put(new ResourceLocation("c", "mushrooms"), ids("brown_mushroom", "red_mushroom"));
        // The fixed 26.3 bee definitions still reference the old mushroom soil tag name.
        // Its replacement, overrides_mushroom_light_requirement, lists these exact substrates.
        Set<ResourceLocation> mushroomSoils = ids("mycelium", "podzol", "crimson_nylium", "warped_nylium");
        BLOCK_TAGS.put(MUSHROOM_LIGHT_OVERRIDE, mushroomSoils);
        BLOCK_TAGS.put(MUSHROOM_GROW_BLOCK, mushroomSoils);
        // The common quartz storage tag is missing in that runtime; use the actual storage block, not the ore.
        BLOCK_TAGS.put(new ResourceLocation("c", "storage_blocks/quartz"), ids("quartz_block"));
    }

    private LegacyBeeIngredients() {}

    static PreparedBlockTags prepareBlockTags(
            Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers) throws IOException {
        // Unrepresentable vanilla baseline entries are optional on 1.12.2. A world pack's required
        // entries, however, must bind to a real state. Keep flat names (e.g. poppy) distinct.
        Map<ResourceLocation, List<ResourceLocation>> baseline = new LinkedHashMap<>();
        Map<ResourceLocation, Boolean> available = new LinkedHashMap<>();
        BLOCK_TAGS.forEach((tag, members) -> {
            if (MUSHROOM_GROW_BLOCK.equals(tag)) return; // The world compatibility tag is a reference, not a second copy.
            List<ResourceLocation> present = new ArrayList<>();
            // The menu uses flattened defaults; keep nested world defaults as edges instead.
            for (ResourceLocation id : BEE_GROWABLES.equals(tag) ? NON_CROP_GROWABLES : members) {
                if (FLOWERS.equals(tag) && BLOCK_TAGS.get(SMALL_FLOWERS).contains(id)) continue;
                if (available.computeIfAbsent(id, key -> flowerDisplayState(key) != null)) present.add(id);
            }
            baseline.put(tag, present);
        });
        // The existing flower view validates all block-tag files, including ones only used by sculk.
        // Make the sculk dependencies/IDs visible to validation without changing the wire format.
        Set<ResourceLocation> flowerView = new LinkedHashSet<>(BLOCK_TAGS.keySet());
        flowerView.addAll(layers.keySet());
        Map<ResourceLocation, List<ResourceLocation>> references = new LinkedHashMap<>();
        references.put(BEE_GROWABLES, Collections.singletonList(CROPS));
        references.put(FLOWERS, Collections.singletonList(SMALL_FLOWERS));
        references.put(MUSHROOM_GROW_BLOCK, Collections.singletonList(MUSHROOM_LIGHT_OVERRIDE));
        LegacySculkSubstrates.Projector projector = new LegacySculkSubstrates.Projector();
        LegacySculkSubstrates.addDefaults(baseline, references, projector::supports);
        Predicate<ResourceLocation> flowerAvailable = id -> available.computeIfAbsent(id,
                key -> projector.isSculkAlias(key) || flowerDisplayState(key) != null);
        Map<ResourceLocation, Boolean> spawnAvailable = new HashMap<>();
        Map<ResourceLocation, Set<ResourceLocation>> spawnBlocks = LegacyTags.resolveWorld(layers, baseline, references,
                id -> flowerAvailable.test(id) || spawnAvailable.computeIfAbsent(id, key -> spawnBlockIdentity(key) != null)
                        ? id : null, resource -> false);
        // A location can meaningfully require air or another spawn-only identity. Keep those
        // IDs out of the pre-existing pollination/display view, including transitive references.
        Map<ResourceLocation, Set<ResourceLocation>> flowers = new LinkedHashMap<>();
        spawnBlocks.forEach((tag, members) -> {
            if (!flowerView.contains(tag)) return;
            Set<ResourceLocation> projected = new LinkedHashSet<>();
            for (ResourceLocation id : members) if (flowerAvailable.test(id)) projected.add(id);
            flowers.put(tag, Collections.unmodifiableSet(projected));
        });
        Set<ResourceLocation> sculk = LegacyTags.resolveMembership(LegacySculkSubstrates.TAG, layers, baseline, references,
                id -> projector.supports(id) ? id : null);
        return new PreparedBlockTags(Collections.unmodifiableMap(flowers), projector.freeze(sculk), spawnBlocks);
    }

    static final class PreparedBlockTags {
        final Map<ResourceLocation, Set<ResourceLocation>> flowers;
        final Predicate<IBlockState> sculk;
        final Map<ResourceLocation, Set<ResourceLocation>> spawnBlocks;

        private PreparedBlockTags(Map<ResourceLocation, Set<ResourceLocation>> flowers, Predicate<IBlockState> sculk,
                                  Map<ResourceLocation, Set<ResourceLocation>> spawnBlocks) {
            this.flowers = flowers;
            this.sculk = sculk;
            this.spawnBlocks = spawnBlocks;
        }
    }

    private static Map<ResourceLocation, Set<ResourceLocation>> flowerTags(IBlockAccess world) {
        // All production pollination calls pass a World. A logical client in an integrated game
        // must not pick up the server's global snapshot merely because it shares the JVM.
        return world instanceof World ? flowerTags(((World) world).isRemote) : BLOCK_TAGS;
    }

    private static Map<ResourceLocation, Set<ResourceLocation>> flowerTags(boolean client) {
        Map<ResourceLocation, Set<ResourceLocation>> active = BeeTraitRuntime.blockTags(client);
        return active == null ? BLOCK_TAGS : active;
    }

    public static boolean isVanillaFlower(IBlockAccess world, BlockPos pos) {
        return isFlower(flowerTags(world).getOrDefault(mc("flowers"), Collections.emptySet()), world, pos, world.getBlockState(pos));
    }

    public static boolean isFlower(BeeSelector selector, IBlockAccess world, BlockPos pos) {
        IBlockState state = world.getBlockState(pos);
        Block block = state.getBlock();
        int mask = selector.blockVariantMask(block.getRegistryName());
        if (mask != 0 && (mask & (1 << block.getMetaFromState(state))) != 0) return true;
        return isFlower(members(selector, flowerTags(world)), world, pos, state);
    }

    private static boolean isFlower(Set<ResourceLocation> accepted, IBlockAccess world, BlockPos pos, IBlockState state) {
        Block block = state.getBlock();
        if (block == Blocks.BED) {
            if (accepted.contains(LEGACY_BED)) return true;
            TileEntity tile = world.getTileEntity(pos);
            EnumDyeColor color = tile instanceof TileEntityBed ? ((TileEntityBed) tile).getColor() : EnumDyeColor.RED;
            return accepted.contains(BED_IDS[color.getMetadata()]);
        }
        ResourceLocation id = block.getRegistryName();
        if (block == Blocks.YELLOW_FLOWER) id = mc("dandelion");
        else if (block == Blocks.RED_FLOWER) id = mc(RED_FLOWERS[block.getMetaFromState(state)]);
        else if (block == Blocks.DOUBLE_PLANT) {
            int meta = state.getActualState(world, pos).getValue(BlockDoublePlant.VARIANT).getMeta();
            if (TALL_FLOWERS[meta].isEmpty()) return false;
            id = mc(TALL_FLOWERS[meta]);
        } else if (block == Blocks.DIRT) id = mc(DIRT_VARIANTS[block.getMetaFromState(state)]);
        else if (block == Blocks.QUARTZ_BLOCK) id = mc(QUARTZ_VARIANTS[block.getMetaFromState(state)]);
        else if (block == Blocks.MOB_SPAWNER) id = mc("spawner");
        else if (block == Blocks.FLOWING_WATER) id = mc("water");
        else if (block == Blocks.NETHER_WART) id = mc("nether_wart");
        else if (block == Blocks.BONE_BLOCK ) id = mc("bone_block");
        else if (accepted.contains(mc("netherite_block")) && block == FFDItems.effectiveBlock(FFDBlocks.NETHERITE_BLOCK)) {
            id = mc("netherite_block");
        }
        return id != null && contains(accepted, id);
    }

    /** Bundled fallback used by standalone recipe preparation and before a side has world data. */
    public static boolean isFeed(BeeSelector selector, ItemStack stack) {
        if (stack.isEmpty()) return false;
        for (ResourceLocation id : members(selector, ITEM_TAGS)) {
            if (LegacyItemIds.inputMatches(LegacyItemIds.resolveItem(id), stack)) return true;
        }
        return false;
    }

    public static boolean isFeed(BeeSelector selector, ItemStack stack, boolean client) {
        ResourceLocation tag = selector.tag().orElse(null);
        RecipeItemTags tags = tag == null ? null : BeeTraitRuntime.feedTags(client);
        return tags == null ? isFeed(selector, stack) : tags.matches(tag, stack);
    }

    /** Food in the connected server's resolved order, or in bundled order when offline. */
    public static List<ItemStack> feedDisplayItems(BeeSelector selector) {
        ResourceLocation tag = selector.tag().orElse(null);
        RecipeItemTags tags = tag == null ? null : BeeTraitRuntime.feedTags(true);
        List<ItemStack> stacks = new ArrayList<>();
        if (tags != null) {
            tags.displayStacksOrEmpty(tag).forEach(stack -> addFeedExample(stacks, stack));
        } else {
            for (ResourceLocation id : members(selector, ITEM_TAGS)) addFeedExample(stacks, LegacyItemIds.resolveItem(id));
        }
        return stacks;
    }

    private static void addFeedExample(List<ItemStack> stacks, ItemStack stack) {
        if (!stack.isEmpty() && stacks.stream().noneMatch(existing -> ItemStack.areItemStacksEqual(existing, stack))) stacks.add(stack);
    }

    static Set<ResourceLocation> flowerItemIds() { return ITEM_TAGS.get(FLOWERS); }

    static Set<ResourceLocation> smallFlowerItemIds() { return ITEM_TAGS.get(SMALL_FLOWERS); }

    /** Map flattened flowers and known, actually registered FFD equivalents to legacy stacks. */
    static ItemStack mappedBeeItem(ResourceLocation id) {
        if (!"minecraft".equals(id.getResourceDomain())) return ItemStack.EMPTY;
        String path = id.getResourcePath();
        if ("dandelion".equals(path)) return new ItemStack(Blocks.YELLOW_FLOWER);
        for (int i = 0; i < RED_FLOWERS.length; i++) {
            if (path.equals(RED_FLOWERS[i])) return new ItemStack(Blocks.RED_FLOWER, 1, i);
        }
        for (int i = 0; i < TALL_FLOWERS.length; i++) {
            if (path.equals(TALL_FLOWERS[i])) return new ItemStack(Blocks.DOUBLE_PLANT, 1, i);
        }
        if (!FFD_ID_ALIASES.contains(path)) return ItemStack.EMPTY;
        return feedReturn(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, path));
    }

    public static ItemStack feedReturn(ResourceLocation id) {
        Item item = ForgeRegistries.ITEMS.getValue(id);
        return item == null || item == Items.AIR ? ItemStack.EMPTY : new ItemStack(item);
    }

    /** Resolved 26.3 flower IDs for displays, from the connected server when available. */
    public static Set<ResourceLocation> flowerBlockIds(BeeSelector selector) {
        return Collections.unmodifiableSet(members(selector, flowerTags(true)));
    }

    /** Invert the pollination aliases to get one representative legacy state, without a world. */
    @Nullable
    public static IBlockState flowerDisplayState(ResourceLocation id) {
        int meta = LegacyItemIds.variant(id);
        if (meta >= 0) {
            Block target = ForgeRegistries.BLOCKS.getValue(LegacyItemIds.baseId(id));
            return target == null || target == Blocks.AIR || meta > 15 ? null : target.getStateFromMeta(meta);
        }
        String name = id.getResourcePath();
        boolean vanilla = "minecraft".equals(id.getResourceDomain());
        if (vanilla) {
            if (LEGACY_BED.equals(id) || BED_VARIANTS.containsKey(id)) return Blocks.BED.getDefaultState();
            if ("dandelion".equals(name)) return Blocks.YELLOW_FLOWER.getDefaultState();
            IBlockState variant = flattenedState(name, Blocks.RED_FLOWER, RED_FLOWERS);
            if (variant == null) variant = flattenedState(name, Blocks.DOUBLE_PLANT, TALL_FLOWERS);
            if (variant == null) variant = flattenedState(name, Blocks.DIRT, DIRT_VARIANTS);
            if (variant == null) variant = flattenedState(name, Blocks.QUARTZ_BLOCK, QUARTZ_VARIANTS);
            if (variant != null) return variant;
            if ("spawner".equals(name)) return Blocks.MOB_SPAWNER.getDefaultState();
            if ("netherite_block".equals(name)) {
                Block effective = FFDItems.effectiveBlock(FFDBlocks.NETHERITE_BLOCK);
                return effective == null || effective == Blocks.AIR ? null : effective.getDefaultState();
            }
        }
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        if ((block == null || block == Blocks.AIR) && vanilla && FFD_ID_ALIASES.contains(name)) {
            block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, name));
        }
        // These raw 1.12 IDs are normalized to different IDs by isFlower.
        if (block == null || block == Blocks.AIR || block == Blocks.YELLOW_FLOWER || block == Blocks.RED_FLOWER
                || block == Blocks.DOUBLE_PLANT || block == Blocks.MOB_SPAWNER || block == Blocks.FLOWING_WATER) return null;
        return block.getDefaultState();
    }

    @Nullable
    private static IBlockState flattenedState(String name, Block block, String[] variants) {
        for (int meta = 0; meta < variants.length; meta++) {
            if (!variants[meta].isEmpty() && variants[meta].equals(name)) return block.getStateFromMeta(meta);
        }
        return null;
    }

    /** A prepared block identity, separate from the flower display state and its item examples. */
    @FunctionalInterface
    public interface SpawnBlockIdentity {
        boolean matches(World world, BlockPos pos, IBlockState state);
    }

    /** Binds one exact native or projected block ID; unrepresentable IDs have no matcher. */
    @Nullable
    public static SpawnBlockIdentity spawnBlockIdentity(ResourceLocation id) {
        if ("minecraft".equals(id.getResourceDomain())) {
            String name = id.getResourcePath();
            // The terrain table binds the actual variant (e.g. DIRT variant=coarse_dirt,
            // STONE variant=stone), not a representative display state or the whole legacy block.
            LegacySculkSubstrates.Projector terrain = new LegacySculkSubstrates.Projector();
            if (terrain.isSculkAlias(id)) {
                Predicate<IBlockState> matches = terrain.freeze(Collections.singleton(id));
                return (world, pos, state) -> matches.test(state);
            }
            // These same-name registrations changed identity during flattening. Do not fall
            // through to the whole legacy Block when only one of its variants is the modern ID.
            switch (name) {
                case "snow": return spawnBlock(Blocks.SNOW_LAYER);
                case "snow_block": return spawnBlock(Blocks.SNOW);
                case "pumpkin": return registeredSpawnBlock(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, name));
                case "carved_pumpkin": return spawnBlock(Blocks.PUMPKIN);
                case "jack_o_lantern": return spawnBlock(Blocks.LIT_PUMPKIN);
                case "stone_slab": return null; // The old stone slab is the modern smooth stone slab.
                case "sponge": return spawnMeta(Blocks.SPONGE, 0);
                case "wet_sponge": return spawnMeta(Blocks.SPONGE, 1);
                case "prismarine": return spawnMeta(Blocks.PRISMARINE, 0);
                case "prismarine_bricks": return spawnMeta(Blocks.PRISMARINE, 1);
                case "dark_prismarine": return spawnMeta(Blocks.PRISMARINE, 2);
                case "cobblestone_wall": return spawnMeta(Blocks.COBBLESTONE_WALL, 0);
                case "mossy_cobblestone_wall": return spawnMeta(Blocks.COBBLESTONE_WALL, 1);
                case "anvil": case "chipped_anvil": case "damaged_anvil": {
                    int damage = "anvil".equals(name) ? 0 : "chipped_anvil".equals(name) ? 1 : 2;
                    return (world, pos, state) -> state.getBlock() == Blocks.ANVIL && state.getValue(BlockAnvil.DAMAGE) == damage;
                }
                case "cauldron": case "water_cauldron": {
                    boolean water = "water_cauldron".equals(name);
                    return (world, pos, state) -> state.getBlock() == Blocks.CAULDRON
                            && (state.getValue(BlockCauldron.LEVEL) > 0) == water;
                }
                case "torch": case "wall_torch": case "redstone_torch": case "redstone_wall_torch": {
                    boolean redstone = name.startsWith("redstone_");
                    boolean wall = name.contains("wall_");
                    return (world, pos, state) -> (redstone
                            ? state.getBlock() == Blocks.REDSTONE_TORCH || state.getBlock() == Blocks.UNLIT_REDSTONE_TORCH
                            : state.getBlock() == Blocks.TORCH) && (state.getValue(BlockTorch.FACING) != EnumFacing.UP) == wall;
                }
                case "brown_mushroom_block": case "red_mushroom_block": case "mushroom_stem": {
                    boolean stem = "mushroom_stem".equals(name);
                    Block cap = "brown_mushroom_block".equals(name) ? Blocks.BROWN_MUSHROOM_BLOCK : Blocks.RED_MUSHROOM_BLOCK;
                    return (world, pos, state) -> {
                        Block block = state.getBlock();
                        if (stem ? block != Blocks.BROWN_MUSHROOM_BLOCK && block != Blocks.RED_MUSHROOM_BLOCK : block != cap) return false;
                        int meta = block.getMetaFromState(state);
                        return (meta == 10 || meta == 15) == stem;
                    };
                }
                // The modern IDs combine old lit/powered/static and unlit/flowing registrations.
                case "water": return spawnBlock(Blocks.WATER, Blocks.FLOWING_WATER);
                case "lava": return spawnBlock(Blocks.LAVA, Blocks.FLOWING_LAVA);
                case "furnace": return spawnBlock(Blocks.FURNACE, Blocks.LIT_FURNACE);
                case "redstone_ore": return spawnBlock(Blocks.REDSTONE_ORE, Blocks.LIT_REDSTONE_ORE);
                case "redstone_lamp": return spawnBlock(Blocks.REDSTONE_LAMP, Blocks.LIT_REDSTONE_LAMP);
                case "repeater": return spawnBlock(Blocks.UNPOWERED_REPEATER, Blocks.POWERED_REPEATER);
                case "comparator": return spawnBlock(Blocks.UNPOWERED_COMPARATOR, Blocks.POWERED_COMPARATOR);
                case "daylight_detector": return spawnBlock(Blocks.DAYLIGHT_DETECTOR, Blocks.DAYLIGHT_DETECTOR_INVERTED);
                case "purpur_slab": return spawnBlock(Blocks.PURPUR_SLAB, Blocks.PURPUR_DOUBLE_SLAB);
                case "short_grass": return spawnMeta(Blocks.TALLGRASS, 1);
                case "fern": return spawnMeta(Blocks.TALLGRASS, 2);
                case "dead_bush": return spawnBlock(Blocks.DEADBUSH);
                case "sugar_cane": {
                    SpawnBlockIdentity exact = registeredSpawnBlock(id);
                    // 26.3 flattens native reeds to sugar_cane with all 16 ages unchanged.
                    return exact != null ? exact : registeredSpawnBlock(mc("reeds"));
                }
                case "dandelion": return spawnBlock(Blocks.YELLOW_FLOWER);
                case "spawner": return spawnBlock(Blocks.MOB_SPAWNER);
                case "flower_pot": return spawnFlowerPot(BlockFlowerPot.EnumFlowerType.EMPTY);
                case "melon_stem": return spawnStem(Blocks.MELON_STEM, Blocks.MELON_BLOCK, false);
                case "attached_melon_stem": return spawnStem(Blocks.MELON_STEM, Blocks.MELON_BLOCK, true);
                case "pumpkin_stem": return spawnStem(Blocks.PUMPKIN_STEM, Blocks.PUMPKIN, false);
                case "attached_pumpkin_stem": return spawnStem(Blocks.PUMPKIN_STEM, Blocks.PUMPKIN, true);
                case "netherite_block": {
                    Block effective = FFDItems.effectiveBlock(FFDBlocks.NETHERITE_BLOCK);
                    if (effective != null && effective != Blocks.AIR) return spawnBlock(effective);
                    break;
                }
                // These two non-flower double plants share the same upper-half representation.
                case "tall_grass": return spawnDoublePlant(2);
                case "large_fern": return spawnDoublePlant(3);
                // Verified same-ID 1.7.1 backports; never substitute a different block or an unregistered instance.
                case "honey_block": case "honeycomb_block":
                    return registeredSpawnBlock(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, name));
                default: break;
            }
            EnumDyeColor color = BED_VARIANTS.get(id);
            if (color != null) return (world, pos, state) -> {
                if (state.getBlock() != Blocks.BED) return false;
                TileEntity tile = world.getTileEntity(pos);
                return tile instanceof TileEntityBed && ((TileEntityBed) tile).getColor() == color;
            };
            SpawnBlockIdentity variant = spawnFlattened(name, Blocks.RED_FLOWER, RED_FLOWERS);
            if (variant != null) return variant;
            variant = spawnFlattened(name, Blocks.QUARTZ_BLOCK, QUARTZ_VARIANTS);
            if (variant != null) return variant;
            for (int meta = 0; meta < TALL_FLOWERS.length; meta++) {
                if (!TALL_FLOWERS[meta].isEmpty() && name.equals(TALL_FLOWERS[meta])) return spawnDoublePlant(meta);
            }
            if (name.startsWith("potted_")) {
                BlockFlowerPot.EnumFlowerType plant = pottedPlant(name.substring("potted_".length()));
                if (plant != null) return spawnFlowerPot(plant);
            }
            // Only an actual registration can be an identity fallback. In particular, a
            // pollination/JEI representative state is not a license to match all its variants.
            if (FFD_ID_ALIASES.contains(name) && !"netherite_block".equals(name)) {
                SpawnBlockIdentity vanilla = registeredSpawnBlock(id);
                if (vanilla != null) return vanilla;
                return registeredSpawnBlock(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, name));
            }
        }
        return registeredSpawnBlock(id);
    }

    @Nullable
    private static SpawnBlockIdentity spawnFlattened(String name, Block block, String[] idsByMeta) {
        for (String variant : idsByMeta) {
            if (!name.equals(variant)) continue;
            return (world, pos, state) -> {
                if (state.getBlock() != block) return false;
                int meta = block.getMetaFromState(state);
                return meta >= 0 && meta < idsByMeta.length && name.equals(idsByMeta[meta]);
            };
        }
        return null;
    }

    @Nullable
    private static BlockFlowerPot.EnumFlowerType pottedPlant(String name) {
        switch (name) {
            case "poppy": return BlockFlowerPot.EnumFlowerType.POPPY;
            case "azure_bluet": return BlockFlowerPot.EnumFlowerType.HOUSTONIA;
            case "red_mushroom": return BlockFlowerPot.EnumFlowerType.MUSHROOM_RED;
            case "brown_mushroom": return BlockFlowerPot.EnumFlowerType.MUSHROOM_BROWN;
            // These old contents use different names (or no plant), not additional modern IDs.
            case "rose": case "houstonia": case "mushroom_red": case "mushroom_brown": case "empty": return null;
            default:
                for (BlockFlowerPot.EnumFlowerType plant : BlockFlowerPot.EnumFlowerType.values()) {
                    if (name.equals(plant.getName())) return plant;
                }
                return null;
        }
    }

    private static SpawnBlockIdentity spawnFlowerPot(BlockFlowerPot.EnumFlowerType plant) {
        return (world, pos, state) -> {
            if (state.getBlock() != Blocks.FLOWER_POT) return false;
            if (plant != BlockFlowerPot.EnumFlowerType.EMPTY) {
                // Vanilla's actual state derives CONTENTS from this loaded cell's tile entity.
                return state.getActualState(world, pos).getValue(BlockFlowerPot.CONTENTS) == plant;
            }
            TileEntity tile = world.getTileEntity(pos);
            // An unrecognized plant (or a missing tile) is not proof of an empty pot.
            return tile instanceof TileEntityFlowerPot && ((TileEntityFlowerPot) tile).getFlowerItemStack().isEmpty();
        };
    }

    private static SpawnBlockIdentity spawnStem(Block stem, Block fruit, boolean attached) {
        return (world, pos, state) -> {
            if (state.getBlock() != stem) return false;
            if (state.getValue(BlockStem.AGE) < 7) return !attached;
            // 1.12 stores age, not an attached block ID. Its actual state is attached when
            // a mature stem finds its own fruit next to it. Do not read unloaded neighbors.
            boolean complete = true;
            for (EnumFacing facing : EnumFacing.Plane.HORIZONTAL) {
                BlockPos neighbor = pos.offset(facing);
                if (!world.isValid(neighbor) || !world.isBlockLoaded(neighbor)) complete = false;
                else if (world.getBlockState(neighbor).getBlock() == fruit) return attached;
            }
            return complete && !attached;
        };
    }

    private static SpawnBlockIdentity spawnBlock(Block... blocks) {
        return (world, pos, state) -> {
            for (Block block : blocks) if (state.getBlock() == block) return true;
            return false;
        };
    }

    private static SpawnBlockIdentity spawnMeta(Block block, int... metas) {
        return (world, pos, state) -> {
            if (state.getBlock() != block) return false;
            int meta = block.getMetaFromState(state);
            for (int accepted : metas) if (meta == accepted) return true;
            return false;
        };
    }

    private static SpawnBlockIdentity spawnDoublePlant(int meta) {
        return (world, pos, state) -> {
            if (state.getBlock() != Blocks.DOUBLE_PLANT) return false;
            // The upper half's raw metadata does not encode the species. Never load a missing
            // lower half or assume that the upper half is the default sunflower.
            if (state.getValue(BlockDoublePlant.HALF) == BlockDoublePlant.EnumBlockHalf.UPPER) {
                BlockPos lower = pos.down();
                if (!world.isValid(lower) || !world.isBlockLoaded(lower)) return false;
                state = world.getBlockState(lower);
                if (state.getBlock() != Blocks.DOUBLE_PLANT
                        || state.getValue(BlockDoublePlant.HALF) != BlockDoublePlant.EnumBlockHalf.LOWER) return false;
            }
            return state.getValue(BlockDoublePlant.VARIANT).getMeta() == meta;
        };
    }

    @Nullable
    private static SpawnBlockIdentity registeredSpawnBlock(ResourceLocation id) {
        // The defaulted block registry must not turn a missing ID into AIR. Literal air is valid.
        if (!ForgeRegistries.BLOCKS.containsKey(id)) return null;
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        return block == null || !id.equals(block.getRegistryName()) ? null : spawnBlock(block);
    }
    /** Usable item projections, without a world or any fake ingredient for unrepresentable blocks. */
    public static List<ItemStack> flowerDisplayItems(ResourceLocation id, IBlockState state) {
        Block block = state.getBlock();
        if (block == Blocks.BED) {
            EnumDyeColor color = BED_VARIANTS.get(id);
            if (color != null) return Collections.singletonList(bedStack(color));
            List<ItemStack> stacks = new ArrayList<>(BED_VARIANTS.size());
            for (EnumDyeColor dye : BED_VARIANTS.values()) stacks.add(bedStack(dye));
            return stacks;
        }
        ItemStack plantable = plantableFlowerItem(block);
        if (!plantable.isEmpty()) return Collections.singletonList(plantable);
        Item item = Item.getItemFromBlock(block);
        return item == Items.AIR ? Collections.emptyList() : Collections.singletonList(
                new ItemStack(item, 1, item.getHasSubtypes() ? block.getMetaFromState(state) : 0));
    }

    /** 26.3 links these sources to their seeds/produce; 1.12 and FFD register the items separately. */
    private static ItemStack plantableFlowerItem(Block block) {
        if (block == Blocks.NETHER_WART) return new ItemStack(Items.NETHER_WART);
        if (block == Blocks.BEETROOTS) return new ItemStack(Items.BEETROOT_SEEDS);
        if (block == Blocks.CARROTS) return new ItemStack(Items.CARROT);
        if (block == Blocks.POTATOES) return new ItemStack(Items.POTATO);
        if (block == Blocks.WHEAT) return new ItemStack(Items.WHEAT_SEEDS);
        if (block == Blocks.MELON_STEM) return new ItemStack(Items.MELON_SEEDS);
        if (block == Blocks.PUMPKIN_STEM) return new ItemStack(Items.PUMPKIN_SEEDS);
        ResourceLocation id = block.getRegistryName();
        if (id == null || !ResourcefulBees.FFD_MOD_ID.equals(id.getResourceDomain())) return ItemStack.EMPTY;
        switch (id.getResourcePath()) {
            case "torchflower_crop": return feedReturn(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "torchflower_seeds"));
            case "pitcher_crop": return feedReturn(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "pitcher_pod"));
            case "sweet_berry_bush": return feedReturn(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "sweet_berries"));
            case "cave_vines": return feedReturn(new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "glow_berries"));
            // The plant segment, unlike the vine tip, has no associated item in 26.3 either.
            default: return ItemStack.EMPTY;
        }
    }

    private static ItemStack bedStack(EnumDyeColor color) {
        return new ItemStack(Items.BED, 1, color.getMetadata());
    }

    public static boolean canResolveTag(ResourceLocation tag) { return !BLOCK_TAGS.getOrDefault(tag, Collections.emptySet()).isEmpty(); }

    private static Set<ResourceLocation> members(BeeSelector selector, Map<ResourceLocation, Set<ResourceLocation>> tags) {
        return selector.tag().map(tag -> tags.getOrDefault(tag, Collections.emptySet())).orElse(selector.ids());
    }

    private static boolean contains(Set<ResourceLocation> ids, ResourceLocation id) {
        if (ids.contains(id)) return true;
        String path = id.getResourcePath();
        boolean ffd = ResourcefulBees.FFD_MOD_ID.equals(id.getResourceDomain()) && FFD_ID_ALIASES.contains(path);
        return ffd && ids.contains(mc(path));
    }

    private static Set<ResourceLocation> ids(String... paths) {
        Set<ResourceLocation> set = new LinkedHashSet<>();
        for (String path : paths) if (!path.isEmpty()) set.add(mc(path));
        return set;
    }

    private static ResourceLocation mc(String path) { return new ResourceLocation("minecraft", path); }
}
