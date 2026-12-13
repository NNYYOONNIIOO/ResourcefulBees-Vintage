import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import net.minecraft.client.resources.sounds.Sound;
import net.minecraft.client.resources.sounds.SoundEventRegistration;
import net.minecraft.client.resources.sounds.SoundEventRegistrationSerializer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** Runs the pinned vanilla client's sound deserializer and range calculation, not its audio output. */
public class PollinationSoundRangeReference {
    private static final String CLIENT = "4508d006323f24fa02876310c192d739af56516eb259000ac50f0909a68c9a2d";
    private static final String ASSET_INDEX = "e787e8afd149a4cefa89d341b91f5aed8f5d93a0";
    private static final String EVENT = "entity.bee.pollinate";
    private static final Gson JSON = new GsonBuilder()
            .registerTypeAdapter(SoundEventRegistration.class, new SoundEventRegistrationSerializer())
            .setPrettyPrinting().create();

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Expected the installed 26.3 assets directory");
        Path assets = Path.of(args[0]);
        Path client = Path.of(Sound.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        require(CLIENT.equals(hash(client, "SHA-256")), "Expected the pinned 26.3 client");
        Path index = assets.resolve("indexes/34.json");
        require(ASSET_INDEX.equals(hash(index, "SHA-1")), "Expected the pinned 26.3 assets index");
        JsonObject objects = read(index).getAsJsonObject("objects");
        String soundDefinitions = assetHash(objects, "minecraft/sounds.json");
        var event = JSON.fromJson(read(object(assets, soundDefinitions)).get(EVENT), SoundEventRegistration.class);
        require(event != null && event.getSounds().size() == 4, "Missing the official four-clip pollination event");

        List<Clip> clips = new ArrayList<>();
        for (Sound sound : event.getSounds()) {
            var id = sound.getLocation();
            require(sound.getType() == Sound.Type.FILE && id.getNamespace().equals("minecraft"), "Unexpected clip binding");
            String hash = assetHash(objects, "minecraft/sounds/" + id.getPath() + ".ogg");
            object(assets, hash);
            require(sound.getAttenuationDistance(1F) == 12F && sound.getAttenuationDistance(.5F) == 12F
                    && sound.getAttenuationDistance(2F) == 24F, "Unexpected vanilla range for " + id);
            clips.add(new Clip(id.toString(), hash, sound.getAttenuationDistance(), sound.getAttenuationDistance(.5F),
                    sound.getAttenuationDistance(1F), sound.getAttenuationDistance(2F)));
        }
        System.out.println(JSON.toJson(new Witness(CLIENT, ASSET_INDEX, soundDefinitions, EVENT, event.getSubtitle(), clips)));
    }

    private static String assetHash(JsonObject index, String path) {
        return index.getAsJsonObject(path).get("hash").getAsString();
    }

    private static Path object(Path assets, String hash) throws Exception {
        require(hash.matches("[0-9a-f]{40}"), "Malformed object hash");
        Path file = assets.resolve("objects").resolve(hash.substring(0, 2)).resolve(hash);
        require(hash.equals(hash(file, "SHA-1")), "Unexpected bytes for " + file.getFileName());
        return file;
    }

    private static JsonObject read(Path path) throws IOException {
        return JSON.fromJson(Files.readString(path), JsonObject.class);
    }

    private static String hash(Path file, String algorithm) throws Exception {
        var digest = MessageDigest.getInstance(algorithm);
        try (var stream = Files.newInputStream(file)) {
            byte[] buffer = new byte[65536];
            for (int n; (n = stream.read(buffer)) != -1;) digest.update(buffer, 0, n);
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }

    private record Clip(String id, String oggSha1, int parsedRange, float halfVolume, float eventVolume, float doubleVolume) {}
    private record Witness(String clientSha256, String assetIndexSha1, String soundsJsonSha1,
                           String event, String subtitle, List<Clip> clips) {}
}
