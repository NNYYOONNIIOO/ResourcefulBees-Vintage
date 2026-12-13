package com.teamresourceful.resourcefulbees.smoke.openworldend;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Protocol identity, checked before any world construction; no Minecraft dependency. */
final class EndScoutProtocol {
    static final String SHA_PROPERTY = "rb.endScout.protocolSha";
    private static final String PILOT_SHA = "fcc44c31fd51e1f86c102ea7e71bf918ea774c206ebf76440470d313ee714a9a";
    private static final String PILOT_SEED = "1313166164";
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");
    private static final Pattern SEED_TOKEN = Pattern.compile("\"world_seed\": (0|-?[1-9][0-9]{0,18})(?=,)");

    final String sha256;
    final long seed;

    private EndScoutProtocol(String sha256, long seed) {
        this.sha256 = sha256;
        this.seed = seed;
    }

    static EndScoutProtocol verify(byte[] bytes, String expectedSha) throws NoSuchAlgorithmException {
        String pin = expectedSha == null ? PILOT_SHA : expectedSha;
        require(SHA256.matcher(pin).matches() && sha(bytes).equals(pin), "Wrong frozen End protocol bytes or SHA-256");
        String text = new String(bytes, StandardCharsets.UTF_8);
        Matcher token = SEED_TOKEN.matcher(text);
        require(token.find(), "Expected an integer End world_seed");
        // Restoring just the seed must recover the exact frozen pilot. Neither a new digest nor a lenient JSON parser can change policy.
        String pilot = text.substring(0, token.start(1)) + PILOT_SEED + text.substring(token.end(1));
        require(sha(pilot.getBytes(StandardCharsets.UTF_8)).equals(PILOT_SHA), "End protocol differs from the pilot outside world_seed");
        return new EndScoutProtocol(pin, Long.parseLong(token.group(1)));
    }

    static String sha(byte[] bytes) throws NoSuchAlgorithmException {
        StringBuilder out = new StringBuilder(64);
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
            out.append(Character.forDigit((b >>> 4) & 15, 16));
            out.append(Character.forDigit(b & 15, 16));
        }
        return out.toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalArgumentException(message);
    }
}
