package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelRenderer;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bakes original Gecko geometry, including non-integer cube extents and atlas coordinates. */
final class LegacyMachineModel extends ModelBase {
    private static final float[] ZERO = new float[3];
    private final List<ModelRenderer> roots = new ArrayList<>();
    private final Map<String, ModelRenderer> parts = new LinkedHashMap<>();
    private final Map<String, float[]> baseAngles = new LinkedHashMap<>();
    private final List<Map<String, float[]>> poses = new ArrayList<>(8);

    LegacyMachineModel(String file, String animationPrefix, boolean item) {
        JsonObject geometry = read("models/" + (item ? "item/" : "block/") + file + ".geo.json")
                .getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject();
        JsonObject description = geometry.getAsJsonObject("description");
        textureWidth = description.get("texture_width").getAsInt();
        textureHeight = description.get("texture_height").getAsInt();
        Map<String, float[]> pivots = new LinkedHashMap<>();
        JsonArray bones = geometry.getAsJsonArray("bones");
        for (JsonElement e : bones) {
            JsonObject bone = e.getAsJsonObject();
            String name = bone.get("name").getAsString();
            pivots.put(name, vector(bone, "pivot", ZERO));
            parts.put(name, new ModelRenderer(this, name));
        }
        for (JsonElement e : bones) {
            JsonObject bone = e.getAsJsonObject();
            String name = bone.get("name").getAsString();
            ModelRenderer part = parts.get(name);
            float[] pivot = pivots.get(name);
            float[] parentPivot = ZERO;
            if (bone.has("parent")) {
                String parent = bone.get("parent").getAsString();
                parts.get(parent).addChild(part);
                parentPivot = pivots.get(parent);
            } else {
                roots.add(part);
            }
            atPivot(part, pivot, parentPivot);
            baseAngles.put(name, vector(bone, "rotation", ZERO));
            if (bone.has("cubes")) {
                for (JsonElement cube : bone.getAsJsonArray("cubes")) addCube(part, bone, pivot, cube.getAsJsonObject());
            }
        }
        if (!item) loadPoses(file, animationPrefix);
    }

    CentrifugeItemMesh bakeItemMesh() {
        for (Map.Entry<String, ModelRenderer> entry : parts.entrySet()) {
            setAngles(entry.getValue(), baseAngles.get(entry.getKey()), ZERO);
        }
        return new CentrifugeItemMesh(roots);
    }

    void render(int rotation) {
        Map<String, float[]> pose = rotation == 0 ? null : poses.get(rotation - 1);
        for (Map.Entry<String, ModelRenderer> entry : parts.entrySet()) {
            float[] angles = baseAngles.get(entry.getKey());
            float[] extra = pose == null ? ZERO : pose.getOrDefault(entry.getKey(), ZERO);
            setAngles(entry.getValue(), angles, extra);
        }
        for (ModelRenderer root : roots) root.render(1F / 16F);
    }

    private void addCube(ModelRenderer bone, JsonObject boneData, float[] bonePivot, JsonObject cube) {
        ModelRenderer part = new ModelRenderer(this);
        float[] pivot = vector(cube, "pivot", ZERO);
        float[] origin = vector(cube, "origin", ZERO);
        float[] size = vector(cube, "size", ZERO);
        atPivot(part, pivot, bonePivot);
        setAngles(part, vector(cube, "rotation", ZERO), ZERO);
        float inflate = cube.has("inflate") ? cube.get("inflate").getAsFloat()
                : boneData.has("inflate") ? boneData.get("inflate").getAsFloat() : 0F;
        JsonElement uv = cube.get("uv");
        boolean mirror = cube.has("mirror") ? cube.get("mirror").getAsBoolean() : boneData.has("mirror") && boneData.get("mirror").getAsBoolean();
        float x = origin[0] - pivot[0], y = pivot[1] - origin[1] - size[1], z = origin[2] - pivot[2];
        part.cubeList.add(new FaceUvBox(part, x, y, z, size, inflate, mirror,
                uv.isJsonArray() ? boxUv(uv.getAsJsonArray(), size) : uv.getAsJsonObject(), uv.isJsonArray()));
        bone.addChild(part);
    }

    private static JsonObject boxUv(JsonArray uv, float[] size) {
        float u = uv.get(0).getAsFloat(), v = uv.get(1).getAsFloat();
        float x = size[0], y = size[1], z = size[2];
        JsonObject faces = new JsonObject();
        face(faces, "west", u + z + x, v + z, z, y);
        face(faces, "east", u, v + z, z, y);
        face(faces, "north", u + z, v + z, x, y);
        face(faces, "south", u + z + x + z, v + z, x, y);
        face(faces, "up", u + z, v, x, z);
        face(faces, "down", u + z + x, v + z, x, -z);
        return faces;
    }

    private static void face(JsonObject faces, String name, float u, float v, float width, float height) {
        JsonObject face = new JsonObject();
        JsonArray uv = new JsonArray();
        uv.add(u);
        uv.add(v);
        JsonArray extent = new JsonArray();
        extent.add(width);
        extent.add(height);
        face.add("uv", uv);
        face.add("uv_size", extent);
        faces.add(name, face);
    }

    private void loadPoses(String file, String animationPrefix) {
        JsonObject clips = read("animations/block/" + file + ".animation.json").getAsJsonObject("animations");
        for (int step = 1; step <= 8; step++) {
            int degrees = step == 1 ? 360 : (step - 1) * 45;
            JsonObject bones = clips.getAsJsonObject("animation." + animationPrefix + "." + degrees).getAsJsonObject("bones");
            Map<String, float[]> pose = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> entry : bones.entrySet()) {
                if (!parts.containsKey(entry.getKey())) throw new IllegalArgumentException("Unknown animation bone: " + entry.getKey());
                float[] value = vector(entry.getValue().getAsJsonObject().getAsJsonObject("rotation"), "vector", ZERO);
                pose.put(entry.getKey(), value);
            }
            poses.add(pose);
        }
    }

    private static void atPivot(ModelRenderer part, float[] pivot, float[] parent) {
        part.setRotationPoint(pivot[0] - parent[0], parent[1] - pivot[1], pivot[2] - parent[2]);
    }

    private static void setAngles(ModelRenderer part, float[] base, float[] delta) {
        // The renderer converts this +X, -Y space to Gecko's -X, +Y world space.
        part.rotateAngleX = (float) Math.toRadians(base[0] + delta[0]);
        part.rotateAngleY = (float) Math.toRadians(base[1] + delta[1]);
        part.rotateAngleZ = (float) Math.toRadians(base[2] + delta[2]);
    }

    private static float[] vector(JsonObject object, String key, float[] fallback) {
        if (!object.has(key)) return fallback;
        JsonArray xyz = object.getAsJsonArray(key);
        return new float[]{xyz.get(0).getAsFloat(), xyz.get(1).getAsFloat(), xyz.get(2).getAsFloat()};
    }

    private static JsonObject read(String path) {
        String location = "/assets/resourcefulbees/geckolib/" + path;
        try (InputStream stream = LegacyMachineModel.class.getResourceAsStream(location)) {
            if (stream == null) throw new IOException("Missing " + location);
            return new JsonParser().parse(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Cannot bake machine visual asset " + location, e);
        }
    }
}
