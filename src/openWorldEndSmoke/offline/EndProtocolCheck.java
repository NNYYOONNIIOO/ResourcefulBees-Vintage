package com.teamresourceful.resourcefulbees.smoke.openworldend;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/** Same frozen input bytes as the runner, without a game classpath or world. */
public final class EndProtocolCheck {
    public static void main(String[] args) throws Exception {
        Path sources = Paths.get(args[0]);
        byte[] pilot = Files.readAllBytes(sources.resolve("protocol.json"));
        EndScoutProtocol legacy = EndScoutProtocol.verify(pilot, null);
        check(legacy.seed == 1313166164L && legacy.sha256.equals(EndScoutProtocol.sha(pilot)));

        long[] seeds = {0L, -7046029254386353131L};
        String[] pins = {
                "022bf992b8cd90735255dc9c6b49c6d7f6e54ea2a3f5703fd77d7feabf6ff148",
                "4de06383b6c91254332b252a8d123a12fe4e523e65914b53ba331721bc8fea59"
        };
        for (int i = 0; i < seeds.length; i++) {
            byte[] raw = Files.readAllBytes(sources.resolve("protocol-seed-" + seeds[i] + ".json"));
            EndScoutProtocol protocol = EndScoutProtocol.verify(raw, pins[i]);
            check(protocol.seed == seeds[i] && protocol.sha256.equals(pins[i]));
            reject(raw, null);
            reject(raw, pins[1 - i]);
        }
        String original = new String(pilot, StandardCharsets.UTF_8);
        for (String token : new String[]{"true", "\"0\"", "0.0", "1e0", "00", "9223372036854775808", "-9223372036854775809"}) {
            byte[] bad = original.replace("1313166164", token).getBytes(StandardCharsets.UTF_8);
            reject(bad, EndScoutProtocol.sha(bad));
        }
        for (String changed : new String[]{
                original.replace("\"structures\": true", "\"structures\": false"),
                original.replace("\"world_seed\": 1313166164,", "\"world_seed\": 1313166164, \"world_seed\": 0,"),
                original.replace("\n", "\r\n")}) {
            byte[] bad = changed.getBytes(StandardCharsets.UTF_8);
            reject(bad, EndScoutProtocol.sha(bad));
        }
        System.out.println("PASS: Pilot fallback and both pre-frozen End seeds; bad pins, seed tokens and policy edits rejected.");
    }

    private static void reject(byte[] data, String pin) throws Exception {
        try {
            EndScoutProtocol.verify(data, pin);
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Unexpected End protocol acceptance");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("End protocol identity differs");
    }
}
