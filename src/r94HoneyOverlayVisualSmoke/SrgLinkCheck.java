import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import javax.imageio.ImageIO;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Reads bytes only: no loading/initializing Minecraft, Forge, or LWJGL classes. Not in the sidecar. */
public final class SrgLinkCheck {
    private static final Map<String, ClassNode> TYPES = new HashMap<>();

    public static void main(String[] args) throws Exception {
        Set<String> refs = new HashSet<>();
        try (ZipFile jar = new ZipFile(args[0]); ZipFile port = new ZipFile(args[1])) {
            for (ZipEntry e : java.util.Collections.list(jar.entries())) {
                if (!e.getName().endsWith(".class")) continue;
                try (InputStream in = jar.getInputStream(e)) {
                    for (MethodNode method : parse(in).methods) for (AbstractInsnNode instruction : method.instructions.toArray()) {
                        if (instruction instanceof MethodInsnNode) {
                            MethodInsnNode m = (MethodInsnNode) instruction;
                            resolve(refs, m.owner, m.name, m.desc, true);
                        } else if (instruction instanceof FieldInsnNode) {
                            FieldInsnNode f = (FieldInsnNode) instruction;
                            resolve(refs, f.owner, f.name, f.desc, false);
                        }
                    }
                }
            }
            // Freeze Java ImageIO channel bytes: same decoder used by stock TextureUtil.readBufferedImage.
            for (String stem : new String[]{"honey", "custom_honey"}) {
                ZipEntry entry = port.getEntry("assets/resourcefulbees/textures/block/honey/" + stem + "_underwater.png");
                try (InputStream in = port.getInputStream(entry)) {
                    BufferedImage img = ImageIO.read(in);
                    MessageDigest digest = MessageDigest.getInstance("SHA-256");
                    for (int y = 0; y < img.getHeight(); ++y) for (int x = 0; x < img.getWidth(); ++x) {
                        int argb = img.getRGB(x, y);
                        digest.update(new byte[]{(byte)(argb >> 16), (byte)(argb >> 8), (byte)argb, (byte)(argb >> 24)});
                    }
                    StringBuilder hex = new StringBuilder();
                    for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
                    System.out.println("IMAGEIO_RGBA " + stem + " " + hex);
                }
            }
        }
        System.out.println("PASS_SRGLINK " + refs.size() + " distinct Minecraft/Forge/LWJGL accesses");
    }

    private static void resolve(Set<String> refs, String owner, String name, String desc, boolean method) throws Exception {
        if (!owner.startsWith("net/minecraft/") && !owner.startsWith("net/minecraftforge/") && !owner.startsWith("org/lwjgl/")) return;
        String ref = owner + "." + name + " " + desc;
        if (refs.add(ref) && !member(owner, name, desc, method)) throw new AssertionError("Missing SRG link: " + ref);
    }

    private static boolean member(String owner, String name, String desc, boolean method) throws Exception {
        if (owner == null) return false;
        ClassNode c = TYPES.get(owner);
        if (c == null) {
            try (InputStream in = ClassLoader.getSystemResourceAsStream(owner + ".class")) {
                if (in == null) throw new AssertionError("Missing stock class: " + owner);
                c = parse(in);
            }
            TYPES.put(owner, c);
        }
        if (method) {
            for (MethodNode m : c.methods) if (m.name.equals(name) && m.desc.equals(desc)) return true;
            if (name.equals("<init>")) return false;
        } else {
            for (FieldNode f : c.fields) if (f.name.equals(name) && f.desc.equals(desc)) return true;
        }
        for (String i : c.interfaces) if (member(i, name, desc, method)) return true;
        return member(c.superName, name, desc, method);
    }

    private static ClassNode parse(InputStream in) throws Exception {
        ClassNode c = new ClassNode();
        new ClassReader(in).accept(c, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return c;
    }
}
