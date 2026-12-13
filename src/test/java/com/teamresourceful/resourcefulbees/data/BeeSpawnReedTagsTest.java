package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.teamresourceful.resourcefulbees.worldgen.BeeSpawnRules;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import org.junit.BeforeClass;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class BeeSpawnReedTagsTest {
    public static final String SHORE_PLANTS = "test:shore_plants";
    private static final String DIRECTORY = LegacyBeeIngredients.BLOCK_TAG_DIRECTORY;
    private static final ResourceLocation SUGAR_CANE = new ResourceLocation("minecraft:sugar_cane");

    @Rule public final TemporaryFolder scratch = new TemporaryFolder();

    @BeforeClass public static void bootstrap() throws ReflectiveOperationException {
        Bootstrap.register();
        // World tag preparation projects FFD's defaults. Mapped JUnit has no Forge tweaker
        // for FFD's literal SRG creative-tab lookup; install the mapping only during class init.
        String tabs = "net/minecraft/creativetab/CreativeTabs";
        FMLDeobfuscatingRemapper remapper = FMLDeobfuscatingRemapper.INSTANCE;
        Field classes = remapperField("classNameBiMap");
        Field fields = remapperField("fieldNameMaps");
        Field methods = remapperField("methodNameMaps");
        Object oldClasses = classes.get(remapper), oldFields = fields.get(remapper), oldMethods = methods.get(remapper);
        try {
            classes.set(remapper, ImmutableBiMap.of(tabs, tabs));
            fields.set(remapper, ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            methods.set(remapper, ImmutableMap.of());
            Class.forName(FFDBlocks.class.getName(), true, FFDBlocks.class.getClassLoader());
        } finally {
            classes.set(remapper, oldClasses);
            fields.set(remapper, oldFields);
            methods.set(remapper, oldMethods);
        }
    }

    private static Field remapperField(String name) throws ReflectiveOperationException {
        Field field = FMLDeobfuscatingRemapper.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    @Test public void requiredSugarCaneSurvivesNestedSpawnTagsButNotTheFlowerView() throws IOException {
        LegacyBeeIngredients.PreparedBlockTags tags = shoreBlockTags(scratch.newFolder("datapacks").toPath());
        for (String id : new String[] {"test:cane", SHORE_PLANTS}) {
            ResourceLocation tag = new ResourceLocation(id);
            assertEquals(Collections.singleton(SUGAR_CANE), tags.spawnBlocks.get(tag));
            assertEquals(Collections.emptySet(), tags.flowers.get(tag));
        }
        assertNull(LegacyBeeIngredients.flowerDisplayState(SUGAR_CANE));
    }

    @Test public void requiredUnmappedFireflyBushStillFailsTagPreparation() throws IOException {
        Path packs = scratch.newFolder("datapacks").toPath();
        Path tags = newBlockTagPack(packs);
        Files.write(tags.resolve("unmapped.json"), "{\"values\":[\"minecraft:firefly_bush\"]}".getBytes(UTF_8));
        IOException failure = assertThrows(IOException.class, () -> prepare(packs));
        assertTrue(failure.getMessage(), failure.getMessage().contains("minecraft:firefly_bush"));
    }

    // Shared with the candidate test so it consumes the world-pack projection, not a hand-built map.
    public static BeeSpawnRules.LocationTags prepareShoreLocationTags(Path packs) throws IOException, ReflectiveOperationException {
        bootstrap();
        return new BeeSpawnRules.LocationTags(shoreBlockTags(packs).spawnBlocks,
                Collections.emptyMap(), Collections.emptyMap());
    }

    private static LegacyBeeIngredients.PreparedBlockTags shoreBlockTags(Path packs) throws IOException {
        Path tags = newBlockTagPack(packs);
        Files.write(tags.resolve("cane.json"), ("{\"values\":[\"minecraft:sugar_cane\","
                + "{\"id\":\"minecraft:firefly_bush\",\"required\":false}]}").getBytes(UTF_8));
        Files.write(tags.resolve("shore_plants.json"), "{\"values\":[\"#test:cane\"]}".getBytes(UTF_8));
        return prepare(packs);
    }

    private static Path newBlockTagPack(Path packs) throws IOException {
        Path pack = packs.resolve("shore-blocks");
        Path tags = Files.createDirectories(pack.resolve("data/test/" + DIRECTORY));
        Files.write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":1,\"description\":\"R84 tags\"}}".getBytes(UTF_8));
        return tags;
    }

    private static LegacyBeeIngredients.PreparedBlockTags prepare(Path packs) throws IOException {
        return LegacyBeeIngredients.prepareBlockTags(LegacyDataPacks.scan(Collections.emptyList(), packs,
                Collections.singleton(DIRECTORY)).layers(DIRECTORY));
    }
}
