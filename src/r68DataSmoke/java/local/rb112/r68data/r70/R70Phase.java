package local.rb112.r68data.r70;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.util.math.BlockPos;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.UUID;

/** Binds a reader started before world load to the very bytes left by the prior writer. */
public final class R70Phase {
    public static final String REQUEST = "r70-anvil-expected.json";
    public static final String REPLY = "r70-anvil-reader.json";
    public final JsonObject writer;
    public final JsonObject files;
    public final String requestSha;

    private R70Phase(JsonObject writer, JsonObject files, String requestSha) {
        this.writer = writer;
        this.files = files;
        this.requestSha = requestSha;
    }

    public static R70Phase prepare(Path file, Path world, String nonce) throws Exception {
        check(Files.isRegularFile(file) && !Files.isSymbolicLink(file) && Files.size(file) <= 16384,
                "Missing or invalid reader inputs");
        byte[] raw = Files.readAllBytes(file);
        JsonObject request = new JsonParser().parse(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
        check("rb-r70-anvil-request/v1".equals(request.get("schema").getAsString()) && nonce.equals(request.get("run").getAsString()),
                "Wrong reader request identity");
        JsonObject writer = request.getAsJsonObject("writer");
        UUID player = UUID.fromString(writer.get("player_uuid").getAsString());
        JsonArray coords = writer.getAsJsonArray("flow_pos");
        check(coords.size() == 3, "Expected one native Flow Hive location");
        BlockPos hive = new BlockPos(coords.get(0).getAsInt(), coords.get(1).getAsInt(), coords.get(2).getAsInt());
        String region = "region/r." + (hive.getX() >> 9) + "." + (hive.getZ() >> 9) + ".mca";
        JsonObject files = new JsonObject();
        for (String relative : new String[]{"level.dat", region, "advancements/" + player + ".json"}) {
            Path saved = world.resolve(relative);
            check(Files.isRegularFile(saved) && !Files.isSymbolicLink(saved) && Files.size(saved) > 0,
                    "Missing native input " + relative);
            files.addProperty(relative, digest(saved));
        }
        check(files.equals(request.getAsJsonObject("native_files")), "Native save differs from writer before world open");
        return new R70Phase(writer, files, hex(MessageDigest.getInstance("SHA-256").digest(raw)));
    }

    public static JsonArray position(BlockPos pos) {
        JsonArray value = new JsonArray();
        value.add(pos.getX()); value.add(pos.getY()); value.add(pos.getZ());
        return value;
    }

    private static String digest(Path file) throws Exception {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        try (InputStream stream = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            for (int n; (n = stream.read(buffer)) != -1;) sha.update(buffer, 0, n);
        }
        return hex(sha.digest());
    }

    private static String hex(byte[] value) {
        StringBuilder result = new StringBuilder(value.length * 2);
        for (byte b : value) {
            result.append(Character.forDigit((b >> 4) & 15, 16));
            result.append(Character.forDigit(b & 15, 16));
        }
        return result.toString();
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
