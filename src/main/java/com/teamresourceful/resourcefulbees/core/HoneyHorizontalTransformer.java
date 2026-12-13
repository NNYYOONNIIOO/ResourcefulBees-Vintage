package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Apply the honey block speed factor after the physical move, not to its requested displacement. */
public final class HoneyHorizontalTransformer implements IClassTransformer {
    private static final String ENTITY = "net/minecraft/entity/Entity";
    private static final String WORLD = "net/minecraft/world/World";
    private static final String PROFILER = "net/minecraft/profiler/Profiler";
    private static final String HOOK = "com/teamresourceful/resourcefulbees/honey/HoneyHorizontalHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !"net.minecraft.entity.Entity".equals(transformedName)) return bytes;
        ClassReader reader = new ClassReader(bytes);
        ClassNode entity = new ClassNode();
        reader.accept(entity, 0);
        for (MethodNode method : entity.methods) {
            if (!named(method.name, "move", "func_70091_d") || !"(Lnet/minecraft/entity/MoverType;DDD)V".equals(method.desc)) continue;
            AbstractInsnNode anchor = physicalEpilogue(method);
            if (anchor == null) break;
            InsnList hook = new InsnList();
            hook.add(new VarInsnNode(Opcodes.ALOAD, 0));
            hook.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOK, "afterMove", "(L" + ENTITY + ";)V", false));
            // Before this.world.profiler.endSection(); outside the shared return of the no-clip and piston paths.
            // The epilogue stack is empty; no new labels or stack-map frames are needed.
            method.instructions.insertBefore(anchor, hook);
            method.maxStack = Math.max(method.maxStack, 1);
            ClassWriter writer = new ClassWriter(reader, 0);
            entity.accept(writer);
            return writer.toByteArray();
        }
        LogManager.getLogger("Resourceful Bees").warn("Skipped honey horizontal speed: unexpected Entity.move epilogue");
        return bytes;
    }

    private static AbstractInsnNode physicalEpilogue(MethodNode method) {
        AbstractInsnNode found = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (insn.getOpcode() != Opcodes.INVOKEVIRTUAL) continue;
            MethodInsnNode call = (MethodInsnNode) insn;
            if (!PROFILER.equals(call.owner) || !"()V".equals(call.desc) || !named(call.name, "endSection", "func_76319_b")) continue;
            AbstractInsnNode ret = adjacent(call, true);
            if (ret == null || ret.getOpcode() != Opcodes.RETURN) continue;
            AbstractInsnNode profiler = adjacent(call, false);
            if (!field(profiler, WORLD, PROFILER, "profiler", "field_72984_F")) continue;
            AbstractInsnNode world = adjacent(profiler, false);
            if (!field(world, ENTITY, WORLD, "world", "field_70170_p")) continue;
            AbstractInsnNode self = adjacent(world, false);
            if (self == null || self.getOpcode() != Opcodes.ALOAD || ((VarInsnNode) self).var != 0) continue;
            if (found != null) return null;
            found = self;
        }
        return found;
    }

    private static boolean field(AbstractInsnNode insn, String owner, String type, String mcp, String srg) {
        if (insn == null || insn.getOpcode() != Opcodes.GETFIELD) return false;
        FieldInsnNode field = (FieldInsnNode) insn;
        return owner.equals(field.owner) && ("L" + type + ";").equals(field.desc) && named(field.name, mcp, srg);
    }

    private static boolean named(String actual, String mcp, String srg) {
        return mcp.equals(actual) || srg.equals(actual);
    }

    private static AbstractInsnNode adjacent(AbstractInsnNode insn, boolean forward) {
        do { insn = forward ? insn.getNext() : insn.getPrevious(); } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }
}
