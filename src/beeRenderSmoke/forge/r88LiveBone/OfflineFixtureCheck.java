package com.teamresourceful.resourcefulbees.client;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.client.resources.FileResourcePack;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.ZipFile;

/** Run the exact staged startup definitions and FileResourcePack through the real SRG decoder and baker without a client. */
public final class OfflineFixtureCheck {
    public static void main(String[] args) throws Exception {
        Bootstrap.register();
        Path profile = Paths.get(args[0]);
        BundledDefaults definitions = BundledDefaults.loadStartup(profile.resolve("config/resourcefulbees"), true, false, false);
        String[] ids = {"rb112_r88_live_base_bee", "rb112_r88_live_add_bee", "diamond_bee"};
        String[] targets = {null, "r88_live_crystals", "crystals"};
        LegacyBeeModel[] models = new LegacyBeeModel[ids.length];
        SimpleReloadableResourceManager resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        try (FileResourcePack bundled = new FileResourcePack(Paths.get(args[1]).toFile());
             FileResourcePack pack = new FileResourcePack(profile.resolve("resourcepacks/rb-r88-live-bone.zip").toFile())) {
            resources.reloadResources(Collections.singletonList(bundled));
            for (int i = 0; i < ids.length; i++) {
                BeeDefinition definition = BeeDefinition.load(definitions, new ResourceLocation("resourcefulbees", ids[i]));
                String target = targets[i];
                require(definition.model().equals(new ResourceLocation("resourcefulbees", "crystal"))
                        && definition.texture().equals("ores/diamond/diamond_bee"), ids[i] + ": different model or base");
                require(definition.layers().stream().filter(l -> l.effect() == BeeDefinition.Layer.Effect.ENCHANTED).count()
                        == (target == null ? 0 : 1), ids[i] + ": wrong number of enchanted layers");
                if (target != null) {
                    BeeDefinition.Layer layer = definition.layers().get(0);
                    require(target.equals(layer.bone()) && layer.texture().equals("ores/diamond/diamond_bee_glint"), ids[i] + ": wrong dispatch inputs");
                }
                require(definition.layers().stream().anyMatch(BeeDefinition.Layer::pollen), ids[i] + ": lost original pollen layer");
                models[i] = new LegacyBeeModel(definition.model(), definition.animation(),
                        target == null ? Collections.emptySet() : Collections.singleton(target), () -> resources);
            }
            String asset = "assets/resourcefulbees/geckolib/models/crystal.geo.json";
            byte[] originalGeometry = member(Paths.get(args[1]), asset);
            byte[] overrideGeometry = member(profile.resolve("resourcepacks/rb-r88-live-bone.zip"), asset);
            for (String phase : new String[]{"bundled", "enabled", "restored"}) {
                boolean enabled = phase.equals("enabled");
                if (!phase.equals("bundled")) resources.reloadResources(enabled ? Arrays.asList(bundled, pack) : Collections.singletonList(bundled));
                try (IResource geometry = resources.getResource(new ResourceLocation("resourcefulbees", "geckolib/models/crystal.geo.json"))) {
                    require(Arrays.equals(bytes(geometry.getInputStream()), enabled ? overrideGeometry : originalGeometry),
                            phase + ": wrong file bytes in resource lookup");
                }
                for (int i = 0; i < models.length; i++) {
                    LegacyBeeModel active = models[i].selectedGeometry();
                    require(enabled == (active != models[i]), phase + "/" + ids[i] + ": wrong baked model");
                    boolean added = active.hasReplacement("r88_live_crystals"), removed = active.hasReplacement("crystals");
                    require(added == (enabled && i == 1) && removed == (!enabled && i == 2), phase + "/" + ids[i] + ": wrong baked target");
                    System.out.println(phase + "/" + ids[i] + " override=" + enabled + " add=" + added + " stock=" + removed);
                }
            }
        }
    }

    private static byte[] member(Path jar, String name) throws Exception {
        try (ZipFile zip = new ZipFile(jar.toFile()); InputStream input = zip.getInputStream(zip.getEntry(name))) {
            return bytes(input);
        }
    }

    private static byte[] bytes(InputStream input) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] block = new byte[8192];
        for (int n; (n = input.read(block)) != -1;) out.write(block, 0, n);
        return out.toByteArray();
    }

    private static void require(boolean passed, String detail) {
        if (!passed) throw new AssertionError(detail);
    }
}
