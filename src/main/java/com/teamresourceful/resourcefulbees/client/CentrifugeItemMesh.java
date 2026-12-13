package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import org.lwjgl.opengl.GL11;

import javax.vecmath.Matrix4f;
import javax.vecmath.Point3f;
import javax.vecmath.Vector3f;
import java.util.ArrayList;
import java.util.List;

/** Static item transform of the original GEO faces. Does not go through ModelRenderer's display list. */
final class CentrifugeItemMesh {
    private static final float UNIT = 1F / 16F;
    private final List<Quad> quads = new ArrayList<>();

    CentrifugeItemMesh(List<ModelRenderer> roots) {
        Matrix4f identity = new Matrix4f();
        identity.setIdentity();
        for (ModelRenderer root : roots) bake(root, identity);
    }

    private void bake(ModelRenderer part, Matrix4f parent) {
        Matrix4f pose = new Matrix4f(parent);
        Matrix4f local = new Matrix4f();
        local.setIdentity();
        local.setTranslation(new Vector3f(part.rotationPointX * UNIT, part.rotationPointY * UNIT, part.rotationPointZ * UNIT));
        pose.mul(local);
        local.rotZ(part.rotateAngleZ);
        pose.mul(local);
        local.rotY(part.rotateAngleY);
        pose.mul(local);
        local.rotX(part.rotateAngleX);
        pose.mul(local);
        // Model-part batching (e.g. Actinium) reads ModelBox's vanilla quadList rather
        // than calling FaceUvBox.render(). The inherited quads have unrelated UVs.
        for (ModelBox box : part.cubeList) {
            for (TexturedQuad face : ((FaceUvBox) box).quads()) quads.add(new Quad(face, pose));
        }
        if (part.childModels != null) {
            for (ModelRenderer child : part.childModels) bake(child, pose);
        }
    }

    void render() {
        Tessellator tessellator = Tessellator.getInstance();
        BufferBuilder buffer = tessellator.getBuffer();
        buffer.begin(GL11.GL_QUADS, DefaultVertexFormats.OLDMODEL_POSITION_TEX_NORMAL);
        for (Quad quad : quads) quad.append(buffer);
        tessellator.draw();
    }

    private static final class Quad {
        private final Point3f[] points = new Point3f[4];
        private final float[] u = new float[4];
        private final float[] v = new float[4];
        private final Vector3f normal = new Vector3f();

        Quad(TexturedQuad face, Matrix4f pose) {
            for (int i = 0; i < 4; ++i) {
                PositionTextureVertex vertex = face.vertexPositions[i];
                Point3f point = new Point3f((float) vertex.vector3D.x * UNIT, (float) vertex.vector3D.y * UNIT,
                        (float) vertex.vector3D.z * UNIT);
                pose.transform(point);
                points[i] = point;
                u[i] = vertex.texturePositionX;
                v[i] = vertex.texturePositionY;
            }
            Vector3f edge1 = new Vector3f();
            Vector3f edge2 = new Vector3f();
            edge1.sub(points[1], points[0]);
            edge2.sub(points[2], points[0]);
            normal.cross(edge1, edge2);
            if (normal.lengthSquared() > 0F) normal.normalize();
        }

        void append(BufferBuilder buffer) {
            for (int i = 0; i < 4; ++i) {
                Point3f point = points[i];
                buffer.pos(point.x, point.y, point.z).tex(u[i], v[i]).normal(normal.x, normal.y, normal.z).endVertex();
            }
        }
    }
}
