package com.teamresourceful.resourcefulbees.centrifuge;

import com.teamresourceful.resourcefulbees.data.*;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class MysticPackTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    @Test public void pack() throws Exception {
        Path root = Paths.get("mystic-star/config/resourcefulbees");
        Path test = tmp.newFolder().toPath();
        for (String kind : Arrays.asList("bees", "honeycombs")) {
            Path dest = Files.createDirectories(test.resolve(kind).resolve("mystic"));
            try (DirectoryStream<Path> files = Files.newDirectoryStream(root.resolve(kind).resolve("mystic"))) {
                for (Path file : files) Files.copy(file, dest.resolve(file.getFileName()));
            }
        }
        BundledDefaults defs = BundledDefaults.loadStartup(test, true, false, false);
        Set<ResourceLocation> combs = new HashSet<>();
        for (ResourceLocation key : defs.ids(BundledDefaults.Kind.HONEYCOMB))
            for (CombVariation v : CombVariation.load(defs,key)) combs.add(v.id());
        Set<ResourceLocation> bees = defs.ids(BundledDefaults.Kind.BEE);
        assertEquals(51, bees.size());
        int hybrids = 0;
        for (ResourceLocation key : bees) {
            BeeDefinition bee = BeeDefinition.load(defs,key);
            if (!bee.texture().startsWith("mystic/")) continue;
            assertTrue(combs.contains(bee.honeycomb().get()));
            assertFalse(bee.layers().isEmpty());
            assertTrue(Files.isRegularFile(Paths.get("mystic-star/resources/resourcefulbees/geckolib/models/",
                    bee.model().getResourcePath()+".geo.json")));
            BeeDefinition.Family f = bee.families().get(0);
            assertTrue(bees.contains(f.first()) && bees.contains(f.second()));
            if (!f.first().equals(f.second())) hybrids++;
            if (key.getResourcePath().equals("infinity_bee")) assertTrue(bee.layers().get(0).color().animated());
        }
        assertEquals(8,hybrids);
        Map<String,Map<ResourceLocation,LegacyDataPacks.Resource>> pack = LegacyDataPacks.load(
                Collections.singletonList(root.resolve("pack")),test.resolve("world"),"recipe","neoforge/biome_modifier");
        assertEquals(18,pack.get("neoforge/biome_modifier").size());
        assertTrue(pack.get("recipe").isEmpty());
        Set<ResourceLocation> ids = new HashSet<>();
        String script = String.join("\n", Files.readAllLines(Paths.get("mystic-star/scripts/ResourcefulBees/Centrifuge.zs")));
        for (String line : script.split(";")) {
            if (!line.trim().startsWith("ResourcefulBees.addRecipe(")) continue;
            ResourceLocation id = new ResourceLocation(line.split("\"")[1]);
            assertTrue(ids.add(id));
            String body = line.substring(line.indexOf('{'), line.lastIndexOf('}') + 1);
            assertTrue(CentrifugeRecipe.decode(id, new com.google.gson.JsonParser().parse(body).getAsJsonObject(),
                    200,20).hasItemOutputs());
        }
        assertEquals(52, ids.size());
    }
}
