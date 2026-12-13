package local.rb112.beerender;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;

import java.io.IOException;
import java.io.Reader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/** The headless, test-only wire contract shared with run-display-matrix.py. */
public final class BeeDisplayPlan {
    public static final String FILE_NAME = "bee-display-plan.json";
    public static final String UV_CONTROL = "wrong_uv";
    // Bump with the runner whenever the staged plan or its observation contract changes incompatibly.
    private static final String PROTOCOL = "rb112-bee-display-plan/v1";
    private static final String MOD = "resourcefulbees:";
    private static final String IRON_ID = MOD + "iron_bee";
    private static final String SCHEMA = "BEE_DISPLAY_PLAN_SCHEMA";
    private static final Pattern ID = Pattern.compile(MOD + "[a-z0-9_]+");
    private static final String STEM = "[a-z0-9_-]+(?:/[a-z0-9_-]+)*";
    private static final Pattern TEXTURE = Pattern.compile(STEM);
    private static final Pattern LOCATION = Pattern.compile(MOD + STEM);
    private static final Pattern GROUP = Pattern.compile("default|developer|supporter");
    private static final Pattern VARIANT = Pattern.compile("calm|angry|nectar|baby|stung|" + UV_CONTROL);
    private static final Pattern COLOR = Pattern.compile("#[a-fA-F0-9]{6}|rainbow");

    private final Set<String> registeredIds;
    public final Set<String> watchedTextures;
    public final List<Bee> bees;
    public final int rows;

    private BeeDisplayPlan(Set<String> registeredIds, Set<String> watchedTextures, List<Bee> bees, int rows) {
        this.registeredIds = Collections.unmodifiableSet(registeredIds);
        this.watchedTextures = Collections.unmodifiableSet(watchedTextures);
        this.bees = Collections.unmodifiableList(bees);
        this.rows = rows;
    }

    public static final class Bee {
        public final String species, jarColor, eggColor;
        public final List<String> variants;

        private Bee(String id, String jarColor, String eggColor, Set<String> variants) {
            this.species = id.substring(MOD.length());
            this.jarColor = jarColor;
            this.eggColor = eggColor;
            this.variants = Collections.unmodifiableList(new ArrayList<>(variants));
        }
    }

    public static final class InvalidPlan extends IOException {
        private InvalidPlan(String code, String path, String detail, Throwable cause) {
            super(code + " " + path + ": " + detail, cause);
        }
    }

    public static BeeDisplayPlan read(Path file) throws IOException {
        try (Reader source = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return parse(source);
        } catch (InvalidPlan failure) {
            throw failure;
        } catch (IOException failure) {
            throw new InvalidPlan("BEE_DISPLAY_PLAN_IO", "$", "cannot read " + FILE_NAME, failure);
        }
    }

    public void verifyRegistered(Set<String> actual) throws InvalidPlan {
        if (registeredIds.equals(actual)) return;
        Set<String> missing = new TreeSet<>(registeredIds), extra = new TreeSet<>(actual);
        missing.removeAll(actual);
        extra.removeAll(registeredIds);
        throw new InvalidPlan("BEE_DISPLAY_PLAN_CATALOG", "$.registered_ids",
                "unexpected active registry: missing=" + missing + " extra=" + extra, null);
    }

    static BeeDisplayPlan parse(Reader source) throws InvalidPlan {
        JsonReader reader = new JsonReader(source);
        JsonObject root;
        try {
            root = object(decode(reader, "$", 0), "$");
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IOException("more than one JSON document");
        } catch (InvalidPlan failure) {
            throw failure;
        } catch (IOException | IllegalStateException | NumberFormatException failure) {
            throw new InvalidPlan("BEE_DISPLAY_PLAN_JSON", reader.getPath(), "invalid JSON", failure);
        }
        if (!isString(root.get("protocol")) || !PROTOCOL.equals(root.get("protocol").getAsString())) {
            throw new InvalidPlan("BEE_DISPLAY_PLAN_PROTOCOL", "$.protocol",
                    "expected " + PROTOCOL + "; rebuild the probe and regenerate the plan together", null);
        }
        Set<String> registered = values(root, "$", "registered_ids", ID);
        Set<String> watched = values(root, "$", "watched_textures", TEXTURE);
        JsonArray entries = array(root, "bees", "$", true);
        List<Bee> bees = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        int rows = 0;
        for (int i = 0; i < entries.size(); i++) {
            String path = "$.bees[" + i + "]";
            JsonObject entry = object(entries.get(i), path);
            String id = text(entry.get("id"), path + ".id", ID);
            check(registered.contains(id), path + ".id", "not in $.registered_ids: " + id);
            check(seen.add(id), path + ".id", "duplicate bee: " + id);
            text(entry.get("group"), path + ".group", GROUP);
            text(entry.get("model"), path + ".model", LOCATION);
            text(entry.get("animation"), path + ".animation", LOCATION);
            JsonElement size = entry.get("size");
            check(size != null && size.isJsonPrimitive() && size.getAsJsonPrimitive().isNumber()
                    && size.getAsDouble() > 0 && Double.isFinite(size.getAsDouble()), path + ".size", "expected a positive finite number");
            JsonElement timed = entry.get("time_dependent");
            check(timed != null && timed.isJsonPrimitive() && timed.getAsJsonPrimitive().isBoolean(),
                    path + ".time_dependent", "expected a boolean");
            for (String key : new String[]{"calm", "angry"}) {
                String stem = text(entry.get(key), path + "." + key, TEXTURE);
                check(watched.contains(stem), path + "." + key, "not in $.watched_textures: " + stem);
            }
            boolean pollen = false;
            for (String key : new String[]{"always", "pollen"}) {
                JsonArray layers = array(entry, key, path, false);
                if ("pollen".equals(key)) pollen = layers.size() != 0;
                for (int layer = 0; layer < layers.size(); layer++) {
                    String layerPath = path + "." + key + "[" + layer + "]";
                    String stem = text(layers.get(layer), layerPath, TEXTURE);
                    check(watched.contains(stem), layerPath, "not in $.watched_textures: " + stem);
                }
            }
            Set<String> variants = values(entry, path, "variants", VARIANT);
            String cases = path + ".variants";
            check("calm".equals(variants.iterator().next()) && variants.contains("angry"), cases, "expected calm first and an angry case");
            check(variants.contains("nectar") == pollen, cases, "nectar case must match the pollen layers");
            check(variants.contains(UV_CONTROL) == IRON_ID.equals(id), cases, "wrong_uv must occur only on the Iron control");
            bees.add(new Bee(id, text(entry.get("jar_color"), path + ".jar_color", COLOR),
                    text(entry.get("egg_color"), path + ".egg_color", COLOR), variants));
            rows += variants.size();
            check(rows <= 128, "$.bees", "too many rows for the contact sheet");
        }
        check(seen.contains(IRON_ID), "$.bees", "missing Iron UV control");
        return new BeeDisplayPlan(registered, watched, bees, rows);
    }

    // Gson's JsonParser is lenient and silently overwrites a repeated key; neither is desirable here.
    private static JsonElement decode(JsonReader reader, String path, int depth) throws IOException {
        check(depth <= 8, path, "JSON nesting is too deep");
        switch (reader.peek()) {
            case BEGIN_OBJECT:
                JsonObject object = new JsonObject();
                reader.beginObject();
                while (reader.hasNext()) {
                    String key = reader.nextName(), field = path + "." + key;
                    check(!object.has(key), field, "duplicate object key");
                    object.add(key, decode(reader, field, depth + 1));
                }
                reader.endObject();
                return object;
            case BEGIN_ARRAY:
                JsonArray array = new JsonArray();
                reader.beginArray();
                while (reader.hasNext()) array.add(decode(reader, path + "[" + array.size() + "]", depth + 1));
                reader.endArray();
                return array;
            case STRING: return new JsonPrimitive(reader.nextString());
            case NUMBER: return new JsonPrimitive(new BigDecimal(reader.nextString()));
            case BOOLEAN: return new JsonPrimitive(reader.nextBoolean());
            case NULL: reader.nextNull(); return JsonNull.INSTANCE;
            default: throw new IOException("expected JSON value at " + path);
        }
    }

    private static JsonObject object(JsonElement value, String path) throws InvalidPlan {
        check(value != null && value.isJsonObject(), path, "expected an object");
        return value.getAsJsonObject();
    }

    private static JsonArray array(JsonObject object, String key, String path, boolean nonempty) throws InvalidPlan {
        JsonElement value = object.get(key);
        check(value != null && value.isJsonArray() && (!nonempty || value.getAsJsonArray().size() > 0),
                path + "." + key, nonempty ? "expected a nonempty array" : "expected an array");
        return value.getAsJsonArray();
    }

    private static Set<String> values(JsonObject object, String path, String key, Pattern format) throws InvalidPlan {
        JsonArray array = array(object, key, path, true);
        Set<String> values = new LinkedHashSet<>();
        for (int i = 0; i < array.size(); i++) {
            String index = path + "." + key + "[" + i + "]";
            String value = text(array.get(i), index, format);
            check(values.add(value), index, "duplicate value: " + value);
        }
        return values;
    }

    private static boolean isString(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private static String text(JsonElement value, String path, Pattern format) throws InvalidPlan {
        check(isString(value) && format.matcher(value.getAsString()).matches(), path, "expected string matching " + format);
        return value.getAsString();
    }

    private static void check(boolean valid, String path, String message) throws InvalidPlan {
        if (!valid) throw new InvalidPlan(SCHEMA, path, message, null);
    }
}
