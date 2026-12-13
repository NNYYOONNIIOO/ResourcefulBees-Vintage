package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.util.EnumFacing;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Bedrock per-face UVs, with signed rectangles and the original cube winding. */
final class FaceUvBox extends ModelBox {
    private static final int WEST = 0, EAST = 1, NORTH = 2, SOUTH = 3, UP = 4, DOWN = 5;
    // Bedrock face corner order transformed into the legacy model's +X right, +Y down space.
    private static final int[][] CORNERS = {
            {3, 2, 0, 1}, {4, 5, 7, 6}, {2, 4, 6, 0}, {5, 3, 1, 7}, {3, 5, 4, 2}, {0, 6, 7, 1}
    };
    private final TexturedQuad[] quads;

    FaceUvBox(ModelRenderer part, float x, float y, float z, float[] size, float inflate, boolean mirror, JsonObject uv) {
        this(part, x, y, z, size, inflate, mirror, uv, false);
    }

    FaceUvBox(ModelRenderer part, float x, float y, float z, float[] size, float inflate, boolean mirror,
              JsonObject uv, boolean boxUv) {
        super(part, 0, 0, x, y, z, (int) size[0], (int) size[1], (int) size[2], inflate, false);
        float x0 = x - inflate, x1 = x + size[0] + inflate;
        float y0 = y - inflate, y1 = y + size[1] + inflate;
        float z0 = z - inflate, z1 = z + size[2] + inflate;
        float[][] points = {
                {x1, y1, z0}, {x1, y1, z1}, {x1, y0, z0}, {x1, y0, z1},
                {x0, y0, z0}, {x0, y0, z1}, {x0, y1, z0}, {x0, y1, z1}
        };
        List<TexturedQuad> faces = new ArrayList<>(6);
        for (Map.Entry<String, JsonElement> entry : uv.entrySet()) {
            EnumFacing direction = EnumFacing.byName(entry.getKey());
            if (direction == null) throw new IllegalArgumentException("Unknown Bedrock face " + entry.getKey());
            int face = face(direction);
            int normal = direction.getAxis() == EnumFacing.Axis.X ? 0 : direction.getAxis() == EnumFacing.Axis.Y ? 1 : 2;
            if (size[(normal + 1) % 3] == 0 || size[(normal + 2) % 3] == 0) continue;
            JsonObject mapping = entry.getValue().getAsJsonObject();
            JsonArray origin = mapping.getAsJsonArray("uv");
            JsonArray extent = mapping.getAsJsonArray("uv_size");
            float u = origin.get(0).getAsFloat();
            float v = origin.get(1).getAsFloat();
            boolean side = direction.getAxis() == EnumFacing.Axis.X;
            boolean vertical = direction.getAxis() == EnumFacing.Axis.Y;
            float du = extent == null ? (side ? size[2] : size[0]) : extent.get(0).getAsFloat();
            float dv = extent == null ? (vertical ? size[2] : size[1]) : extent.get(1).getAsFloat();
            if (du == 0 || dv == 0) continue;
            int rotate = mapping.has("uv_rotation") ? mapping.get("uv_rotation").getAsInt() : 0;
            if (rotate % 90 != 0) throw new IllegalArgumentException("Non-quadrant face UV rotation " + rotate);
            int[] vertices = CORNERS[mirror && (!boxUv || face <= EAST) ? reflectedFace(face) : face];
            float left = (mirror ? u : u + du) / part.textureWidth;
            float right = (mirror ? u + du : u) / part.textureWidth;
            float top = v / part.textureHeight;
            float bottom = (v + dv) / part.textureHeight;
            float[] us = {left, right, right, left};
            float[] vs = {top, top, bottom, bottom};
            PositionTextureVertex[] positioned = new PositionTextureVertex[4];
            for (int i = 0; i < 4; i++) {
                float[] point = points[vertices[i]];
                int uvIndex = Math.floorMod(i + rotate / 90, 4);
                positioned[i] = new PositionTextureVertex(point[0], point[1], point[2], us[uvIndex], vs[uvIndex]);
            }
            faces.add(new TexturedQuad(positioned));
        }
        quads = faces.toArray(new TexturedQuad[0]);
    }

    private static int face(EnumFacing facing) {
        switch (facing) {
            case WEST: return WEST;
            case EAST: return EAST;
            case NORTH: return NORTH;
            case SOUTH: return SOUTH;
            case UP: return UP;
            case DOWN: return DOWN;
            default: throw new IllegalArgumentException("Unknown face " + facing);
        }
    }

    private static int reflectedFace(int face) {
        if (face <= EAST) return face ^ 1;
        if (face >= UP) return face ^ 1;
        return face;
    }

    @Override
    public void render(BufferBuilder buffer, float scale) {
        for (TexturedQuad quad : quads) quad.draw(buffer, scale);
    }

    TexturedQuad[] quads() { return quads.clone(); }
}
