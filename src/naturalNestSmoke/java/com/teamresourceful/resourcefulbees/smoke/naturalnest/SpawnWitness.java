package com.teamresourceful.resourcefulbees.smoke.naturalnest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntitySpawnPlacementRegistry;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.init.Biomes;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.WorldEntitySpawner;
import net.minecraft.world.WorldServer;
import net.minecraft.world.biome.Biome;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.eventhandler.Event;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.teamresourceful.resourcefulbees.smoke.naturalnest.NaturalNestProbe.require;
import static com.teamresourceful.resourcefulbees.smoke.naturalnest.NestFixtures.beeId;

/** Observe the installed category through actual chunk-generator resolution and the Forge spawn hook. */
final class SpawnWitness {
    private static final String LAND = "coal beeper diamond dungeon iron lapis redstone rgbee skeleton zombee";

    private SpawnWitness() {}

    static JsonObject tables(WorldServer over, List<NestFixtures> surfaces, WorldServer nether, NestFixtures netherCase,
                             WorldServer end, NestFixtures endCase) {
        EnumCreatureType category = EnumCreatureType.valueOf("RESOURCEFULBEES_BEE");
        require(category.getMaxNumberOfCreature() == 20 && category.getPeacefulCreature() && !category.getAnimal()
                && category.getCreatureClass() == EntityResourcefulBee.class, "Wrong installed creature category");
        BlockPos plains = surface(surfaces, "flat-natural"), ocean = surface(surfaces, "empty-ocean-pool");
        BlockPos netherOrigin = netherCase.site.down(netherCase.site.getY());
        JsonObject result = new JsonObject();
        result.addProperty("category_cap", category.getMaxNumberOfCreature());
        result.add("plains", throughWorld(over, category, plains, LAND));
        result.add("ocean", throughWorld(over, category, ocean, ""));
        result.add("end", throughWorld(end, category, endCase.site, "ender"));
        result.add("nether_origin", throughWorld(nether, category, netherOrigin, NestFixtures.netherPool(netherCase.biome)));
        result.add("nether_placement", throughWorld(nether, category, netherCase.site, NestFixtures.netherPool(netherCase.nestBiome)));
        // These rows are checked in the actual Forge registry, not used to choose a fixture site.
        verifyNoVanillaRows(Biomes.MUSHROOM_ISLAND.getSpawnableList(EnumCreatureType.CREATURE));
        result.add("mushroom_island", rows(Biomes.MUSHROOM_ISLAND.getSpawnableList(category),
                LAND + " brown_mushroom red_mushroom abbee kitten oreo yeti"));
        return result;
    }

    private static BlockPos surface(List<NestFixtures> fixtures, String name) {
        return fixtures.stream().filter(f -> name.equals(f.name)).findFirst().get().site;
    }

    private static JsonArray throughWorld(WorldServer world, EnumCreatureType category, BlockPos pos, String expected) {
        verifyNoVanillaRows(world.getChunkProvider().getPossibleCreatures(EnumCreatureType.CREATURE, pos));
        return rows(world.getChunkProvider().getPossibleCreatures(category, pos), expected);
    }

    private static void verifyNoVanillaRows(List<Biome.SpawnListEntry> entries) {
        require(entries.stream().noneMatch(e -> EntityResourcefulBee.class.isAssignableFrom(e.entityClass)),
                "Resourceful Bee leaked into vanilla CREATURE: " + entries);
    }

    private static JsonArray rows(List<Biome.SpawnListEntry> entries, String expected) {
        Map<String, Biome.SpawnListEntry> actual = new TreeMap<>();
        for (Biome.SpawnListEntry entry : entries) {
            require(EntityResourcefulBee.class.isAssignableFrom(entry.entityClass) && EntityList.getKey(entry.entityClass) != null,
                    "Unregistered or foreign species in Resourceful Bees category: " + entry);
            require(actual.put(EntityList.getKey(entry.entityClass).toString(), entry) == null, "Duplicate spawn entry " + entry);
        }
        String[] species = expected.isEmpty() ? new String[0] : expected.split(" ");
        require(actual.size() == species.length, "Expected " + expected + ", got " + actual.keySet());
        for (String bee : species) {
            Biome.SpawnListEntry entry = actual.get(beeId(bee).toString());
            boolean rare = "abbee".equals(bee) || "kitten".equals(bee) || "oreo".equals(bee) || "yeti".equals(bee);
            require(entry != null && entry.itemWeight == (rare ? 3 : 8) && entry.minGroupCount == 1
                    && entry.maxGroupCount == (rare || "dungeon".equals(bee) ? 1 : 3), "Wrong spawn fields for " + bee + ": " + entry);
        }
        JsonArray out = new JsonArray();
        actual.forEach((id, entry) -> out.add(id + ":" + entry.itemWeight + ":" + entry.minGroupCount + ":" + entry.maxGroupCount));
        return out;
    }

    static void lightGate(WorldServer world, BlockPos prepared, JsonObject proof) {
        Entity entity = EntityList.createEntityByIDFromName(beeId("ender"), world);
        require(entity instanceof EntityResourcefulBee, "Missing registered Ender bee");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        float x = prepared.getX() + 0.5F, y = prepared.getY(), z = prepared.getZ() + 0.5F;
        bee.setLocationAndAngles(x, y, z, 0, 0);
        BlockPos pos = new BlockPos(bee); // Same coordinates read by BeeNaturalSpawns.checkSpawn.
        JsonObject cell = new JsonObject();
        proof.add("ender_spawn_cell", cell);
        cell.add("pos", NestFixtures.pos(pos));
        cell.addProperty("generator", world.getChunkProvider().chunkGenerator.getClass().getName());
        cell.addProperty("loaded", world.isBlockLoaded(pos));
        cell.addProperty("species", bee.definition().id().toString());
        require(pos.equals(prepared) && world.isBlockLoaded(pos) && beeId("ender").equals(bee.definition().id()),
                "Wrong entity coordinates/species for End spawn fixture: " + cell);

        cell.addProperty("biome", world.getBiome(pos).getRegistryName().toString());
        cell.addProperty("feet", world.getBlockState(pos).getBlock().getRegistryName().toString());
        cell.addProperty("head", world.getBlockState(pos.up()).getBlock().getRegistryName().toString());
        cell.addProperty("substrate", world.getBlockState(pos.down()).getBlock().getRegistryName().toString());
        boolean liquid = world.containsAnyLiquid(bee.getEntityBoundingBox()), collisionFree = bee.isNotColliding();
        cell.addProperty("liquid", liquid);
        cell.addProperty("collision_free", collisionFree);
        EntityLiving.SpawnPlacementType placement = EntitySpawnPlacementRegistry.getPlacementForEntity(bee.getClass());
        boolean placementOk = WorldEntitySpawner.canCreatureTypeSpawnAtLocation(placement, world, pos);
        cell.addProperty("placement", placement.name());
        cell.addProperty("placement_ok", placementOk);
        require(world.getBiome(pos) == Biomes.SKY && world.isAirBlock(pos) && world.isAirBlock(pos.up())
                && world.getBlockState(pos.down()).getBlock() == Blocks.END_STONE && !liquid && collisionFree
                && placement == EntityLiving.SpawnPlacementType.ON_GROUND && placementOk, "Invalid End spawn cell: " + cell);

        EnumCreatureType category = EnumCreatureType.valueOf("RESOURCEFULBEES_BEE");
        List<Biome.SpawnListEntry> entries = world.getChunkProvider().getPossibleCreatures(category, pos);
        cell.add("generator_rows", rows(entries, "ender"));
        boolean eligible = world.canCreatureTypeSpawnHere(category, entries.get(0), pos);
        cell.addProperty("generator_eligible", eligible);
        require(eligible, "End spawn row rejected by the generator/list precheck: " + cell);

        JsonObject verdicts = new JsonObject(), samples = new JsonObject();
        proof.add("ender_light_gate", verdicts);
        cell.add("light_samples", samples);
        int old = world.getLightFor(EnumSkyBlock.BLOCK, pos);
        try {
            for (int light : new int[]{7, 8}) {
                world.setLightFor(EnumSkyBlock.BLOCK, pos, light);
                String key = Integer.toString(light);
                JsonObject sample = new JsonObject();
                samples.add(key, sample);
                int block = world.getLightFor(EnumSkyBlock.BLOCK, pos), effective = world.getLight(pos, false);
                sample.addProperty("block", block);
                sample.addProperty("sky", world.getLightFor(EnumSkyBlock.SKY, pos));
                sample.addProperty("effective", effective);
                require(block == light && effective == light, "Unable to set actual End light " + light + ": " + cell);
                // Forge 2859's five-arg overload marks CheckSpawn as a spawner event. The actual
                // natural WorldEntitySpawner uses the six-arg false overload. Never insert the bee.
                Event.Result result = ForgeEventFactory.canEntitySpawn(bee, world, x, y, z, false);
                verdicts.addProperty(key, result.name());
                FMLLog.log.info("[natural nest] Ender natural spawn at light {}: {} ({})", light, result, cell);
                require(result == (light == 7 ? Event.Result.ALLOW : Event.Result.DENY),
                        "Ender natural spawn at light " + light + ": " + result + " " + cell);
                if (light == 7) {
                    Event.Result spawner = ForgeEventFactory.canEntitySpawn(bee, world, x, y, z, true);
                    cell.addProperty("spawner_control_at_7", spawner.name());
                    require(spawner == Event.Result.DEFAULT, "Ender spawner control should stay DEFAULT: " + cell);
                }
            }
        } finally {
            world.setLightFor(EnumSkyBlock.BLOCK, pos, old);
        }
    }

    static void noLooseBees(WorldServer world) {
        require(world.loadedEntityList.stream().noneMatch(EntityResourcefulBee.class::isInstance),
                "A Resourceful Bee was inserted as a loose entity during population or reopen");
    }
}
