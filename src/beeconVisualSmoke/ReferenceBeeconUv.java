import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.serialization.JsonOps;
import com.teamresourceful.resourcefulbees.client.rendering.blocks.EnderBeeconRenderer;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.resources.Identifier;
import sun.misc.Unsafe;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Captures the fixed production renderer's liquid submission, without a world, window or GPU. */
public final class ReferenceBeeconUv {
    private static final String PNG = "/assets/resourcefulbees/textures/block/honey/honey_still.png";

    public static void main(String[] args) throws Exception {
        try (InputStream in = EnderBeeconRenderer.class.getResourceAsStream(PNG);
             InputStream meta = EnderBeeconRenderer.class.getResourceAsStream(PNG + ".mcmeta");
             NativeImage image = NativeImage.read(in)) {
            AnimationMetadataSection animation = AnimationMetadataSection.CODEC.parse(JsonOps.INSTANCE,
                    JsonParser.parseReader(new InputStreamReader(meta, StandardCharsets.UTF_8)).getAsJsonObject()
                            .get("animation")).getOrThrow();
            var frame = animation.calculateFrameSize(image.getWidth(), image.getHeight());
            int side = frame.width();
            if (side != 16 || frame.height() != side) throw new AssertionError("Unexpected honey tile size");
            int differences = 0;
            for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) {
                int original = image.getPixel(x, y);
                int mirror = image.getPixel(side - 1 - x, y);
                if (original != mirror && ((original | mirror) >>> 24) != 0) differences++;
            }
            if (differences == 0) throw new AssertionError("The fixed honey frame is mirror-symmetric");
            System.out.println("BEE_UV_ASYMMETRIC_TEXELS " + differences + "/" + (side * side));

            // Same fixed PNG, real sprite UV getters, a nonzero fictive atlas slot. No atlas upload.
            SpriteContents contents = new SpriteContents(Identifier.parse("resourcefulbees:block/honey/honey_still"),
                    frame, image, Optional.of(animation), List.of(), Optional.empty());
            if (!contents.isAnimated() || animation.frames().isPresent()) {
                throw new AssertionError("Expected a sequential fixed animation strip");
            }
            var frames = contents.getUniqueFrames();
            System.out.println("BEE_UV_ANIMATION tile=" + side + "x" + side + " frames=" + frames.size()
                    + " frame_ticks=" + animation.defaultFrameTime() + " interpolate=" + animation.interpolatedFrames());
            for (int index : frames) {
                ByteBuffer pixels = ByteBuffer.allocate(side * side * 4);
                for (int y = 0; y < side; y++) for (int x = 0; x < side; x++) {
                    pixels.putInt(contents.getOriginalImage().getPixel(x, index * side + y));
                }
                System.out.println("BEE_UV_FRAME " + index + " " + Base64.getEncoder().encodeToString(pixels.array()));
            }
            TextureAtlasSprite sprite = new TextureAtlasSprite(Identifier.parse("minecraft:textures/atlas/blocks.png"),
                    contents, 256, 128, 49, 31, 1) {};
            EnderBeeconRenderer renderer = new EnderBeeconRenderer(null);
            // The vanilla render-state constructor initializes the block registry. The liquid
            // submission reads only numeric/fluid fields, supplied here without starting FML.
            var access = Unsafe.class.getDeclaredField("theUnsafe");
            access.setAccessible(true);
            Unsafe unsafe = (Unsafe) access.get(null);
            for (int amount : new int[] {8_000, 32_000, 64_000}) {
                EnderBeeconRenderer.RenderState state = (EnderBeeconRenderer.RenderState)
                        unsafe.allocateInstance(EnderBeeconRenderer.RenderState.class);
                state.fluidColor = 0xFFFFFFFF;
                state.hasFluid = true;
                state.fluidSprite = sprite;
                state.fluidHeight = amount / 64_000F;
                submit(renderer, state, sprite, amount);
            }
        }
    }

    private static void submit(EnderBeeconRenderer renderer, EnderBeeconRenderer.RenderState state,
                               TextureAtlasSprite sprite, int amount) {
        float[] point = new float[3];
        int[] submissions = {0};
        VertexConsumer buffer = proxy(VertexConsumer.class, (self, method, args) -> {
            if (method.isDefault()) return InvocationHandler.invokeDefault(self, method, args);
            switch (method.getName()) {
                case "addVertex" -> {
                    for (int i = 0; i < 3; i++) point[i] = (float) args[i];
                }
                case "setUv" -> {
                    float u = ((float) args[0] - sprite.getU0()) / (sprite.getU1() - sprite.getU0());
                    float v = ((float) args[1] - sprite.getV0()) / (sprite.getV1() - sprite.getV0());
                    System.out.printf(Locale.ROOT, "BEE_UV\t%d\t%.9f\t%.9f\t%.9f\t%.9f\t%.9f%n",
                            amount, point[0], point[1], point[2], u, v);
                }
                case "setColor", "setUv1", "setUv2", "setNormal" -> { }
                default -> throw new AssertionError("Unexpected donor vertex call: " + method);
            }
            return self;
        });
        SubmitNodeCollector collector = proxy(SubmitNodeCollector.class, (self, method, args) -> {
            if (!method.getName().equals("submitCustomGeometry") || args[1] == null || ++submissions[0] != 1) {
                throw new AssertionError("Unexpected donor submission: " + method);
            }
            ((SubmitNodeCollector.CustomGeometryRenderer) args[2]).render(((PoseStack) args[0]).last(), buffer);
            return null;
        });
        renderer.submit(state, new PoseStack(), collector, null);
        if (submissions[0] != 1) throw new AssertionError("No liquid submission from fixed 26.3");
    }

    private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler));
    }
}
