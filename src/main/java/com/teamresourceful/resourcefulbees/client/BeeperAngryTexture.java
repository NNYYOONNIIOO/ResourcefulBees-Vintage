package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.ITickableTextureObject;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureUtil;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.resources.data.TextureMetadataSection;
import net.minecraft.util.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;

final class BeeperAngryTexture extends SimpleTexture implements ITickableTextureObject {
    private static final Logger LOGGER = LogManager.getLogger();
    static final ResourceLocation SOURCE = new ResourceLocation("resourcefulbees", "textures/entity/creeper/creeper_bee_angry.png");
    private final int[][] uploadLevel = new int[1][];
    private Frames frames;

    private BeeperAngryTexture() { super(SOURCE); }

    static void prepare(ResourceLocation texture, TextureManager textures) {
        if (!SOURCE.equals(texture)) return;
        ITextureObject loaded = textures.getTexture(texture);
        // A preloaded vanilla texture can be upgraded. Explicit texture objects keep their bindings.
        if (loaded != null && loaded.getClass() != SimpleTexture.class) return;
        if (loaded != null) textures.deleteTexture(texture);
        textures.loadTickableTexture(texture, new BeeperAngryTexture());
    }

    @Override
    public void loadTexture(IResourceManager resources) {
        super.deleteGlTexture();
        uploadLevel[0] = null;
        try {
            frames = Frames.read(resources);
        } catch (IOException failure) {
            // Keep the registered tickable so the next reload can recover without registering it again.
            frames = null;
            LOGGER.warn("Failed to load {}", SOURCE, failure);
            return;
        }
        TextureUtil.allocateTexture(super.getGlTextureId(), frames.width, frames.height);
        upload(frames.current());
    }

    @Override
    public int getGlTextureId() {
        return frames == null ? TextureUtil.MISSING_TEXTURE.getGlTextureId() : super.getGlTextureId();
    }

    @Override
    public void tick() {
        if (frames == null) return;
        int[] next = frames.advance();
        if (next != null) upload(next);
    }

    private void upload(int[] pixels) {
        GlStateManager.bindTexture(super.getGlTextureId());
        uploadLevel[0] = pixels;
        TextureUtil.uploadTextureMipmap(uploadLevel, frames.width, frames.height, 0, 0, frames.blur, frames.clamp);
    }

    static final class Frames {
        final int width, height;
        private final boolean blur, clamp;
        private final int[][] pixels;
        private final int[] durations;
        private final int[] blended;
        private int frame, elapsed;

        private Frames(int width, int height, int[][] pixels, int[] durations, boolean interpolate,
                       TextureMetadataSection sampling) {
            this.width = width;
            this.height = height;
            this.pixels = pixels;
            this.durations = durations;
            blur = sampling != null && sampling.getTextureBlur();
            clamp = sampling != null && sampling.getTextureClamp();
            blended = interpolate && pixels.length > 1 ? new int[width * height] : null;
        }

        static Frames read(IResourceManager resources) throws IOException {
            try (IResource resource = resources.getResource(SOURCE)) {
                BufferedImage image = ImageIO.read(resource.getInputStream());
                if (image == null) throw new IOException("Unreadable PNG: " + SOURCE);
                return fromImage(image, metadata(resource, "animation"), metadata(resource, "texture"));
            }
        }

        private static <T extends IMetadataSection> T metadata(IResource resource, String section) {
            try {
                return resource.getMetadata(section);
            } catch (RuntimeException malformed) {
                LOGGER.warn("Invalid {} metadata for {}", section, SOURCE, malformed);
                return null;
            }
        }

        private static Frames fromImage(BufferedImage image, AnimationMetadataSection animation,
                                        TextureMetadataSection sampling) {
            int sheetWidth = image.getWidth(), sheetHeight = image.getHeight();
            if (animation == null) return still(image, sampling);
            int width = animation.getFrameWidth(), height = animation.getFrameHeight();
            if (width == -1 && height == -1) width = height = Math.min(sheetWidth, sheetHeight);
            if (width == -1) width = sheetWidth;
            if (height == -1) height = sheetHeight;
            if (width <= 0 || height <= 0 || sheetWidth % width != 0 || sheetHeight % height != 0) {
                LOGGER.warn("Invalid frame size {}x{} for {} ({}x{})", width, height, SOURCE, sheetWidth, sheetHeight);
                return still(image, sampling);
            }

            int columns = sheetWidth / width;
            int[][] cells = new int[columns * (sheetHeight / height)][];
            boolean explicitOrder = animation.getFrameCount() != 0;
            int count = explicitOrder ? animation.getFrameCount() : cells.length;
            int[][] pixels = new int[count][];
            int[] durations = new int[count];
            for (int i = 0; i < count; i++) {
                int index = explicitOrder ? animation.getFrameIndex(i) : i;
                if (index < 0 || index >= cells.length) {
                    LOGGER.warn("Invalid frame index {} for {}", index, SOURCE);
                    return still(image, sampling);
                }
                if (cells[index] == null) {
                    cells[index] = image.getRGB(index % columns * width, index / columns * height,
                            width, height, null, 0, width);
                }
                pixels[i] = cells[index];
                durations[i] = explicitOrder ? animation.getFrameTimeSingle(i) : animation.getFrameTime();
            }
            return new Frames(width, height, pixels, durations, animation.isInterpolate(), sampling);
        }

        private static Frames still(BufferedImage image, TextureMetadataSection sampling) {
            int width = image.getWidth(), height = image.getHeight();
            int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
            return new Frames(width, height, new int[][]{pixels}, new int[]{1}, false, sampling);
        }

        int[] current() {
            return pixels[frame];
        }

        int[] advance() {
            if (pixels.length == 1) return null;
            int[] current = current();
            int following = (frame + 1) % pixels.length;
            int[] next = pixels[following];
            int duration = durations[frame];
            if (++elapsed >= duration) {
                elapsed = 0;
                frame = following;
                return current == next ? null : next;
            }
            if (blended == null || current == next) return null;
            float progress = (float) elapsed / duration;
            for (int i = 0; i < blended.length; i++) {
                blended[i] = LinearColor.blend(current[i], next[i], progress);
            }
            return blended;
        }
    }

    private static final class LinearColor {
        // The fixed client interpolates RGB in 10-bit linear light and alpha directly.
        private static final int[] TO_LINEAR = new int[256];
        private static final int[] TO_SRGB = new int[1024];

        static {
            for (int i = 0; i < TO_LINEAR.length; i++) {
                float srgb = i / 255F;
                float linear = srgb < 0.04045F ? srgb / 12.92F : (float) Math.pow((srgb + 0.055) / 1.055, 2.4);
                TO_LINEAR[i] = Math.round(linear * 1023F);
            }
            for (int i = 0; i < TO_SRGB.length; i++) {
                float linear = i / 1023F;
                float srgb = linear < 0.0031308F ? linear * 12.92F : (float) (1.055 * Math.pow(linear, 1.0 / 2.4) - 0.055);
                TO_SRGB[i] = Math.round(srgb * 255F);
            }
        }

        private static int blend(int from, int to, float progress) {
            return lerp(from >>> 24, to >>> 24, progress) << 24
                    | channel(from >>> 16, to >>> 16, progress) << 16
                    | channel(from >>> 8, to >>> 8, progress) << 8
                    | channel(from, to, progress);
        }

        private static int channel(int from, int to, float progress) {
            return TO_SRGB[lerp(TO_LINEAR[from & 255], TO_LINEAR[to & 255], progress)];
        }

        private static int lerp(int from, int to, float progress) {
            return from + (int) Math.floor(progress * (to - from));
        }
    }
}
