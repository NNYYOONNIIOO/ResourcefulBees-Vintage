package com.teamresourceful.resourcefulbees.smoke.openworldnether;

import java.io.File;
import java.io.IOException;
import java.net.JarURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;

/** Check the actual CodeSource against one exact, already verified, local staged JAR. */
final class StagedJarOrigin {
    static boolean matches(URL location, String binaryName, File canonicalJar) throws IOException, URISyntaxException {
        if (location == null || location.getQuery() != null || location.getRef() != null) return false;
        URL backing = location;
        if ("jar".equals(location.getProtocol())) {
            // LaunchWrapper 1.12 uses the resource URL, which can also end in the class entry.
            JarURLConnection jar = (JarURLConnection) location.openConnection();
            String entry = jar.getEntryName();
            if (entry != null && !entry.equals(binaryName.replace('.', '/') + ".class")) return false;
            backing = jar.getJarFileURL(); // Parse only: do not connect to or open any archive here.
        }
        if (!"file".equals(backing.getProtocol())) return false;
        URI path = backing.toURI();
        return !path.isOpaque() && path.getAuthority() == null && path.getQuery() == null && path.getFragment() == null
                && canonicalJar.equals(new File(path).getCanonicalFile());
    }

    private StagedJarOrigin() {}
}
