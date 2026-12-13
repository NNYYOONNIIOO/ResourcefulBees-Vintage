package com.teamresourceful.resourcefulbees.smoke.nextforge;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.CodeSource;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

import static com.teamresourceful.resourcefulbees.smoke.nextforge.NextRequest.require;

final class ScoutFiles {
    private static final LinkOption NO_FOLLOW = LinkOption.NOFOLLOW_LINKS;
    private static final int JAR_LIMIT = 256 * 1024 * 1024;

    static Path codeSource(Class<?> type) throws Exception {
        CodeSource source = type.getProtectionDomain().getCodeSource();
        require(source != null, "No loaded code source: " + type.getName());
        URL origin = source.getLocation();
        // LaunchWrapper can use the JAR entry URL rather than the outer JAR in its CodeSource.
        if ("jar".equals(origin.getProtocol())) origin = ((JarURLConnection) origin.openConnection()).getJarFileURL();
        require("file".equals(origin.getProtocol()), "Expected a local JAR source: " + type.getName());
        Path path = Paths.get(origin.toURI());
        require(path.isAbsolute() && path.equals(path.normalize())
                        && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".jar"),
                "Expected a stable local JAR source: " + type.getName());
        ordinaryFile(path, JAR_LIMIT);
        return path;
    }

    static void ordinaryDirectory(Path path) throws IOException {
        require(path.isAbsolute() && path.equals(path.normalize()), "Use a stable absolute directory: " + path);
        for (Path current = path; current != null; current = current.getParent()) {
            BasicFileAttributes attributes = Files.readAttributes(current, BasicFileAttributes.class, NO_FOLLOW);
            // Windows JDK 8 also reports non-symlink directory reparse points as isOther().
            require(attributes.isDirectory() && !attributes.isOther() && !attributes.isSymbolicLink(),
                    "Expected an ordinary directory: " + current);
        }
    }

    private static long ordinaryFile(Path path, int limit) throws IOException {
        ordinaryDirectory(path.getParent());
        BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, NO_FOLLOW);
        long size = attributes.size();
        require(attributes.isRegularFile() && !attributes.isOther() && !attributes.isSymbolicLink()
                        && size > 0 && size <= limit, "Invalid ordinary file or byte size: " + path);
        return size;
    }

    static byte[] readSmall(Path path, int limit) throws IOException {
        long size = ordinaryFile(path, limit);
        ByteArrayOutputStream raw = new ByteArrayOutputStream((int) size);
        try (InputStream file = Files.newInputStream(path, NO_FOLLOW)) {
            byte[] block = new byte[2048];
            int n;
            while ((n = file.read(block)) != -1) {
                require(raw.size() + n <= size, "Input grew during the read: " + path);
                raw.write(block, 0, n);
            }
        }
        require(raw.size() == size && ordinaryFile(path, limit) == size, "Input changed during the read: " + path);
        return raw.toByteArray();
    }

    static String checkJar(Path path, String expected) throws IOException {
        NextRequest.checkSha(expected);
        long size = ordinaryFile(path, JAR_LIMIT), count = 0;
        MessageDigest digest = digest();
        try (InputStream file = Files.newInputStream(path, NO_FOLLOW)) {
            byte[] block = new byte[64 * 1024];
            int n;
            while ((n = file.read(block)) != -1) {
                count += n;
                require(count <= size, "JAR grew during the read: " + path);
                digest.update(block, 0, n);
            }
        }
        require(count == size && ordinaryFile(path, JAR_LIMIT) == size, "JAR changed during the read: " + path);
        String actual = hex(digest.digest());
        require(actual.equals(expected), "Loaded JAR SHA-256 mismatch: " + path);
        return actual;
    }

    static void needAbsent(Path path) {
        require(Files.notExists(path, NO_FOLLOW), "Expected absent in a fresh profile: " + path);
    }

    static void writeNew(Path path, byte[] bytes, int limit) throws IOException {
        ordinaryDirectory(path.getParent());
        require(bytes.length > 0 && bytes.length <= limit, "Output byte limit: " + path);
        try (FileChannel file = FileChannel.open(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) file.write(buffer);
            file.force(true);
        }
        require(ordinaryFile(path, limit) == bytes.length, "Published file changed: " + path);
    }

    static MessageDigest digest() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static String sha256(byte[] raw) { return hex(digest().digest(raw)); }

    static String hex(byte[] raw) {
        StringBuilder text = new StringBuilder(raw.length * 2);
        for (byte value : raw) {
            text.append(Character.forDigit((value & 255) >> 4, 16));
            text.append(Character.forDigit(value & 15, 16));
        }
        return text.toString();
    }

    private ScoutFiles() {}
}
