package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.AnimationMetadataSectionSerializer;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.resources.data.TextureMetadataSection;
import net.minecraft.client.resources.data.TextureMetadataSectionSerializer;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.Set;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class BeeperAngryTextureTest {
    private static final ResourceLocation CALM = new ResourceLocation("resourcefulbees", "textures/entity/creeper/creeper_bee.png");
    private static final ResourceLocation ANGRY_META = new ResourceLocation("resourcefulbees",
            BeeperAngryTexture.SOURCE.getResourcePath() + ".mcmeta");
    private static final Pack BUNDLED = new Pack("bundled Beeper", BeeperAngryTexture.SOURCE, true);

    // SHA-256 of row-major, big-endian ARGB ints using the fixed 26.3 client's ARGB.linearLerp.
    private static final String[] REFERENCE = {
            "f1a46e1179d1b664c64a88c1223899455167aa7370a8ce10499a9b380fb07306",
            "a9e973f0876e95d3f6ca058cd6c4c44a68813e0937c972e61107abbbd799e5df",
            "03410806b3d2986c0a798e30cc0447bbaf9d832c06d7d9a605236100af40471a",
            "1eca9bbcdb4545691e70df14f1c1b9f4b130a1611d22016cccb45fa02cc8aab9",
            "3704a2d351431de640d3b1d4c3326ed2b6e07852001e282a633c9aec4091a0fa",
            "2630bdba4c5affc7c4d4035bc9546189f0bae46c80406d31437791f6be0db76e",
            "b4473bf378764e4021178c1941dca733b6571a982ad56bfa5c5cc18b9a6da75a",
            "543c57c7e65607407e5874657133c885cc5c7b032036ad9ddea1452a59ca00f8",
            "1c768631f4eb53b93db15bd97e300f650cece736be0d5bf1b545b441bcb9f0e3",
            "ab269ab482227d6f8ae3229248674aa0a38e9a4a0800445ee6e2e6f8614d85d3",
            "ef446d6db8eac41daff36dc7ca47a67481564b413779cdf8c7eb29b4fba254cd"
    };

    @Test public void bundledSheetMatchesTheFixedClientOverTheWholeCycle() throws Exception {
        SimpleReloadableResourceManager resources = resourceManager();
        resources.reloadResources(Collections.singletonList(BUNDLED));
        BeeperAngryTexture.Frames frames = BeeperAngryTexture.Frames.read(resources);
        assertEquals(64, frames.width);
        assertEquals(64, frames.height);
        assertEquals(REFERENCE[0], digest(frames.current()));
        for (int tick = 1; tick <= 20; tick++) {
            assertEquals("texture tick " + tick, REFERENCE[Math.min(tick, 20 - tick)], digest(frames.advance()));
        }
        assertEquals(REFERENCE[1], digest(frames.advance()));
    }

    @Test public void aStaticUserTextureWinsAndRemovingItRestartsTheBundledSequence() throws Exception {
        SimpleReloadableResourceManager resources = resourceManager();
        resources.reloadResources(Collections.singletonList(BUNDLED));
        BeeperAngryTexture.Frames original = BeeperAngryTexture.Frames.read(resources);
        assertEquals(REFERENCE[1], digest(original.advance()));

        resources.reloadResources(Arrays.asList(BUNDLED, new Pack("static replacement", CALM, false)));
        BeeperAngryTexture.Frames replacement = BeeperAngryTexture.Frames.read(resources);
        BufferedImage expected = ImageIO.read(asset(CALM));
        assertEquals(expected.getWidth(), replacement.width);
        assertEquals(expected.getHeight(), replacement.height);
        assertArrayEquals(expected.getRGB(0, 0, replacement.width, replacement.height, null, 0, replacement.width),
                replacement.current());
        assertNull(replacement.advance());

        resources.reloadResources(Collections.singletonList(BUNDLED));
        BeeperAngryTexture.Frames restored = BeeperAngryTexture.Frames.read(resources);
        assertEquals(REFERENCE[0], digest(restored.current()));
        assertEquals(REFERENCE[1], digest(restored.advance()));
    }

    @Test public void leavesOtherPathsAndExplicitTextureObjectsAlone() {
        SimpleReloadableResourceManager resources = resourceManager();
        TextureManager textures = new TextureManager(resources);
        ResourceLocation coal = new ResourceLocation("resourcefulbees", "textures/entity/ores/coal/coal_bee_angry.png");
        BeeperAngryTexture.prepare(CALM, textures);
        BeeperAngryTexture.prepare(coal, textures);
        assertNull(textures.getTexture(CALM));
        assertNull(textures.getTexture(coal));

        ITextureObject explicit = new ITextureObject() {
            @Override public void loadTexture(IResourceManager manager) {}
            @Override public void setBlurMipmap(boolean blur, boolean mipmap) {}
            @Override public void restoreLastBlurMipmap() {}
            @Override public int getGlTextureId() { throw new AssertionError("explicit texture was touched"); }
        };
        textures.loadTexture(BeeperAngryTexture.SOURCE, explicit);
        BeeperAngryTexture.prepare(BeeperAngryTexture.SOURCE, textures);
        assertSame(explicit, textures.getTexture(BeeperAngryTexture.SOURCE));
    }

    private static SimpleReloadableResourceManager resourceManager() {
        MetadataSerializer serializer = new MetadataSerializer();
        serializer.registerMetadataSectionType(new AnimationMetadataSectionSerializer(), AnimationMetadataSection.class);
        serializer.registerMetadataSectionType(new TextureMetadataSectionSerializer(), TextureMetadataSection.class);
        return new SimpleReloadableResourceManager(serializer);
    }

    private static String digest(int[] argb) throws Exception {
        ByteBuffer bytes = ByteBuffer.allocate(argb.length * Integer.BYTES);
        for (int pixel : argb) bytes.putInt(pixel);
        StringBuilder hex = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(bytes.array())) {
            hex.append(String.format("%02x", value & 255));
        }
        return hex.toString();
    }

    private static URL asset(ResourceLocation location) {
        return BeeperAngryTextureTest.class.getResource("/assets/" + location.getResourceDomain() + "/" + location.getResourcePath());
    }

    private static final class Pack implements IResourcePack {
        private final String name;
        private final ResourceLocation png;
        private final boolean animation;

        private Pack(String name, ResourceLocation png, boolean animation) {
            this.name = name;
            this.png = png;
            this.animation = animation;
        }

        @Override public InputStream getInputStream(ResourceLocation location) throws IOException {
            if (!resourceExists(location)) throw new FileNotFoundException(location.toString());
            URL found = asset(BeeperAngryTexture.SOURCE.equals(location) ? png : location);
            if (found == null) throw new FileNotFoundException(location.toString());
            return found.openStream();
        }

        @Override public boolean resourceExists(ResourceLocation location) {
            return BeeperAngryTexture.SOURCE.equals(location) || (animation && ANGRY_META.equals(location));
        }

        @Override public Set<String> getResourceDomains() { return Collections.singleton("resourcefulbees"); }
        @Override public <T extends IMetadataSection> T getPackMetadata(MetadataSerializer serializer, String section) { return null; }
        @Override public BufferedImage getPackImage() { return null; }
        @Override public String getPackName() { return name; }
    }
}
