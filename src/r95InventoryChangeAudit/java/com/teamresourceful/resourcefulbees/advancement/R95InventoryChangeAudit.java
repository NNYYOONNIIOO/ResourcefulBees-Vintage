package com.teamresourceful.resourcefulbees.advancement;

import com.teamresourceful.resourcefulbees.core.R95InventoryChangeTransformer;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.util.CheckClassAdapter;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Paths;
import java.util.zip.ZipFile;

/** Offline launcher: only the real detection class and Forge's event hierarchy are woven. */
public final class R95InventoryChangeAudit {
    private static final String CONTAINER = "net.minecraft.inventory.Container";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/advancement/ChangedInventoryStackHooks";
    private static final String FIXTURE = "com.teamresourceful.resourcefulbees.advancement.R95InventoryChangeFixture";
    private static final R95InventoryChangeTransformer TRANSFORMER = new R95InventoryChangeTransformer();

    public static void main(String[] args) throws Exception {
        if (args.length != 3 || !(args[0].equals("stock") || args[0].equals("woven"))) {
            throw new IllegalArgumentException("usage: R95InventoryChangeAudit <stock|woven> <mapped Forge jar> <SRG Forge jar>");
        }
        byte[] mapped = container(args[1]);
        byte[] woven = checkTransform(mapped, "detectAndSendChanges");
        checkTransform(container(args[2]), "func_75142_b");
        URL[] urls = ((URLClassLoader) R95InventoryChangeAudit.class.getClassLoader()).getURLs();
        try (FixtureLoader loader = new FixtureLoader(urls, args[0].equals("woven") ? woven : mapped)) {
            Thread.currentThread().setContextClassLoader(loader);
            Class<?> junit = loader.loadClass("org.junit.runner.JUnitCore");
            junit.getMethod("main", String[].class).invoke(null, (Object) new String[]{FIXTURE});
        }
    }

    private static byte[] checkTransform(byte[] stock, String target) {
        byte[] woven = TRANSFORMER.transform(CONTAINER, CONTAINER, stock);
        require(woven != stock, "missed real anchor " + target);
        require(TRANSFORMER.transform(CONTAINER, CONTAINER, woven) == woven, "double weave " + target);
        require(TRANSFORMER.transform("Other", "Other", stock) == stock, "wrong class changed");
        StringWriter verification = new StringWriter();
        CheckClassAdapter.verify(new ClassReader(woven), false, new PrintWriter(verification));
        require(verification.toString().isEmpty(), verification.toString());
        ClassNode original = tree(stock);
        ClassNode result = tree(woven);
        MethodNode detect = result.methods.stream().filter(m -> m.name.equals(target) && m.desc.equals("()V")).findFirst().get();
        int begin = 0, read = 0, end = 0;
        for (AbstractInsnNode insn : detect.instructions.toArray()) {
            if (!(insn instanceof MethodInsnNode) || !HOOK.equals(((MethodInsnNode) insn).owner)) continue;
            switch (((MethodInsnNode) insn).name) {
                case "begin": begin++; break;
                case "read": read++; break;
                case "end": end++; break;
                default: throw new AssertionError("unexpected hook");
            }
        }
        require(begin == 1 && read == 1 && end == 2 && detect.tryCatchBlocks.size() == 1, "wrong hook shape " + target);
        require(original.fields.size() == result.fields.size() && original.methods.size() == result.methods.size(), "class schema changed");
        // Make the stock anchor unrecognizable without changing the method's instruction count.
        MethodNode broken = original.methods.stream().filter(m -> m.name.equals(target) && m.desc.equals("()V")).findFirst().get();
        for (AbstractInsnNode insn : broken.instructions.toArray()) {
            if (insn instanceof MethodInsnNode && ((MethodInsnNode) insn).name.equals("areItemStacksEqualUsingNBTShareTag")) {
                ((MethodInsnNode) insn).name = "unrecognizedShareTagCall";
            }
        }
        ClassWriter writer = new ClassWriter(0);
        original.accept(writer);
        byte[] negative = writer.toByteArray();
        require(TRANSFORMER.transform(CONTAINER, CONTAINER, negative) == negative, "bad anchor accepted " + target);
        System.out.println("Verified " + target + ": unique mapped/SRG hook shape, idempotence, and bad-anchor rejection");
        return woven;
    }

    private static ClassNode tree(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] container(String path) throws IOException {
        try (ZipFile jar = new ZipFile(Paths.get(path).toFile())) {
            return read(jar.getInputStream(jar.getEntry(CONTAINER.replace('.', '/') + ".class")));
        }
    }

    private static byte[] read(InputStream input) throws IOException {
        try (InputStream in = input) {
            ByteArrayOutputStream result = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) != -1;) result.write(buffer, 0, n);
            return result.toByteArray();
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static final class FixtureLoader extends URLClassLoader {
        private final byte[] container;
        private final Object eventTransformer;
        private final Method transformEvent;

        private FixtureLoader(URL[] urls, byte[] container) throws ReflectiveOperationException {
            super(urls, null);
            this.container = container;
            Class<?> type = loadClass("net.minecraftforge.fml.common.asm.transformers.EventSubscriptionTransformer");
            eventTransformer = type.getConstructor().newInstance();
            transformEvent = type.getMethod("transform", String.class, String.class, byte[].class);
        }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            if (name.equals(CONTAINER)) return defineClass(name, container, 0, container.length);
            // The unlaunched Forge JAR otherwise shares Event's ListenerList across unrelated subclasses.
            if (!name.startsWith("net.minecraftforge.event.entity.")) return super.findClass(name);
            try {
                URL raw = findResource(name.replace('.', '/') + ".class");
                if (raw == null) throw new ClassNotFoundException(name);
                byte[] bytes = (byte[]) transformEvent.invoke(eventTransformer, name, name, read(raw.openStream()));
                return defineClass(name, bytes, 0, bytes.length);
            } catch (ReflectiveOperationException | IOException failure) {
                throw new ClassNotFoundException(name, failure);
            }
        }
    }
}
