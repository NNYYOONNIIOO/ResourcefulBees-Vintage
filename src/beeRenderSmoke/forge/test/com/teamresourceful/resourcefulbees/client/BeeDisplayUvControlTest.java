package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import net.minecraft.util.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Bake the real 1.12 Iron geometry and test its submitted UV arrays, without creating a GL context. */
public final class BeeDisplayUvControlTest {
    public static void main(String[] args) throws Exception {
        LegacyBeeModel original = iron(), negative = iron();
        List<TexturedQuad> control = nativeFaces(original), proof = nativeFaces(negative);
        List<PositionTextureVertex[]> before = new ArrayList<>();
        for (TexturedQuad quad : control) before.add(quad.vertexPositions.clone());
        require(!control.isEmpty() && control.size() == proof.size(), "Iron must have equivalent native faces");
        int changed = BeeDisplayUvControl.mirrorIron(negative), observed = 0;
        BufferedImage texture;
        try (InputStream stream = BeeDisplayUvControlTest.class.getResourceAsStream(
                "/assets/resourcefulbees/textures/entity/ores/iron/iron_bee.png")) {
            require(stream != null, "Include the audited release assets on the classpath");
            texture = ImageIO.read(stream);
        }
        int texturedFaces = 0, differingTexels = 0;
        for (int face = 0; face < control.size(); face++) {
            PositionTextureVertex[] baseline = before.get(face);
            PositionTextureVertex[] unmodified = control.get(face).vertexPositions;
            PositionTextureVertex[] mirrored = proof.get(face).vertexPositions;
            float minU = 1F, maxU = 0F, minV = 1F, maxV = 0F;
            for (PositionTextureVertex vertex : baseline) {
                minU = Math.min(minU, vertex.texturePositionX);
                maxU = Math.max(maxU, vertex.texturePositionX);
                minV = Math.min(minV, vertex.texturePositionY);
                maxV = Math.max(maxV, vertex.texturePositionY);
            }
            for (int corner = 0; corner < baseline.length; corner++) {
                PositionTextureVertex a = baseline[corner], b = mirrored[corner];
                require(a == unmodified[corner] && a.vector3D.equals(b.vector3D), "UV control changed untouched model or positions");
                require(a.texturePositionY == b.texturePositionY && Math.abs(a.texturePositionX + b.texturePositionX - (minU + maxU)) < 0.00001F,
                        "U was not mirrored within its own region, or V changed");
                if (a.texturePositionX != b.texturePositionX) observed++;
            }
            if (baseline[1].vector3D.subtract(baseline[0].vector3D).crossProduct(
                    baseline[3].vector3D.subtract(baseline[0].vector3D)).lengthSquared() == 0) continue;
            int local = 0;
            int x0 = Math.round(minU * texture.getWidth()), x1 = Math.round(maxU * texture.getWidth());
            int y0 = Math.round(minV * texture.getHeight()), y1 = Math.round(maxV * texture.getHeight());
            for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) {
                int a = texture.getRGB(x, y), b = texture.getRGB(x0 + x1 - 1 - x, y);
                if ((a >>> 24) > 25 && (b >>> 24) > 25 && rgbDiffers(a, b)) local++;
            }
            if (local > 0) { texturedFaces++; differingTexels += local; }
        }
        require(changed == observed && observed > 0 && texturedFaces > 0, "No UV-only mutation with visible color evidence");
        System.out.println("PASS: " + control.size() + " native Iron faces; " + changed + " actual U coordinates changed; "
                + texturedFaces + " non-degenerate faces / " + differingTexels + " paired visible atlas texels differ (not GPU pixels)");
    }

    private static LegacyBeeModel iron() {
        return new LegacyBeeModel(new ResourceLocation("resourcefulbees", "ore"), new ResourceLocation("resourcefulbees", "bee"));
    }

    private static List<TexturedQuad> nativeFaces(LegacyBeeModel model) {
        List<TexturedQuad> faces = new ArrayList<>();
        for (ModelRenderer part : model.boxList) for (ModelBox box : part.cubeList) {
            require(box.getClass() == ModelBox.class, "Expected the pinned ore model to use native box UVs");
            for (TexturedQuad quad : BeeDisplayUvControl.nativeQuads(box)) faces.add(quad);
        }
        return faces;
    }

    private static boolean rgbDiffers(int a, int b) {
        for (int shift = 0; shift < 24; shift += 8) if (Math.abs((a >>> shift & 255) - (b >>> shift & 255)) > 2) return true;
        return false;
    }

    private static void require(boolean correct, String detail) {
        if (!correct) throw new AssertionError(detail);
    }
}
