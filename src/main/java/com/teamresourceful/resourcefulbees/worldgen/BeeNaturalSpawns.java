package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Blocks;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderEnd;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.util.EnumHelper;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.living.LivingSpawnEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Keeps fixed native defaults and overlays a logical server's custom resource-bee pools at Forge's spawn-list hook. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeNaturalSpawns {
    private static final ResourceLocation FFD_SOUL_FIRE = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "soul_fire");
    private static final ResourceLocation FFD_POWDER_SNOW = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "powder_snow");
    private static final ResourceLocation FFD_SWEET_BERRY_BUSH = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "sweet_berry_bush");
    private static final ResourceLocation FFD_WITHER_ROSE = new ResourceLocation(ResourcefulBees.FFD_MOD_ID, "wither_rose");
    private static EnumCreatureType creatureType;
    @Nullable private static volatile Published published;

    private BeeNaturalSpawns() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void registerSpawns(RegistryEvent.Register<EntityEntry> event) {
        if (creatureType != null) return;
        Map<ResourceLocation, Class<? extends EntityLiving>> types = new LinkedHashMap<>();
        for (DefaultBeeSpawns.Rule rule : DefaultBeeSpawns.activeRules(DefaultBeeSpawns.catalogRareMask())) {
            if (!BeeContent.isDefined(rule.species)) continue;
            EntityEntry entity = event.getRegistry().getValue(rule.species);
            if (entity == null || !EntityResourcefulBee.class.isAssignableFrom(entity.getEntityClass())) {
                throw new IllegalStateException("Missing registered worldgen bee " + rule.species);
            }
            types.put(rule.species, entity.getEntityClass().asSubclass(EntityLiving.class));
        }
        creatureType = createCategory();
        install(creatureType, ForgeRegistries.BIOMES, types);
    }

    public static void publish(MinecraftServer server, BeeSpawnRules rules) { published = new Published(server, rules); }

    public static void clearWorldRules() { published = null; }

    @Nullable
    static BeeSpawnRules rulesFor(World world) {
        Published active = published;
        return active != null && !world.isRemote && active.server == world.getMinecraftServer() ? active.rules : null;
    }

    private static final class Published {
        final MinecraftServer server;
        final BeeSpawnRules rules;

        Published(MinecraftServer server, BeeSpawnRules rules) {
            this.server = server;
            this.rules = rules;
        }
    }

    // Called only by the existing server-side locator. It reads the same biome projection as the spawner.
    static List<Biome.SpawnListEntry> entries(Biome biome) {
        if (creatureType == null) return Collections.emptyList();
        List<Biome.SpawnListEntry> nativeRows = biome.getSpawnableList(creatureType);
        Published active = published;
        if (active == null || !active.rules.pool(biome.getRegistryName()).changesDefaults) return nativeRows;
        List<Biome.SpawnListEntry> result = new ArrayList<>(nativeRows);
        overlay(result, active.rules, biome.getRegistryName());
        return result;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void potentialSpawns(WorldEvent.PotentialSpawns event) {
        if (!isLooseBeeCategory(event.getType())) return;
        World world = event.getWorld();
        BeeSpawnRules rules = rulesFor(world);
        if (rules == null || !rules.changesPools || !world.isBlockLoaded(event.getPos())) return;
        Biome biome = LegacyBeeBiomes.biomeAt(world, event.getPos());
        overlay(event.getList(), rules, biome.getRegistryName());
    }

    static void overlay(List<Biome.SpawnListEntry> rows, BeeSpawnRules rules, @Nullable ResourceLocation biome) {
        BeeSpawnRules.Pool pool = rules.pool(biome);
        if (!pool.changesDefaults) return;
        // PotentialSpawns provides a modifiable copy. Never put world resources in shared Biome registries,
        // or let another Forge listener mutate the rows kept for a subsequent query or nest.
        int insertion = rows.size();
        for (int i = rows.size() - 1; i >= 0; --i) {
            if (rows.get(i) instanceof SpawnEntry) {
                rows.remove(i);
                insertion = i;
            }
        }
        for (BeeSpawnRules.Row row : pool.rows) {
            rows.add(insertion++, new SpawnEntry(rules.type(row.species), row.weight, row.min, row.max, row.uniform));
        }
    }

    static boolean isLooseBeeCategory(EnumCreatureType category) {
        return creatureType != null && category == creatureType;
    }

    static EnumCreatureType createCategory() {
        // The 26.3 category's maximum is 20, friendly=true and persistent=false. Do not add bees to CREATURE.
        return EnumHelper.addCreatureType("RESOURCEFULBEES_BEE", EntityResourcefulBee.class, 20, Material.AIR, true, false);
    }

    static void install(EnumCreatureType category, Iterable<Biome> biomes, Map<ResourceLocation, Class<? extends EntityLiving>> types) {
        int optional = DefaultBeeSpawns.rareMask(types::containsKey);
        for (Biome biome : biomes) {
            LegacyBeeBiomes.Habitat habitat = LegacyBeeBiomes.find(biome.getRegistryName());
            for (DefaultBeeSpawns.Rule rule : DefaultBeeSpawns.pool(habitat, optional)) {
                Class<? extends EntityLiving> type = types.get(rule.species);
                if (type != null) installDefault(biome.getSpawnableList(category), type, rule);
            }
        }
    }

    private static void installDefault(List<Biome.SpawnListEntry> entries,
            Class<? extends EntityLiving> type, DefaultBeeSpawns.Rule rule) {
        // Keep EntityRegistry.addSpawn's in-place update and idempotence for an existing row.
        for (Biome.SpawnListEntry entry : entries) {
            if (entry.entityClass == type) {
                entry.itemWeight = rule.weight;
                entry.minGroupCount = rule.minCount;
                entry.maxGroupCount = rule.maxCount;
                return;
            }
        }
        entries.add(new SpawnEntry(type, rule));
    }

    // Forge validates each subsequent attempt with List.contains on the destination biome's list.
    // Match 26.3 SpawnerData (species and count, not selection weight), only against our own rows.
    // Each biome still owns its mutable entry; sharing a single entry would leak per-biome edits.
    static final class SpawnEntry extends Biome.SpawnListEntry {
        final boolean uniform;

        SpawnEntry(Class<? extends EntityLiving> type, DefaultBeeSpawns.Rule rule) {
            this(type, rule.weight, rule.minCount, rule.maxCount, rule.minCount != rule.maxCount);
        }

        SpawnEntry(Class<? extends EntityLiving> type, int weight, int min, int max, boolean uniform) {
            super(type, weight, min, max);
            this.uniform = uniform;
        }

        @Override public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof SpawnEntry)) return false;
            SpawnEntry row = (SpawnEntry) other;
            return entityClass == row.entityClass && minGroupCount == row.minGroupCount
                    && maxGroupCount == row.maxGroupCount && uniform == row.uniform;
        }

        @Override public int hashCode() {
            return ((System.identityHashCode(entityClass) * 31 + minGroupCount) * 31 + maxGroupCount) * 31 + (uniform ? 1 : 0);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void checkSpawn(LivingSpawnEvent.CheckSpawn event) {
        if (creatureType == null || event.isSpawner() || event.getResult() != Event.Result.DEFAULT
                || !(event.getEntityLiving() instanceof EntityResourcefulBee) || event.getWorld().isRemote) return;
        EntityResourcefulBee bee = (EntityResourcefulBee) event.getEntityLiving();
        World world = event.getWorld();
        BlockPos pos = new BlockPos(bee);
        if (!world.isBlockLoaded(pos)) return;
        Biome biome = LegacyBeeBiomes.biomeAt(world, pos);
        ResourceLocation biomeId = biome.getRegistryName();
        ResourceLocation species = bee.definition().id();
        LegacyBeeBiomes.Habitat habitat = LegacyBeeBiomes.find(biomeId);
        BeeSpawnRules rules = rulesFor(world);
        BeeSpawnPosition predicate;
        if (rules != null) {
            if (!rules.pool(biomeId).contains(species)) return;
            predicate = rules.position(species);
        } else {
            DefaultBeeSpawns.Rule rule = ruleAt(habitat, species);
            if (rule == null) return;
            predicate = rule.maxLight < 15 ? BeeSpawnPosition.maximumLight(rule.maxLight) : null;
        }
        // Use the entity-wide predicate instead of 1.12 EntityAnimal's inherited grass/light test.
        // The donor's custom bee types are not fire-immune, regardless of individual effects.
        boolean eligible = world.getBlockState(pos.down()).getBlock() != Blocks.MAGMA
                && (predicate == null || predicate.matches(world, pos, biome));
        if (eligible) {
            Block head = world.getBlockState(pos.up()).getBlock();
            // 26.3 ON_GROUND tests both cells for dangerous blocks that can pass the 1.12 Forge precheck.
            eligible = !isSpawnHazard(world.getBlockState(pos).getBlock()) && !isSpawnHazard(head);
            if (eligible && habitat != null && habitat.region == LegacyBeeBiomes.Region.END) {
                // A legacy chorus flower isn't a normal cube, but 26.3 rejects its full head-cell shape.
                eligible = head != Blocks.CHORUS_FLOWER;
            }
        }
        event.setResult(eligible && bee.isNotColliding() ? Event.Result.ALLOW : Event.Result.DENY);
    }

    private static boolean isSpawnHazard(Block block) {
        if (block == Blocks.FIRE) return true;
        ResourceLocation id = block.getRegistryName();
        return FFD_SOUL_FIRE.equals(id) || FFD_POWDER_SNOW.equals(id) || FFD_SWEET_BERRY_BUSH.equals(id)
                || FFD_WITHER_ROSE.equals(id);
    }

    static boolean hasDirectNativeEndSky(World world, BlockPos pos) {
        if (world.provider.getClass() != WorldProviderEnd.class || world.provider.getDimension() != 1
                || world.provider.hasSkyLight() || world.isOutsideBuildHeight(pos)) return false;
        Chunk chunk = world.getChunkProvider().getLoadedChunk(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || chunk.isEmpty()) return false;
        // The fixed 26.3 End has gameplay skylight despite its zero visual sky-light factor.
        // An all-air column proves raw light 15; do not infer partial or lateral light from the legacy height map.
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        int top = chunk.getTopFilledSegment() + 15;
        for (int y = pos.getY(); y <= top; y++) {
            if (chunk.getBlockState(cursor.setPos(pos.getX(), y, pos.getZ())).getBlock() != Blocks.AIR) return false;
        }
        return true;
    }

    @Nullable
    static DefaultBeeSpawns.Rule ruleAt(@Nullable LegacyBeeBiomes.Habitat habitat, ResourceLocation species) {
        for (DefaultBeeSpawns.Rule rule : DefaultBeeSpawns.pool(habitat)) if (rule.species.equals(species)) return rule;
        return null;
    }
}
