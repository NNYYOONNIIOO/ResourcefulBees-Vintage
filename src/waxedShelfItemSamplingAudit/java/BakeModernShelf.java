import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.math.Quadrant;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.model.geom.builders.UVPair;
import net.minecraft.client.renderer.block.dispatch.ModelState;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.metadata.animation.FrameSize;
import net.minecraft.client.resources.model.ModelBaker;
import net.minecraft.client.resources.model.cuboid.CuboidFace;
import net.minecraft.client.resources.model.cuboid.FaceBakery;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import org.joml.Vector3f;
import org.joml.Vector3fc;

/** Calls the fixed 26.3 CPU baker; no game bootstrap, window or GPU resources. */
public final class BakeModernShelf {
    private static final class Sprite extends TextureAtlasSprite {
        Sprite(SpriteContents contents) {
            super(Identifier.withDefaultNamespace("textures/atlas/blocks.png"), contents, 256, 256, 0, 0, 0);
        }
    }

    @SuppressWarnings("deprecation")
    public static void main(String[] args) throws Exception {
        var image = NativeImage.read(Files.readAllBytes(Path.of(args[0])));
        try (var contents = new SpriteContents(Identifier.fromNamespaceAndPath("resourcefulbees", "block/waxed_shelf"),
                new FrameSize(image.getWidth(), image.getHeight()), image)) {
            for (int y = 0; y < image.getHeight(); ++y) {
                var row = new StringBuilder("A " + y);
                for (int x = 0; x < image.getWidth(); ++x) row.append(' ').append(Integer.toHexString(image.getPixel(x, y)));
                System.out.println(row);
            }
            ModelBaker.Interner identity = new ModelBaker.Interner() {
                public Vector3fc vector(Vector3fc v) { return v; }
                public BakedQuad.MaterialInfo materialInfo(BakedQuad.MaterialInfo m) { return m; }
            };
            // Rendering fields are intentionally unset; only positions and UVs are requested.
            var material = new BakedQuad.MaterialInfo(new Sprite(contents), null, null, null, null, -1, null, 0);
            var state = new ModelState() {};
            for (String line : Files.readAllLines(Path.of(args[1]))) {
                String[] fields = line.split(" ");
                float[] v = new float[10];
                for (int i = 0; i < v.length; ++i) v[i] = Float.parseFloat(fields[i + 1]);
                var q = FaceBakery.bakeQuad(identity, new Vector3f(v[0], v[1], v[2]), new Vector3f(v[3], v[4], v[5]),
                        new CuboidFace.UVs(v[6], v[7], v[8], v[9]), Quadrant.R0, material, Direction.valueOf(fields[0]),
                        state, null);
                var row = new StringBuilder("Q " + q.direction().name());
                for (int i = 0; i < 4; ++i) {
                    var p = q.position(i);
                    long uv = q.packedUV(i);
                    row.append(' ').append(p.x() * 16).append(' ').append(p.y() * 16).append(' ').append(p.z() * 16)
                            .append(' ').append(UVPair.unpackU(uv) * 256).append(' ').append(UVPair.unpackV(uv) * 256);
                }
                System.out.println(row);
            }
        }
    }
}
