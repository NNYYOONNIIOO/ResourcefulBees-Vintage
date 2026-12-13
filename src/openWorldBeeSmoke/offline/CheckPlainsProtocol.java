package com.teamresourceful.resourcefulbees.smoke.openworldbee;

import java.io.File;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;

/** Exercises the actual probe's input gate without invoking LaunchWrapper, FML, or world creation. */
public final class CheckPlainsProtocol {
    private static int rejected;

    public static void main(String[] args) throws Exception {
        byte[][] protocols = new byte[3][];
        for (int i = 0; i < protocols.length; i++) {
            String seed = args[2 * i], sha = args[2 * i + 1];
            protocols[i] = Files.readAllBytes(Paths.get("protocol-" + i + ".json"));
            SurveyPlan.Protocol proof = SurveyPlan.bindProtocol(seed, sha, protocols[i]);
            if (proof.seed != Long.parseLong(seed) || !proof.digest.equals(sha)) throw new AssertionError("Wrong bound identity");
        }
        reject(args[2], args[5], protocols[1]);          // Wrong pair.
        reject(args[4], args[5], protocols[1]);          // Right pair, wrong staged bytes.
        reject("-0", args[3], protocols[1]);             // Noncanonical decimal.
        reject(null, args[3], protocols[1]);
        reject(args[2], null, protocols[1]);
        byte[] changed = new String(protocols[1], StandardCharsets.ISO_8859_1).replace("\"draw_count\": 128", "\"draw_count\": 127")
                .getBytes(StandardCharsets.ISO_8859_1);
        if (Arrays.equals(changed, protocols[1])) throw new AssertionError("Budget negative control did not change bytes");
        reject(args[2], args[3], changed);
        reject(args[2], SurveyPlan.sha(changed), changed);
        System.out.println("PASS: Forge Plains probe input gate, 3 accepted and " + rejected + " rejected (standalone JVM)");
        File staged = new File("staged mods #", "resourcefulbees-port.jar").getCanonicalFile();
        URL file = staged.toURI().toURL();
        String type = "com.teamresourceful.resourcefulbees.worldgen.NaturalBeeNests$WorldTerrain";
        checkOrigin(file, type, staged, true);
        checkOrigin(new URL("jar:" + file + "!/"), type, staged, true);
        checkOrigin(new URL("jar:" + file + "!/" + type.replace('.', '/') + ".class"), type, staged, true);
        checkOrigin(new URL("jar:" + file + "!/worldgen/NaturalBeeNests.class"), type, staged, false);
        checkOrigin(new File(staged.getParentFile(), "other.jar").toURI().toURL(), type, staged, false);
        checkOrigin(new URL(file + "#wrong"), type, staged, false);
        checkOrigin(null, type, staged, false);
        System.out.println("PASS: staged class origin requires exact local file/entry; 3 accepted and 4 rejected");
    }

    private static void checkOrigin(URL source, String type, File staged, boolean expected) throws Exception {
        if (OpenWorldBeeProbe.stagedOriginMatches(source, type, staged) != expected) {
            throw new AssertionError("Unexpected CodeSource result for " + source);
        }
    }

    private static void reject(String seed, String sha, byte[] bytes) {
        try {
            SurveyPlan.bindProtocol(seed, sha, bytes);
        } catch (IllegalStateException | IllegalArgumentException expected) {
            rejected++;
            return;
        }
        throw new AssertionError("Unpinned input accepted: " + seed + " / " + sha);
    }
}
