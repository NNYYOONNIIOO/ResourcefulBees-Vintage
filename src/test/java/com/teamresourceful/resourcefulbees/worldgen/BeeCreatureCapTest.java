package com.teamresourceful.resourcefulbees.worldgen;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.init.Bootstrap;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.Arrays;

import static org.junit.Assert.assertEquals;

public class BeeCreatureCapTest {
    private static EnumCreatureType resourceful;
    private static BeeDefinition coal;

    @BeforeClass public static void bootstrap() throws Exception {
        Bootstrap.register();
        resourceful = Arrays.stream(EnumCreatureType.values())
                .filter(type -> type.name().equals("RESOURCEFULBEES_BEE"))
                .findFirst().orElseGet(BeeNaturalSpawns::createCategory);
        coal = BeeDefinition.load(BundledDefaults.load(false, false),
                new ResourceLocation("resourcefulbees", "coal_bee"));
    }

    @Test public void cowAndNativeFfdBeeStillCountAsCreatures() {
        World world = new PopulationWorld();
        world.loadedEntityList.add(new EntityCow(world));
        assertCounts(world, 1, 1, 0, 0);
        world.loadedEntityList.add(new EntityBee(world));
        assertCounts(world, 2, 2, 0, 0);
    }

    @Test public void resourcefulBeesDoNotSpendTheVanillaSpawnBudget() {
        World world = new PopulationWorld();
        for (int i = 0; i < 8; i++) world.loadedEntityList.add(new EntityCow(world));
        world.loadedEntityList.add(new EntityBee(world));
        world.loadedEntityList.add(bee(world));
        world.loadedEntityList.add(bee(world));
        // Nine native creatures must stay below the ten-creature budget; do not change the cap itself.
        assertCounts(world, 9, 11, 2, 2);
    }

    @Test public void persistentResourcefulBeeRemainsInUnfilteredCountsOnly() {
        World world = new PopulationWorld();
        EntityResourcefulBee bee = bee(world);
        bee.enablePersistence();
        world.loadedEntityList.add(bee);
        assertCounts(world, 0, 1, 0, 1);
    }

    private static EntityResourcefulBee bee(World world) {
        return new EntityResourcefulBee(world, coal) {};
    }

    private static void assertCounts(World world, int nativeSpawn, int nativeAll, int rbSpawn, int rbAll) {
        assertEquals("unfiltered CREATURE count", nativeAll, world.countEntities(EnumCreatureType.CREATURE, false));
        assertEquals("unfiltered Resourceful Bees count", rbAll, world.countEntities(resourceful, false));
        assertEquals("Resourceful Bees spawn count", rbSpawn, world.countEntities(resourceful, true));
        assertEquals("CREATURE spawn count", nativeSpawn, world.countEntities(EnumCreatureType.CREATURE, true));
    }

    private static final class PopulationWorld extends World {
        PopulationWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.DEFAULT), "bee-creature-cap"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("Counting must not request chunks"); }
    }
}
