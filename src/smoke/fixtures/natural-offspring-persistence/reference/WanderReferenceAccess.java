import java.io.IOException;
import java.lang.classfile.AccessFlags;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.MethodModel;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

/** Apply only the donor's public Bee.isHiveValid() access transformer to the probe classpath. */
public final class WanderReferenceAccess {
    public static void main(String[] args) throws IOException {
        String name = "net/minecraft/world/entity/animal/bee/Bee.class";
        ClassFile files = ClassFile.of();
        try (var jar = new ZipFile(args[0]); var entry = jar.getInputStream(jar.getEntry(name))) {
            var model = files.parse(entry.readAllBytes());
            var matching = model.methods().stream().filter(WanderReferenceAccess::target).toList();
            if (matching.size() != 1 || !matching.getFirst().flags().has(AccessFlag.PRIVATE)) {
                throw new IllegalStateException("Expected the pinned private Bee.isHiveValid()Z");
            }
            byte[] patched = files.transformClass(model, ClassTransform.transformingMethods(WanderReferenceAccess::target,
                    (out, element) -> {
                        if (element instanceof AccessFlags flags) {
                            out.withFlags((flags.flagsMask() & ~ClassFile.ACC_PRIVATE) | ClassFile.ACC_PUBLIC);
                        } else out.with(element);
                    }));
            Path output = Path.of(args[1]).resolve(name);
            Files.createDirectories(output.getParent());
            Files.write(output, patched);
            // Keep the whole package's signer identity consistent, without changing the pinned JAR.
            String pkg = name.substring(0, name.lastIndexOf('/') + 1);
            for (var sibling : jar.stream().filter(e -> e.getName().startsWith(pkg) && e.getName().endsWith(".class")
                    && !e.getName().substring(pkg.length()).contains("/") && !e.getName().equals(name)).toList()) {
                try (var source = jar.getInputStream(sibling)) {
                    Files.copy(source, Path.of(args[1]).resolve(sibling.getName()));
                }
            }
        }
    }

    private static boolean target(MethodModel method) {
        return method.methodName().equalsString("isHiveValid") && method.methodType().equalsString("()Z");
    }
}
