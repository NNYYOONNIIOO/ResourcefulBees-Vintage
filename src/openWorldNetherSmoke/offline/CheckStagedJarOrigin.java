package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import java.io.File;
import java.net.URL;

/** No game or JAR content needed: exercise the location formats and fail-closed comparison. */
public final class CheckStagedJarOrigin {
    public static void main(String[] args) throws Exception {
        String name = "xy177.farmersfuturedelight.common.world.nether.ChunkGeneratorNether";
        String entry = name.replace('.', '/') + ".class";
        File staged = new File("staged mods #100%", "farmers-future-delight-9983436.jar").getCanonicalFile();
        URL file = staged.toURI().toURL();
        String root = "jar:" + file + "!/";
        URL other = new File("other mods", staged.getName()).toURI().toURL();
        check(true, file, name, staged);
        check(true, new URL(root), name, staged);
        check(true, new URL(root + entry), name, staged);
        check(false, new URL("jar:" + other + "!/" + entry), name, staged);
        check(false, new URL(root + "other/ChunkGeneratorNether.class"), name, staged);
        check(false, new URL(root + "nested.jar!/" + entry), name, staged);
        check(false, new URL(root + entry + "#extra"), name, staged);
        check(false, new URL("jar:https://example.invalid/" + staged.getName() + "!/" + entry), name, staged);
        check(false, new URL("file://example.invalid/" + staged.getName()), name, staged);
        check(false, null, name, staged);
        System.out.println("PASS: staged CodeSource accepts file and LaunchWrapper JAR URLs, rejects foreign sources");
    }

    private static void check(boolean expected, URL source, String type, File staged) throws Exception {
        if (StagedJarOrigin.matches(source, type, staged) != expected) {
            throw new AssertionError("Unexpected staged JAR identity for " + source);
        }
    }
}
