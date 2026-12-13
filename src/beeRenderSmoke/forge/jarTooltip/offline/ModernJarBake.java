import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.serialization.JsonOps;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipFile;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.ModelState;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.AnimationMetadataSection;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.UnbakedModel;
import net.minecraft.client.resources.model.cuboid.CuboidModel;
import net.minecraft.client.resources.model.cuboid.ItemModelGenerator;
import net.minecraft.client.resources.model.cuboid.ItemTransforms;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.geometry.QuadCollection;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemDisplayContext;
import net.neoforged.neoforge.client.model.ExtraFaceData;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Patched 26.3 native extrusion on SpriteContents built from the fixed ZIP, without client bootstrap. */
public final class ModernJarBake {
    static final class Sprite extends TextureAtlasSprite {
        Sprite(SpriteContents s, boolean contexts) {
            super(Identifier.withDefaultNamespace(contexts ? "textures/atlas/items.png" : "textures/atlas/blocks.png"),
                    s, 256, 256, 0, 0, 0);
        }
    }
    public static void main(String[] args) throws Exception {
        var method = ItemModelGenerator.class.getDeclaredMethod("bakeExtrudedSprite", QuadCollection.Builder.class,
                ModelBaker.Interner.class, ModelState.class, BakedQuad.MaterialInfo.class, ExtraFaceData.class);
        method.setAccessible(true);
        ModelBaker.Interner interner = new ModelBaker.Interner() {
            public Vector3fc vector(Vector3fc v) { return v; }
            public BakedQuad.MaterialInfo materialInfo(BakedQuad.MaterialInfo m) { return m; }
        };
        boolean contexts = args.length == 2;
        List<BakedQuad> empty = new ArrayList<>(), filled = new ArrayList<>();
        try (var jar = new ZipFile(args[0])) {
            for (String n : List.of("bee_jar_empty", "bee_jar_filled", "bee_face")) {
                String key = "assets/resourcefulbees/textures/item/" + n + ".png";
                NativeImage image;
                try (var input = jar.getInputStream(jar.getEntry(key))) { image = NativeImage.read(input.readAllBytes()); }
                var meta = jar.getEntry(key + ".mcmeta");
                Optional<AnimationMetadataSection> animation = Optional.empty();
                if (meta != null) try (var reader = new InputStreamReader(jar.getInputStream(meta), StandardCharsets.UTF_8)) {
                    animation = Optional.of(AnimationMetadataSection.CODEC.parse(JsonOps.INSTANCE,
                            JsonParser.parseReader(reader).getAsJsonObject().get("animation")).getOrThrow());
                }
                if (animation.isPresent()) {
                    var info = animation.get();
                    if (info.interpolatedFrames()) throw new IllegalStateException("unexpected modern interpolation");
                    var schedule = new StringBuilder("T " + n);
                    info.frames().orElseThrow().forEach(f -> schedule.append(' ').append(f.index()).append(':').append(f.timeOr(info.defaultFrameTime())));
                    if (!contexts) System.out.println(schedule);
                }
                var size = animation.map(m -> m.calculateFrameSize(image.getWidth(), image.getHeight()))
                        .orElseGet(() -> new FrameSize(image.getWidth(), image.getHeight()));
                try (var contents = new SpriteContents(Identifier.fromNamespaceAndPath("resourcefulbees", "item/" + n),
                        size, image, animation, List.of(), Optional.empty())) {
                    var builder = new QuadCollection.Builder();
                    var sprite = new Sprite(contents, contexts);
                    int tint = n.equals("bee_face") ? 1 : 0;
                    var mat = contexts ? BakedQuad.MaterialInfo.of(new Material.Baked(sprite, false), sprite.transparency(),
                            tint, null, ExtraFaceData.DEFAULT.lightEmission(), ExtraFaceData.DEFAULT.ambientOcclusion())
                            : new BakedQuad.MaterialInfo(sprite, null, null, null, null, tint, null, 0);
                    method.invoke(null, builder, interner, new ModelState() {}, mat, ExtraFaceData.DEFAULT);
                    var quads = builder.build().getAll();
                    if (contexts) {
                        System.out.println("A " + n + " " + contents.transparency().hasTransparent() + " "
                                + contents.transparency().hasTranslucent() + " " + (mat.itemRenderType() == Sheets.cutoutItemSheet()));
                        (n.equals("bee_jar_empty") ? empty : filled).addAll(quads);
                        continue;
                    }
                    for (var q : quads) {
                        var row = new StringBuilder("Q " + n + " " + q.direction().name());
                        for (int i = 0; i < 4; i++) {
                            var p = q.position(i);
                            long uv = q.packedUV(i);
                            row.append(' ').append(p.x() * 16).append(' ').append(p.y() * 16).append(' ').append(p.z() * 16)
                                    .append(' ').append(UVPair.unpackU(uv) * 256).append(' ').append(UVPair.unpackV(uv) * 256);
                        }
                        System.out.println(row);
                    }
                    for (int y = 0; y < image.getHeight(); y++) {
                        var row = new StringBuilder("A " + n + " " + y);
                        for (int x = 0; x < image.getWidth(); x++) row.append(' ').append(Integer.toHexString(image.getPixel(x, y)));
                        System.out.println(row);
                    }
                }
            }
            if (contexts) {
                try (ZipFile vanilla = new ZipFile(args[1])) {
                    CuboidModel parent = model(vanilla, "minecraft", "generated");
                    if (parent.transforms() == null || parent.guiLight() != UnbakedModel.GuiLight.FRONT) {
                        throw new IllegalStateException("unexpected generated parent transforms/light");
                    }
                    for (String variant : List.of("empty", "filled")) {
                        CuboidModel child = model(jar, "resourcefulbees", variant.equals("empty") ? "bee_jar" : "bee_jar_filled");
                        if (!Identifier.withDefaultNamespace("item/generated").equals(child.parent()) || child.transforms() != null
                                || child.guiLight() != null || child.rootTransform() != null) {
                            throw new IllegalStateException("unexpected child's own transform/light");
                        }
                        emitContexts(variant, parent.transforms(), variant.equals("empty") ? empty : filled);
                    }
                }
            }
        }
    }

    private static CuboidModel model(ZipFile jar, String namespace, String name) throws Exception {
        try (var reader = new InputStreamReader(jar.getInputStream(
                jar.getEntry("assets/" + namespace + "/models/item/" + name + ".json")), StandardCharsets.UTF_8)) {
            return CuboidModel.fromStream(reader);
        }
    }

    private static void emitContexts(String variant, ItemTransforms transforms, List<BakedQuad> quads) {
        for (ItemDisplayContext context : List.of(ItemDisplayContext.FIRST_PERSON_RIGHT_HAND,
                ItemDisplayContext.FIRST_PERSON_LEFT_HAND, ItemDisplayContext.THIRD_PERSON_RIGHT_HAND,
                ItemDisplayContext.THIRD_PERSON_LEFT_HAND, ItemDisplayContext.GROUND, ItemDisplayContext.FIXED)) {
            PoseStack stack = new PoseStack();
            // As in ItemStackRenderState.LayerRenderState, no authored local transform for the jar.
            transforms.getTransform(context).apply(context.leftHand(), stack.last());
            var pose = stack.last().pose();
            StringBuilder line = new StringBuilder("C " + variant + " " + context.name());
            for (int i = 0; i < 8; i++) {
                Vector3f p = pose.transformPosition(i & 1, (i >> 1) & 1, (i >> 2) & 1, new Vector3f());
                line.append(' ').append(p.x).append(' ').append(p.y).append(' ').append(p.z);
            }
            System.out.println(line);
            if (context != ItemDisplayContext.GROUND) continue;
            float minY = Float.POSITIVE_INFINITY;
            for (BakedQuad quad : quads) for (int i = 0; i < 4; i++) {
                minY = Math.min(minY, pose.transformPosition(quad.position(i), new Vector3f()).y);
            }
            System.out.println("G " + variant + " " + minY);
        }
    }
}
