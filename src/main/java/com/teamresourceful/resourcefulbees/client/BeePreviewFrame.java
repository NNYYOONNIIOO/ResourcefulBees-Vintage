package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;

import javax.vecmath.Matrix4f;
import javax.vecmath.Point3f;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;

import javax.annotation.Nullable;

/** Bounds in the same fixed, front-quarter view as the JEI icon. Measure once in the bind pose. */
final class BeePreviewFrame {
    private static final float MODEL_UNIT = 1F / 16;
    private float minX = Float.POSITIVE_INFINITY, minY = Float.POSITIVE_INFINITY;
    private float maxX = Float.NEGATIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;

    @Nullable private final Supplier<BeePreviewFrame> liveFrame;

    private BeePreviewFrame(@Nullable Supplier<BeePreviewFrame> liveFrame) {
        this.liveFrame = liveFrame;
    }

    static BeePreviewFrame live(Supplier<BeePreviewFrame> frame) {
        return new BeePreviewFrame(frame);
    }

    static BeePreviewFrame measure(Map<ModelRenderer, Float> meshes, Map<ModelRenderer, ModelRenderer> parents) {
        BeePreviewFrame frame = new BeePreviewFrame(null);
        // Rz(180) * Ry(preview yaw + RenderLivingBase's 180) * scale(-1,-1,1).
        // prepareScale's final translation is included below; the renderer's species/age scale is applied at draw time.
        Matrix4f view = new Matrix4f();
        view.rotZ((float) Math.PI);
        Matrix4f rest = new Matrix4f();
        rest.rotY((float) Math.toRadians(GuiEntityPreview.YAW + 180F));
        view.mul(rest);
        rest.setIdentity();
        rest.m00 = rest.m11 = -1F;
        rest.m13 = 1.501F;
        view.mul(rest);
        Map<ModelRenderer, Matrix4f> transforms = new HashMap<>();
        meshes.forEach((part, inflate) -> {
            Matrix4f transform = transform(part, parents, transforms, view);
            for (ModelBox box : part.cubeList) frame.include(box, inflate, transform);
        });
        return frame;
    }

    private static Matrix4f transform(ModelRenderer part, Map<ModelRenderer, ModelRenderer> parents,
                                      Map<ModelRenderer, Matrix4f> cache, Matrix4f view) {
        Matrix4f cached = cache.get(part);
        if (cached != null) return cached;
        ModelRenderer parent = parents.get(part);
        Matrix4f result = new Matrix4f(parent == null ? view : transform(parent, parents, cache, view));
        Matrix4f local = new Matrix4f();
        local.setIdentity();
        local.m03 = part.rotationPointX * MODEL_UNIT;
        local.m13 = part.rotationPointY * MODEL_UNIT;
        local.m23 = part.rotationPointZ * MODEL_UNIT;
        result.mul(local);
        local.rotZ(part.rotateAngleZ);
        result.mul(local);
        local.rotY(part.rotateAngleY);
        result.mul(local);
        local.rotX(part.rotateAngleX);
        result.mul(local);
        cache.put(part, result);
        return result;
    }

    private void include(ModelBox box, float inflate, Matrix4f transform) {
        if (box instanceof FaceUvBox) {
            for (TexturedQuad quad : ((FaceUvBox) box).quads()) {
                for (PositionTextureVertex v : quad.vertexPositions) {
                    include((float) v.vector3D.x, (float) v.vector3D.y, (float) v.vector3D.z, transform);
                }
            }
        } else {
            for (float x : new float[]{box.posX1 - inflate, box.posX2 + inflate}) {
                for (float y : new float[]{box.posY1 - inflate, box.posY2 + inflate}) {
                    for (float z : new float[]{box.posZ1 - inflate, box.posZ2 + inflate}) include(x, y, z, transform);
                }
            }
        }
    }

    private void include(float x, float y, float z, Matrix4f transform) {
        Point3f point = new Point3f(x * MODEL_UNIT, y * MODEL_UNIT, z * MODEL_UNIT);
        transform.transform(point);
        minX = Math.min(minX, point.x);
        minY = Math.min(minY, point.y);
        maxX = Math.max(maxX, point.x);
        maxY = Math.max(maxY, point.y);
    }

    private BeePreviewFrame current() { return liveFrame == null ? this : liveFrame.get(); }

    boolean valid() {
        BeePreviewFrame frame = current();
        return Float.isFinite(frame.minX) && Float.isFinite(frame.minY) && frame.widthOrHeight() > 0F;
    }

    float span() { return current().widthOrHeight(); }
    float centerX() { BeePreviewFrame frame = current(); return (frame.minX + frame.maxX) * .5F; }
    float centerY() { BeePreviewFrame frame = current(); return (frame.minY + frame.maxY) * .5F; }
    private float widthOrHeight() { return Math.max(maxX - minX, maxY - minY); }
}
