package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.PngSizeInfo;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.SimpleResource;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.AnimationMetadataSectionSerializer;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.util.ResourceLocation;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.Locale;
import java.util.zip.ZipFile;

/** Reads real 1.12.2 POSITION_TEX output; never calls Tessellator.draw or starts Forge. */
public final class ForgeBeeconUv {
    private static final String STILL = "resourcefulbees:block/honey/honey_still";
    private static final String PNG = "assets/resourcefulbees/textures/block/honey/honey_still.png";

    public static void main(String[] args) throws Exception {
        Path assetJar = Paths.get(args[1]);
        Method release;
        switch (args[0]) {
            case "baseline-srg": release = ForgeReleaseBeeconUv.read(assetJar, true); break;
            case "candidate-srg": release = ForgeReleaseBeeconUv.read(assetJar, false); break;
            case "candidate-source": release = null; break;
            default: throw new AssertionError("Unknown Forge variant");
        }
        TextureAtlasSprite sprite = loadStill(assetJar);
        sprite.initSprite(256, 128, 50, 32, false);
        for (int amount : new int[] {8_000, 32_000, 64_000}) {
            BufferBuilder buffer = new BufferBuilder(128);
            buffer.begin(7, DefaultVertexFormats.POSITION_TEX);
            if (release == null) RenderBeecon.appendFluid(buffer, sprite, amount / 64_000D);
            else release.invoke(null, buffer, sprite, amount / 64_000D);
            buffer.finishDrawing();
            ByteBuffer vertices = buffer.getByteBuffer();
            int stride = buffer.getVertexFormat().getNextOffset();
            if (stride != 20 || buffer.getVertexCount() != 24) throw new AssertionError("Expected six POSITION_TEX quads");
            for (int index = 0; index < buffer.getVertexCount(); index++) {
                int offset = index * stride;
                float u = (vertices.getFloat(offset + 12) - sprite.getMinU()) / (sprite.getMaxU() - sprite.getMinU());
                float v = (vertices.getFloat(offset + 16) - sprite.getMinV()) / (sprite.getMaxV() - sprite.getMinV());
                System.out.printf(Locale.ROOT, "BEE_UV\t%d\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f%n", amount,
                        vertices.getFloat(offset), vertices.getFloat(offset + 4), vertices.getFloat(offset + 8), u, v);
            }
        }
    }

    private static TextureAtlasSprite loadStill(Path path) throws Exception {
        TextureAtlasSprite sprite = new TextureAtlasSprite(STILL) {};
        MetadataSerializer serializer = new MetadataSerializer();
        serializer.registerMetadataSectionType(new AnimationMetadataSectionSerializer(), AnimationMetadataSection.class);
        try (ZipFile zip = new ZipFile(path.toFile());
             InputStream header = zip.getInputStream(zip.getEntry(PNG));
             SimpleResource resource = new SimpleResource(path.getFileName().toString(), new ResourceLocation(STILL),
                     zip.getInputStream(zip.getEntry(PNG)), zip.getInputStream(zip.getEntry(PNG + ".mcmeta")), serializer)) {
            PngSizeInfo info = new PngSizeInfo(header);
            AnimationMetadataSection metadata = resource.getMetadata("animation");
            if (metadata == null || metadata.getFrameCount() != 0) throw new AssertionError("Expected a sequential still strip");
            sprite.loadSprite(info, true);
            int side = sprite.getIconWidth();
            if (side != 16 || sprite.getIconHeight() != side || info.pngHeight % side != 0) {
                throw new AssertionError("Unexpected Forge still size");
            }
            // TextureUtil.readBufferedImage calls ImageIO but its static initializer creates and
            // uploads a GL missing texture. Decode the packaged PNG using ImageIO directly instead.
            ImageIO.setUseCache(false);
            BufferedImage image = ImageIO.read(resource.getInputStream());
            int count = image.getHeight() / side;
            System.out.printf(Locale.ROOT, "BEE_UV_ANIMATION tile=%dx%d frames=%d frame_ticks=%d interpolate=%b%n",
                    side, side, count, metadata.getFrameTime(), metadata.isInterpolate());
            for (int frame = 0; frame < count; frame++) {
                ByteBuffer pixels = ByteBuffer.allocate(side * side * 4);
                for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) pixels.putInt(image.getRGB(x, frame * side + y));
                System.out.println("BEE_UV_FRAME " + frame + " " + Base64.getEncoder().encodeToString(pixels.array()));
            }
        }
        return sprite;
    }
}
