package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.model.ModelBase;
import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;

/** Perturb only the UVs actually submitted by the Iron bee's box-UV model. */
final class BeeDisplayUvControl {
    private static final Field DRAWN_QUADS =
            // Explicit name array uses Forge's fallback overload even without a LaunchWrapper environment.
            ReflectionHelper.findField(ModelBox.class, new String[]{"quadList", "field_78254_i"});

    private BeeDisplayUvControl() {}

    static TexturedQuad[] nativeQuads(ModelBox box) {
        if (box.getClass() != ModelBox.class) throw new IllegalArgumentException("Expected native ModelBox, not " + box.getClass());
        try {
            // ModelBox.render reads this array. A FaceUvBox instead draws its own faces,
            // so mutating the inherited array on a FaceUvBox would be a no-op.
            return (TexturedQuad[]) DRAWN_QUADS.get(box);
        } catch (IllegalAccessException failure) {
            throw new AssertionError("Cannot inspect the Iron control's submitted quads", failure);
        }
    }

    static int mirrorIron(ModelBase detachedModel) {
        int changed = 0;
        for (ModelRenderer part : detachedModel.boxList) for (ModelBox box : part.cubeList) {
            if (box.getClass() != ModelBox.class) continue;
            for (TexturedQuad quad : nativeQuads(box)) {
                PositionTextureVertex[] vertices = quad.vertexPositions;
                float minU = Float.POSITIVE_INFINITY, maxU = Float.NEGATIVE_INFINITY;
                for (PositionTextureVertex vertex : vertices) {
                    minU = Math.min(minU, vertex.texturePositionX);
                    maxU = Math.max(maxU, vertex.texturePositionX);
                }
                if (minU == maxU) continue;
                for (int i = 0; i < vertices.length; i++) {
                    PositionTextureVertex vertex = vertices[i];
                    // Mirror inside this face's own atlas region; don't land in an unrelated/blank island.
                    float u = vertex.texturePositionX;
                    float reflected = u == minU ? maxU : u == maxU ? minU : minU + (maxU - u);
                    if (reflected == u) continue;
                    vertices[i] = vertex.setTexturePosition(reflected, vertex.texturePositionY);
                    changed++;
                }
            }
        }
        if (changed == 0) throw new AssertionError("Iron wrong_uv did not change any submitted ModelBox U coordinates");
        return changed;
    }
}
