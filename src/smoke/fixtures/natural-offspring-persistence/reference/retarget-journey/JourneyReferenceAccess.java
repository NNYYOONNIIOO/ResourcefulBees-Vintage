import java.io.IOException;
import java.lang.classfile.AccessFlags;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.MethodModel;
import java.lang.classfile.attribute.InnerClassInfo;
import java.lang.classfile.attribute.InnerClassesAttribute;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipFile;

/** Apply the donor's BeePollinateGoal and isHiveValid access rules to the probe classpath; do not change method bodies. */
public final class JourneyReferenceAccess {
    private static final String PACKAGE = "net/minecraft/world/entity/animal/bee/";
    private static final String GOAL = PACKAGE + "Bee$BeePollinateGoal";
    private static final ClassTransform INNER_FLAGS = (out, element) -> {
        if (element instanceof InnerClassesAttribute inner) {
            out.with(InnerClassesAttribute.of(inner.classes().stream().map(entry ->
                    entry.innerClass().asInternalName().equals(GOAL)
                            ? InnerClassInfo.of(entry.innerClass(), entry.outerClass(), entry.innerName(), publicFlags(entry.flagsMask()))
                            : entry).toList()));
        } else out.with(element);
    };

    public static void main(String[] args) throws IOException {
        var files = ClassFile.of();
        var dir = Path.of(args[1]);
        Files.createDirectories(dir.resolve(PACKAGE));
        try (var jar = new ZipFile(args[0])) {
            // The 26.3 bundle is signed: replace the whole package in the probe copy, not just one class.
            for (var entry : jar.stream().filter(e -> e.getName().startsWith(PACKAGE) && e.getName().endsWith(".class")
                    && !e.getName().substring(PACKAGE.length()).contains("/")).toList()) {
                var name = entry.getName();
                byte[] bytes;
                try (var input = jar.getInputStream(entry)) { bytes = input.readAllBytes(); }
                if (name.equals(PACKAGE + "Bee.class")) {
                    var model = files.parse(bytes);
                    var methods = model.methods().stream().filter(JourneyReferenceAccess::hiveRule).toList();
                    if (methods.size() != 1 || !methods.getFirst().flags().has(AccessFlag.PRIVATE)) {
                        throw new IllegalStateException("Expected the pinned private Bee.isHiveValid()Z");
                    }
                    bytes = files.transformClass(model, INNER_FLAGS.andThen(
                            ClassTransform.transformingMethods(JourneyReferenceAccess::hiveRule, (out, element) -> {
                                if (element instanceof AccessFlags flags) out.withFlags(publicFlags(flags.flagsMask()));
                                else out.with(element);
                            })));
                }
                if (name.equals(GOAL + ".class")) {
                    var model = files.parse(bytes);
                    var methods = model.methods().stream().filter(JourneyReferenceAccess::accessRule).toList();
                    if (methods.size() != 3 || methods.stream().filter(m -> m.flags().has(AccessFlag.PRIVATE)).count() != 2) {
                        throw new IllegalStateException("Expected the pinned BeePollinateGoal constructor and two private methods");
                    }
                    var classAccess = (ClassTransform) (out, element) -> {
                        if (element instanceof AccessFlags flags) out.withFlags(publicFlags(flags.flagsMask()));
                        else out.with(element);
                    };
                    bytes = files.transformClass(model, classAccess.andThen(INNER_FLAGS).andThen(
                            ClassTransform.transformingMethods(JourneyReferenceAccess::accessRule, (out, element) -> {
                                if (element instanceof AccessFlags flags) out.withFlags(publicFlags(flags.flagsMask()));
                                else out.with(element);
                            })));
                }
                Files.write(dir.resolve(name), bytes);
            }
        }
    }

    private static int publicFlags(int flags) {
        return (flags & ~(ClassFile.ACC_PRIVATE | ClassFile.ACC_PROTECTED)) | ClassFile.ACC_PUBLIC;
    }

    private static boolean hiveRule(MethodModel method) {
        return method.methodName().equalsString("isHiveValid") && method.methodType().equalsString("()Z");
    }

    private static boolean accessRule(MethodModel method) {
        var name = method.methodName();
        var desc = method.methodType();
        return name.equalsString("<init>") && desc.equalsString("(L" + PACKAGE + "Bee;)V")
                || name.equalsString("isPollinating") && desc.equalsString("()Z")
                || name.equalsString("stopPollinating") && desc.equalsString("()V");
    }
}
