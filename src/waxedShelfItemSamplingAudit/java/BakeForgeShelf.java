import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Paths;
import javax.imageio.ImageIO;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.BlockPartFace;
import net.minecraft.client.renderer.block.model.FaceBakery;
import net.minecraft.client.renderer.block.model.ModelRotation;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.util.EnumFacing;
import org.lwjgl.util.vector.Vector3f;

/** Calls the mapped Forge 2859 CPU baker only. No client, texture upload or GL context. */
public final class BakeForgeShelf {
    private static final class Sprite extends TextureAtlasSprite {
        Sprite(BufferedImage image) {
            super("resourcefulbees:block/waxed_shelf");
            setIconWidth(image.getWidth());
            setIconHeight(image.getHeight());
            initSprite(256, 256, 0, 0, false);
        }
    }

    public static void main(String[] args) throws Exception {
        BufferedImage image = ImageIO.read(Paths.get(args[0]).toFile());
        Sprite sprite = new Sprite(image);
        for (int y = 0; y < image.getHeight(); ++y) {
            StringBuilder row = new StringBuilder("A " + y);
            for (int x = 0; x < image.getWidth(); ++x) row.append(' ').append(Integer.toHexString(image.getRGB(x, y)));
            System.out.println(row);
        }
        FaceBakery baker = new FaceBakery();
        for (String line : Files.readAllLines(Paths.get(args[1]))) {
            String[] fields = line.split(" ");
            float[] v = new float[10];
            for (int i = 0; i < v.length; ++i) v[i] = Float.parseFloat(fields[i + 1]);
            EnumFacing face = EnumFacing.valueOf(fields[0]);
            BlockPartFace part = new BlockPartFace(null, -1, "#all",
                    new BlockFaceUV(new float[] {v[6], v[7], v[8], v[9]}, 0));
            BakedQuad q = baker.makeBakedQuad(new Vector3f(v[0], v[1], v[2]), new Vector3f(v[3], v[4], v[5]),
                    part, sprite, face, ModelRotation.X0_Y0, null, false, true);
            int[] data = q.getVertexData();
            StringBuilder row = new StringBuilder("Q " + q.getFace().name());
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
