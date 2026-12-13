import com.google.common.collect.ImmutableList;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import javax.vecmath.Matrix4f;
import javax.vecmath.Point3f;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms.TransformType;
import net.minecraft.client.renderer.block.model.ModelBlock;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import net.minecraft.client.resources.data.AnimationMetadataSectionSerializer;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.client.model.ItemLayerModel;
import net.minecraftforge.client.model.PerspectiveMapWrapper;
import net.minecraftforge.client.model.SimpleModelState;
import net.minecraftforge.common.model.TRSRTransformation;

/** Real mapped Forge 2859 baker, with a CPU-only Sprite supplying frames from the pinned release ZIP. */
public final class ForgeJarBake {
    private static final String ASSETS = "assets/resourcefulbees/textures/item/";
    private static final String[] NAMES = {"bee_jar_empty", "bee_jar_filled", "bee_face"};

    private static final class Sprite extends TextureAtlasSprite {
        Sprite(String name, BufferedImage image, ZipFile jar, boolean contexts) throws Exception {
            super("resourcefulbees:item/" + name);
            setIconWidth(16);
            setIconHeight(16);
            initSprite(256, 256, 0, 0, false);
            List<int[][]> frames = new ArrayList<>();
            for (int y = 0; y < image.getHeight(); y += 16) {
                frames.add(new int[][] {image.getRGB(0, y, 16, 16, null, 0, 16)});
            }
            if (image.getHeight() != 16) {
                AnimationMetadataSection m;
                try (InputStreamReader reader = new InputStreamReader(
                        jar.getInputStream(jar.getEntry(ASSETS + name + ".png.mcmeta")), StandardCharsets.UTF_8)) {
                    m = new AnimationMetadataSectionSerializer().deserialize(
                            new JsonParser().parse(reader).getAsJsonObject().get("animation"), null, null);
                }
                StringBuilder schedule = new StringBuilder("T " + name);
                for (int i = 0; i < m.getFrameCount(); i++) schedule.append(' ').append(m.getFrameIndex(i)).append(':').append(m.getFrameTimeSingle(i));
                if (m.isInterpolate()) throw new IllegalStateException("unexpected Forge interpolation");
                if (!contexts) System.out.println(schedule);
            }
            setFramesTextureData(frames);
        }
    }

    public static void main(String[] args) throws Exception {
        boolean contexts = args.length == 2;
        Map<ResourceLocation, TextureAtlasSprite> sprites = new LinkedHashMap<>();
        try (ZipFile jar = new ZipFile(args[0])) {
            for (String name : NAMES) {
                BufferedImage image;
                try (InputStream png = jar.getInputStream(jar.getEntry(ASSETS + name + ".png"))) { image = ImageIO.read(png); }
                if (image.getWidth() != 16 || image.getHeight() != (name.equals(NAMES[0]) ? 16 : 64)) {
                    throw new IllegalStateException("wrong sprite strip: " + name);
                }
                Sprite sprite = new Sprite(name, image, jar, contexts);
                sprites.put(new ResourceLocation(sprite.getIconName()), sprite);
                for (int y = 0; !contexts && y < image.getHeight(); y++) {
                    StringBuilder row = new StringBuilder("A " + name + " " + y);
                    for (int x = 0; x < 16; x++) row.append(' ').append(Integer.toHexString(image.getRGB(x, y)));
                    System.out.println(row);
                }
            }
        }
        if (contexts) {
            try (ZipFile vanilla = new ZipFile(args[1]); ZipFile jar = new ZipFile(args[0])) {
                ModelBlock parent = model(vanilla, "minecraft", "generated");
                for (String variant : new String[] {"empty", "filled"}) {
                    ModelBlock child = model(jar, "resourcefulbees", variant.equals("empty") ? "bee_jar" : "bee_jar_filled");
                    child.parent = parent; // The fixed children inherit exactly this parent (checked by verify.py).
                    // ModelLoader.VanillaModelWrapper.bake, with the normal identity top-level state.
                    IBakedModel baked = new ItemLayerModel(child).bake(
                            new SimpleModelState(PerspectiveMapWrapper.getTransforms(child.getAllTransforms())),
                            DefaultVertexFormats.ITEM, sprites::get);
                    emitContexts(variant, baked);
                }
            }
            return;
        }
        ImmutableList<ResourceLocation> ids = ImmutableList.copyOf(sprites.keySet());
        emit(ImmutableList.of(ids.get(0)), sprites);
        emit(ids.subList(1, 3), sprites);
    }

    private static ModelBlock model(ZipFile jar, String namespace, String name) throws Exception {
        try (InputStreamReader reader = new InputStreamReader(jar.getInputStream(
                jar.getEntry("assets/" + namespace + "/models/item/" + name + ".json")), StandardCharsets.UTF_8)) {
            return ModelBlock.deserialize(reader);
        }
    }

    private static void emitContexts(String variant, IBakedModel baked) {
        if (baked.isGui3d() || baked.isBuiltInRenderer()) throw new IllegalStateException("wrong generated model");
        for (TransformType context : new TransformType[] {TransformType.FIRST_PERSON_RIGHT_HAND,
                TransformType.FIRST_PERSON_LEFT_HAND, TransformType.THIRD_PERSON_RIGHT_HAND,
                TransformType.THIRD_PERSON_LEFT_HAND, TransformType.GROUND, TransformType.FIXED}) {
            org.apache.commons.lang3.tuple.Pair<? extends IBakedModel, Matrix4f> pair = baked.handlePerspective(context);
            if (pair.getLeft() != baked || pair.getRight() == null) throw new IllegalStateException("wrong perspective: " + context);
            Matrix4f pose = new Matrix4f(pair.getRight());
            if (context.name().endsWith("LEFT_HAND")) {
                // ForgeHooksClient.handleCameraTransforms, without uploading GL state.
                Matrix4f flipX = new Matrix4f();
                flipX.setIdentity();
                flipX.m00 = -1F;
                pose.mul(flipX, pose);
                pose.mul(flipX);
            }
            StringBuilder line = new StringBuilder("C " + variant + " " + context.name());
            for (int i = 0; i < 8; i++) {
                // RenderItem.renderItem applies the model's -0.5 center translation after this transform.
                Point3f p = new Point3f((i & 1) - .5F, ((i >> 1) & 1) - .5F, ((i >> 2) & 1) - .5F);
                pose.transform(p);
                line.append(' ').append(p.x).append(' ').append(p.y).append(' ').append(p.z);
            }
            System.out.println(line);
            if (context != TransformType.GROUND) continue;
            float minY = Float.POSITIVE_INFINITY;
            for (BakedQuad quad : pair.getLeft().getQuads(null, null, 0L)) {
                if (quad.getTintIndex() < 0 || quad.getTintIndex() > (variant.equals("filled") ? 1 : 0)) {
                    throw new IllegalStateException("unexpected generated layer");
                }
                int[] d = quad.getVertexData();
                int stride = quad.getFormat().getIntegerSize();
                for (int i = 0; i < 4; i++) {
                    int o = stride * i;
                    Point3f p = new Point3f(Float.intBitsToFloat(d[o]) - .5F, Float.intBitsToFloat(d[o + 1]) - .5F,
                            Float.intBitsToFloat(d[o + 2]) - .5F);
                    pose.transform(p);
                    minY = Math.min(minY, p.y);
                }
            }
            // This deprecated IBakedModel getter is still read by RenderEntityItem, not handlePerspective().
            System.out.println("G " + variant + " " + minY + " " + baked.getItemCameraTransforms().getTransform(context).scale.y);
        }
    }

    private static void emit(ImmutableList<ResourceLocation> ids, Map<ResourceLocation, TextureAtlasSprite> sprites) {
        for (BakedQuad q : new ItemLayerModel(ids).bake(TRSRTransformation.identity(), DefaultVertexFormats.ITEM,
                sprites::get).getQuads(null, null, 0L)) {
            String name = ids.get(q.getTintIndex()).getResourcePath().substring("item/".length());
            if (q.getSprite() != sprites.get(ids.get(q.getTintIndex()))) throw new IllegalStateException("wrong baked sprite");
            int[] data = q.getVertexData();
            StringBuilder row = new StringBuilder("Q " + name + " " + q.getFace().name());
            int stride = q.getFormat().getIntegerSize(), uv = q.getFormat().getUvOffsetById(0) / 4;
            for (int i = 0; i < 4; i++) {
                int off = stride * i;
                for (int at : new int[] {0, 1, 2, uv, uv + 1}) {
                    row.append(' ').append(Float.intBitsToFloat(data[off + at]) * (at < 3 ? 16 : 256));
                }
            }
            System.out.println(row);
        }
    }
}
