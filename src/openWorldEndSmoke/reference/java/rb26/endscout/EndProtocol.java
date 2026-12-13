package rb26.endscout;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Rebinds the runner-validated, exact protocol bytes in the launched JVM. */
record EndProtocol(JsonObject rules, String digest, long seed) {
    static EndProtocol read(Path game, String expected) throws IOException {
        byte[] bytes = Files.readAllBytes(game.resolve("protocol.json"));
        String actual = sha(bytes);
        if (!actual.equals(expected)) throw new IllegalStateException("Frozen End protocol SHA-256 mismatch");
        JsonObject rules = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        if (!"rb-end-scout-protocol/v1".equals(rules.get("schema").getAsString())) {
            throw new IllegalStateException("Wrong End protocol schema");
        }
        return new EndProtocol(rules, actual, integer(rules.getAsJsonObject("world").get("world_seed")));
    }

    static long integer(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()
                || !value.getAsString().matches("-?(0|[1-9][0-9]*)")) {
            throw new IllegalArgumentException("Expected an exact JSON integer: " + value);
        }
        return Long.parseLong(value.getAsString());
    }

    static boolean fits(int cx, int cz, int inner, int outer) {
        int x = 16 * cx, z = 16 * cz;
        return square(Math.max(x, -x - 15)) + square(Math.max(z, -z - 15)) >= square(inner)
                && square(Math.max(Math.abs(x), Math.abs(x + 15))) + square(Math.max(Math.abs(z), Math.abs(z + 15))) <= square(outer);
    }

    private static int square(int n) { return n * n; }

    static String sha(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException error) { throw new AssertionError(error); }
    }
}
