package com.teamresourceful.resourcefulbees.data;

import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.FluidRegistry;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class SpawnFluidTagsTest {
    private static final ResourceLocation HONEY = new ResourceLocation("c", "honey");
    private static final ResourceLocation WATER = new ResourceLocation("minecraft:water");
    private static final ResourceLocation FLOWING = new ResourceLocation("minecraft:flowing_water");
    private static final ResourceLocation EMPTY = new ResourceLocation("minecraft:empty");

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void worldTagRetainsModernIdentitiesButMakesNoForgeEmptyFluid() throws IOException {
        Map<ResourceLocation, Set<ResourceLocation>> ids = ids("[\"#minecraft:water\",\"minecraft:empty\"]");
        assertEquals(new LinkedHashSet<>(Arrays.asList(WATER, FLOWING, EMPTY)), ids.get(HONEY));
        assertEquals(Collections.singleton(FluidRegistry.WATER), MachineRecipeRuntime.machineFluidTags(ids).get(HONEY));
    }

    @Test public void emptyOnlyTagDoesNotPermitTankInsertion() throws IOException {
        Map<ResourceLocation, Set<ResourceLocation>> ids = ids("[\"minecraft:empty\"]");
        assertEquals(Collections.singleton(EMPTY), ids.get(HONEY));
        assertTrue(MachineRecipeRuntime.machineFluidTags(ids).get(HONEY).isEmpty());
    }

    @Test public void spawnProjectionAppliesHighPriorityRemovalAfterNestedExpansionAndPreservesRecipeView()
            throws IOException {
        Path packs = scratch.newFolder("nested-fluid-remove").toPath();
        Path low = Files.createDirectory(packs.resolve("10-low"));
        Path high = Files.createDirectory(packs.resolve("20-high"));
        metadata(low);
        metadata(high);
        tag(low, new ResourceLocation("test", "streams"), "{\"values\":[\"minecraft:water\"]}");
        tag(low, new ResourceLocation("test", "all_water"), "{\"values\":[\"#test:streams\"]}");
        tag(high, new ResourceLocation("test", "all_water"), "{\"values\":[],\"remove\":[\"minecraft:water\"]}");
        LegacyDataPacks.Snapshot resources = LegacyDataPacks.scan(Collections.emptyList(), packs,
                Collections.singleton(MachineRecipeRuntime.FLUID_TAGS));
        Map<ResourceLocation, List<LegacyDataPacks.Resource>> layers = resources.layers(MachineRecipeRuntime.FLUID_TAGS);
        ResourceLocation allWater = new ResourceLocation("test", "all_water");

        assertEquals(Collections.singleton(WATER), MachineRecipeRuntime.prepareFluidTagIds(layers).get(allWater));
        assertTrue(MachineRecipeRuntime.prepareSpawnFluidTagIds(layers).get(allWater).isEmpty());
    }

    private static void metadata(Path pack) throws IOException {
        Files.write(pack.resolve("pack.mcmeta"),
                "{\"pack\":{\"pack_format\":15,\"description\":\"fluid tag fixture\"}}"
                        .getBytes(StandardCharsets.UTF_8));
    }

    private static void tag(Path pack, ResourceLocation id, String json) throws IOException {
        Path file = pack.resolve("data").resolve(id.getResourceDomain()).resolve("tags/fluid")
                .resolve(id.getResourcePath() + ".json");
        Files.createDirectories(file.getParent());
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
    }

    private Map<ResourceLocation, Set<ResourceLocation>> ids(String values) throws IOException {
        Path packs = scratch.newFolder().toPath();
        Path pack = Files.createDirectory(packs.resolve("fixture"));
        Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":15,\"description\":\"fixture\"}}".getBytes(StandardCharsets.UTF_8));
        Path tag = pack.resolve("data/c/tags/fluid/honey.json");
        Files.createDirectories(tag.getParent());
        Files.write(tag, ("{\"replace\":true,\"values\":" + values + "}").getBytes(StandardCharsets.UTF_8));
        LegacyDataPacks.Snapshot resources = LegacyDataPacks.scan(Collections.emptyList(), packs,
                Collections.singleton(MachineRecipeRuntime.FLUID_TAGS));
        return MachineRecipeRuntime.prepareFluidTagIds(resources.layers(MachineRecipeRuntime.FLUID_TAGS));
    }
}
