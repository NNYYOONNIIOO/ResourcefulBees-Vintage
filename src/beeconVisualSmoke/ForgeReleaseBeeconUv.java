package com.teamresourceful.resourcefulbees.client;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntUnaryOperator;
import java.util.zip.ZipFile;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

/** Executes the published geometry instructions on the cached MCP buffer, without invoking render/GL. */
final class ForgeReleaseBeeconUv extends ClassLoader implements Opcodes {
    private static final String CLIENT = "net/minecraft/client/renderer/";
    private static final String BUFFER = CLIENT + "BufferBuilder";
    private static final String SPRITE = CLIENT + "texture/TextureAtlasSprite";
    private static final String OWNER = "com/teamresourceful/resourcefulbees/client/RenderBeecon";
    private static final String WITNESS = OWNER + "$OfflineGeometry";
    private static final String APPEND = "(L" + BUFFER + ";L" + SPRITE + ";D)V";
    private static final String QUAD = "(L" + BUFFER + ";DDDDDDDDDDDDFFFF)V";

    private ForgeReleaseBeeconUv() { super(ForgeReleaseBeeconUv.class.getClassLoader()); }

    static Method read(Path jar, boolean stock) throws Exception {
        ClassNode released = new ClassNode(ASM6);
        try (ZipFile zip = new ZipFile(jar.toFile()); InputStream code = zip.getInputStream(zip.getEntry(OWNER + ".class"))) {
            new ClassReader(code).accept(released, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        }
        check(OWNER.equals(released.name), "Wrong reobfuscated renderer");
        List<AbstractInsnNode> render = opcodes(method(released, "renderFluid", "(Lnet/minecraftforge/fluids/FluidStack;DDDD)V"));
        int begin = call(render, BUFFER, "func_181668_a", "(IL" + CLIENT + "vertex/VertexFormat;)V");
        int draw = call(render, CLIENT + "Tessellator", "func_78381_a", "()V");
        check(begin < draw, "Missing buffer begin/draw ordering");

        ClassWriter clazz = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        clazz.visit(V1_8, ACC_PUBLIC | ACC_FINAL, WITNESS, null, "java/lang/Object", null);
        MethodNode append = new MethodNode(ASM6, ACC_PUBLIC | ACC_STATIC, "appendFluid", APPEND, null, null);
        append.visitCode();
        if (stock) {
            // R54 takes height from slot 8, sprite from 10, buffer from 23. Keep both published
            // straight-line geometry spans (before bindTexture and after begin), skipping GL only.
            JumpInsnNode nonnull = (JumpInsnNode) render.get(5);
            check(nonnull.getOpcode() == IFNONNULL, "Changed sprite guard");
            AbstractInsnNode afterGuard = nonnull.label.getNext();
            int prelude = render.indexOf(afterGuard);
            int bind = call(render, OWNER, "func_147499_a", "(Lnet/minecraft/util/ResourceLocation;)V");
            check(prelude == 7 && bind > prelude + 2 && render.get(bind - 2).getOpcode() == ALOAD
                    && render.get(bind - 1).getOpcode() == GETSTATIC, "Changed R54 prelude");
            check(render.get(draw - 1).getOpcode() == ALOAD, "Changed R54 draw call");
            List<AbstractInsnNode> faces = render.subList(begin + 1, draw - 1);
            check(faces.stream().filter(n -> isCall(n, OWNER, "quad", QUAD)).count() == 6, "Changed R54 faces");
            IntUnaryOperator locals = slot -> {
                if (slot == 23) return 0;
                if (slot == 10) return 1;
                if (slot == 8) return 2;
                if (slot >= 11 && slot <= 21) return slot - 7;
                throw new AssertionError("Unexpected R54 geometry local: " + slot);
            };
            copy(render.subList(prelude, bind - 2), append, locals);
            copy(faces, append, locals);
            append.visitInsn(RETURN);
        } else {
            int delegate = call(render, OWNER, "appendFluid", APPEND);
            check(delegate == begin + 4 && draw == delegate + 2
                    && render.get(delegate).getOpcode() == INVOKESTATIC
                    && local(render.get(begin - 3), ALOAD, 12) && local(render.get(begin + 1), ALOAD, 12)
                    && local(render.get(begin + 2), ALOAD, 10) && local(render.get(begin + 3), DLOAD, 8),
                    "Published renderer does not directly submit candidate buffer/sprite/height");
            List<AbstractInsnNode> geometry = opcodes(method(released, "appendFluid", APPEND));
            check(geometry.stream().filter(n -> isCall(n, OWNER, "quad", QUAD)).count() == 6, "Changed candidate faces");
            copy(geometry, append, slot -> slot);
        }
        append.accept(clazz);
        MethodNode quad = new MethodNode(ASM6, ACC_PRIVATE | ACC_STATIC, "quad", QUAD, null, null);
        copy(opcodes(method(released, "quad", QUAD)), quad, slot -> slot);
        quad.accept(clazz);
        byte[] geometry = clazz.toByteArray();
        Class<?> detached = new ForgeReleaseBeeconUv().defineClass(WITNESS.replace('/', '.'), geometry, 0, geometry.length);
        return detached.getMethod("appendFluid", BufferBuilder.class, TextureAtlasSprite.class, double.class);
    }

    private static void copy(List<AbstractInsnNode> instructions, MethodNode out, IntUnaryOperator locals) {
        for (AbstractInsnNode instruction : instructions) {
            if (instruction instanceof VarInsnNode) {
                VarInsnNode var = (VarInsnNode) instruction;
                out.visitVarInsn(var.getOpcode(), locals.applyAsInt(var.var));
            } else if (instruction instanceof MethodInsnNode) {
                MethodInsnNode m = (MethodInsnNode) instruction;
                if (isCall(m, OWNER, "quad", QUAD)) out.visitMethodInsn(INVOKESTATIC, WITNESS, m.name, m.desc, false);
                else out.visitMethodInsn(m.getOpcode(), m.owner, mapped(m), m.desc, false);
            } else {
                check(instruction.getType() == AbstractInsnNode.INSN || instruction.getType() == AbstractInsnNode.LDC_INSN,
                        "Unexpected non-geometry opcode: " + instruction.getOpcode());
                instruction.accept(out);
            }
        }
    }

    private static String mapped(MethodInsnNode m) {
        if (SPRITE.equals(m.owner)) switch (m.name + m.desc) {
            case "func_94209_e()F": return "getMinU";
            case "func_94212_f()F": return "getMaxU";
            case "func_94206_g()F": return "getMinV";
            case "func_94210_h()F": return "getMaxV";
            case "func_94214_a(D)F": return "getInterpolatedU";
            case "func_94207_b(D)F": return "getInterpolatedV";
        }
        if (BUFFER.equals(m.owner)) switch (m.name + m.desc) {
            case "func_181662_b(DDD)Lnet/minecraft/client/renderer/BufferBuilder;": return "pos";
            case "func_187315_a(DD)Lnet/minecraft/client/renderer/BufferBuilder;": return "tex";
            case "func_181675_d()V": return "endVertex";
        }
        throw new AssertionError("Unexpected release geometry call: " + m.owner + "." + m.name + m.desc);
    }

    private static MethodNode method(ClassNode owner, String name, String desc) {
        return owner.methods.stream().filter(m -> name.equals(m.name) && desc.equals(m.desc)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing release method: " + name + desc));
    }

    private static List<AbstractInsnNode> opcodes(MethodNode method) {
        List<AbstractInsnNode> result = new ArrayList<>();
        for (AbstractInsnNode n = method.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n.getOpcode() >= 0) result.add(n);
        }
        return result;
    }

    private static int call(List<AbstractInsnNode> instructions, String owner, String name, String desc) {
        int target = -1;
        for (int i = 0; i < instructions.size(); i++) if (isCall(instructions.get(i), owner, name, desc)) {
            check(target == -1, "Repeated release call: " + name);
            target = i;
        }
        check(target >= 0, "Missing release call: " + name + desc);
        return target;
    }

    private static boolean local(AbstractInsnNode node, int opcode, int slot) {
        return node instanceof VarInsnNode && node.getOpcode() == opcode && ((VarInsnNode) node).var == slot;
    }

    private static boolean isCall(AbstractInsnNode instruction, String owner, String name, String desc) {
        if (!(instruction instanceof MethodInsnNode)) return false;
        MethodInsnNode m = (MethodInsnNode) instruction;
        return owner.equals(m.owner) && name.equals(m.name) && desc.equals(m.desc);
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
