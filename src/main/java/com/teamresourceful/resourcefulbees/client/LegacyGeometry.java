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

/** Shared cuboid, pivot and UV conversion for unchanged Bedrock geometry assets. */
final class LegacyGeometry {
    private LegacyGeometry() {}

    static void addCube(ModelBase model, ModelRenderer bone, float[] bonePivot, JsonObject boneData, JsonObject cube) {
        bone.addChild(bakeCube(model, bonePivot, boneData, cube));
    }

    static ModelRenderer bakeCube(ModelBase model, float[] bonePivot, JsonObject boneData, JsonObject cube) {
        ModelRenderer part = new ModelRenderer(model);
        float[] pivot = vector(cube, "pivot", bonePivot);
        float[] origin = vector(cube.get("origin"));
        float[] size = vector(cube.get("size"));
        JsonElement uv = cube.get("uv");
        atPivot(part, pivot, bonePivot);
        float[] rotation = vector(cube, "rotation", new float[3]);
        setAngles(part, rotation[0], rotation[1], rotation[2]);
        part.mirror = cube.has("mirror") ? cube.get("mirror").getAsBoolean() : boneData.has("mirror") && boneData.get("mirror").getAsBoolean();
        float inflate = inflate(boneData, cube);
        float x = origin[0] - pivot[0], y = pivot[1] - origin[1] - size[1], z = origin[2] - pivot[2];
        if (uv.isJsonObject()) {
            part.cubeList.add(new FaceUvBox(part, x, y, z, size, inflate, part.mirror, uv.getAsJsonObject()));
        } else {
            float[] offset = vector(uv);
            part.setTextureOffset((int) offset[0], (int) offset[1]);
            part.addBox(x, y, z, (int) size[0], (int) size[1], (int) size[2], inflate);
        }
        return part;
    }

    static float inflate(JsonObject bone, JsonObject cube) {
        return cube.has("inflate") ? cube.get("inflate").getAsFloat()
                : bone.has("inflate") ? bone.get("inflate").getAsFloat() : 0;
    }

    static void atPivot(ModelRenderer part, float[] pivot, float[] parent) {
        part.setRotationPoint(pivot[0] - parent[0], parent[1] - pivot[1], pivot[2] - parent[2]);
    }

    static void setAngles(ModelRenderer part, float x, float y, float z) {
        part.rotateAngleX = (float) Math.toRadians(-x);
        part.rotateAngleY = (float) Math.toRadians(y);
        part.rotateAngleZ = (float) Math.toRadians(-z);
    }

    static float[] vector(JsonObject data, String key, float[] fallback) {
        return data.has(key) ? vector(data.get(key)) : fallback;
    }

    static float[] vector(JsonElement value) {
        JsonArray array = value.getAsJsonArray();
        float[] vector = new float[array.size()];
        for (int i = 0; i < vector.length; i++) vector[i] = array.get(i).getAsFloat();
        return vector;
    }

    static JsonObject read(String namespace, String path) {
        String location = "/assets/" + namespace + "/" + path;
        try (InputStream stream = LegacyGeometry.class.getResourceAsStream(location)) {
            if (stream == null) throw new IOException("Missing " + location);
            return new JsonParser().parse(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Cannot bake visual asset " + location, e);
        }
    }
}
