package com.teamresourceful.resourcefulbees.smoke.growth;

import net.minecraftforge.fml.common.FMLLog;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Locale;

/** Probe-only transcript: the stock Forge console can render messages as %minecraftFormatting. */
public final class SculkGrowthEvidence {
    private SculkGrowthEvidence() {}

    public static void note(String kind, String format, Object... args) {
        String message = String.format(Locale.ROOT, format, args).replace('\t', ' ').replace('\r', ' ').replace('\n', ' ');
        try {
            Files.write(Paths.get("sculk-growth-evidence.tsv"), (kind + "\t" + message + "\n").getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not write Sculk probe evidence", e);
        }
        FMLLog.log.info("[sculk {}] {}", kind, message);
    }
}
