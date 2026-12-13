package com.teamresourceful.resourcefulbees.client.jei;

import com.google.common.io.ByteStreams;
import com.google.common.io.CharSource;
import net.minecraftforge.fml.common.asm.transformers.AccessTransformer;
import net.minecraftforge.fml.common.asm.transformers.EventSubscriptionTransformer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Objects;

/** Reproduce only the launch transformations the headless JEI fixture exercises. */
public final class HeadlessForgeClasses {
    private static final String INGREDIENT = "net.minecraft.item.crafting.Ingredient";

    public static void main(String[] args) throws IOException {
        Path output = Paths.get(args[0]);
        String rule = "public " + INGREDIENT + " field_193371_b";
        String at = new String(resource("META-INF/jei_at.cfg"), StandardCharsets.UTF_8);
        if (!at.contains(rule + " # matchingStacks")) throw new AssertionError("Missing fixed JEI Ingredient access rule");
        // Translate that one SRG member to its name in the fixed mapped Forge jar.
        FixtureAccess access = new FixtureAccess(rule.replace("field_193371_b", "matchingStacks"));
        write(output, INGREDIENT, access.transform(INGREDIENT, INGREDIENT, classData(INGREDIENT)));

        EventSubscriptionTransformer events = new EventSubscriptionTransformer();
        for (String event : new String[]{"mezz.jei.startup.PlayerJoinedWorldEvent", "mezz.jei.config.EditModeToggleEvent"}) {
            write(output, event, events.transform(event, event, classData(event)));
        }
    }

    private static byte[] classData(String name) throws IOException { return resource(name.replace('.', '/') + ".class"); }

    private static byte[] resource(String path) throws IOException {
        try (InputStream source = Objects.requireNonNull(HeadlessForgeClasses.class.getClassLoader().getResourceAsStream(path), path)) {
            return ByteStreams.toByteArray(source);
        }
    }

    private static void write(Path root, String name, byte[] data) throws IOException {
        Path dest = root.resolve(name.replace('.', '/') + ".class");
        Files.createDirectories(dest.getParent());
        Files.write(dest, data);
    }

    private static final class FixtureAccess extends AccessTransformer {
        FixtureAccess(String rule) throws IOException {
            super();
            processATFile(CharSource.wrap(rule));
        }
    }
}
