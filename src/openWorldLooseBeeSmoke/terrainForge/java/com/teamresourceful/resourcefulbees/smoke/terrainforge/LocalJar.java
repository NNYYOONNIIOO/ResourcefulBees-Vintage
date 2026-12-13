package com.teamresourceful.resourcefulbees.smoke.terrainforge;

import java.net.JarURLConnection;
import java.net.URL;
import java.nio.file.Path;
import java.nio.file.Paths;

import static com.teamresourceful.resourcefulbees.smoke.terrainforge.BlindTerrain.require;

final class LocalJar {
    static Path codeSource(Class<?> type) throws Exception {
        URL origin = type.getProtectionDomain().getCodeSource().getLocation();
        // LaunchWrapper's CodeSource can be the class resource URL inside the JAR.
        if ("jar".equals(origin.getProtocol())) origin = ((JarURLConnection) origin.openConnection()).getJarFileURL();
        require("file".equals(origin.getProtocol()), "Expected a local JAR for " + type.getName());
        return Paths.get(origin.toURI());
    }

    private LocalJar() {}
}
