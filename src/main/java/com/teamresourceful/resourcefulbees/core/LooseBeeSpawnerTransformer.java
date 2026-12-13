package com.teamresourceful.resourcefulbees.core;

import net.minecraft.launchwrapper.IClassTransformer;
import org.apache.logging.log4j.LogManager;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/** Wire the Resourceful Bees policy into the existing Forge loop without replacing its control flow. */
public final class LooseBeeSpawnerTransformer implements IClassTransformer, Opcodes {
    private static final String SPAWNER = "net/minecraft/world/WorldEntitySpawner";
    private static final String WORLD = "net/minecraft/world/WorldServer";
    private static final String CATEGORY = "Lnet/minecraft/entity/EnumCreatureType;";
    private static final String ROW = "Lnet/minecraft/world/biome/Biome$SpawnListEntry;";
    private static final String ITERATOR = "Ljava/util/Iterator;";
    private static final String LIVING = "Lnet/minecraft/entity/EntityLiving;";
    private static final String CONTEXT = "L" + WORLD + ";" + CATEGORY;
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/worldgen/LooseBeeSpawnHooks";

    @Override
    public byte[] transform(String name, String transformedName, byte[] bytes) {
        if (bytes == null || !SPAWNER.replace('/', '.').equals(transformedName)) return bytes;
        try {
            ClassReader reader = new ClassReader(bytes);
            ClassNode node = new ClassNode();
            reader.accept(node, 0);
            require(SPAWNER.equals(node.name), "class name");
            MethodNode live = null;
            for (MethodNode method : node.methods) {
                if (("func_77192_a".equals(method.name) || "findChunksForSpawning".equals(method.name))
                        && ("(L" + WORLD + ";ZZZ)I").equals(method.desc)) {
                    require(live == null, "duplicate live method");
                    live = method;
                }
            }
            require(live != null && (live.access & ACC_STATIC) == 0, "live method");
            for (AbstractInsnNode insn : live.instructions.toArray()) {
                if (insn instanceof MethodInsnNode && HOOKS.equals(((MethodInsnNode) insn).owner)) return bytes;
            }
            patch(live);
            // Keep the existing frames. All hooks are straight-line and leave the original stack/locals at labels.
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            node.accept(writer);
            return writer.toByteArray();
        } catch (IllegalStateException shape) {
            LogManager.getLogger("Resourceful Bees").warn("Kept Forge's loose bee spawning: {}", shape.getMessage());
            return bytes;
        }
    }

    private static void patch(MethodNode live) {
        MethodInsnNode count = call(live, INVOKEVIRTUAL, WORLD, "(" + CATEGORY + "Z)I", "countEntities");
        MethodInsnNode max = call(live, INVOKEVIRTUAL, "net/minecraft/entity/EnumCreatureType", "()I",
                "func_75601_b", "getMaxNumberOfCreature");
        int category = local(prev(prev(count)), ALOAD);
        int globalCount = local(next(count), ISTORE);
        require(local(prev(prev(prev(count))), ALOAD) == 1 && op(prev(count), ICONST_1)
                && local(prev(max), ALOAD) == category, "for-spawn category count");
        AbstractInsnNode scan = next(max), mul = next(scan), divisor = next(mul), div = next(divisor);
        AbstractInsnNode limitStore = next(div), loadCount = next(limitStore), loadLimit = next(loadCount);
        AbstractInsnNode gate = next(loadLimit);
        require(op(scan, ILOAD) && op(mul, IMUL) && op(divisor, GETSTATIC) && op(div, IDIV)
                && local(loadCount, ILOAD) == globalCount && local(loadLimit, ILOAD) == local(limitStore, ISTORE)
                && op(gate, IF_ICMPGT), "global cap comparison");

        MethodInsnNode iterator = call(live, INVOKEVIRTUAL, "java/util/ArrayList", "()" + ITERATOR, "iterator");
        int cursor = local(next(iterator), ASTORE);
        AbstractInsnNode hasNext = next(next(next(iterator)));
        require(local(next(next(iterator)), ALOAD) == cursor && isCall(hasNext, INVOKEINTERFACE,
                "java/util/Iterator", "()Z", "hasNext"), "shuffled chunk cursor");

        MethodInsnNode random = call(live, INVOKESTATIC, "java/lang/Math", "()D", "random");
        MethodInsnNode ceil = call(live, INVOKESTATIC, "net/minecraft/util/math/MathHelper", "(D)I", "func_76143_f", "ceil");
        AbstractInsnNode four = next(random);
        int budget = local(next(ceil), ISTORE);
        AbstractInsnNode zero = next(next(ceil)), storeAttempt = next(zero), loadAttempt = next(storeAttempt);
        require(four instanceof LdcInsnNode && Double.valueOf(4).equals(((LdcInsnNode) four).cst)
                && op(next(four), DMUL) && next(next(four)) == ceil && op(zero, ICONST_0)
                && local(loadAttempt, ILOAD) == local(storeAttempt, ISTORE)
                && local(next(loadAttempt), ILOAD) == budget && op(next(next(loadAttempt)), IF_ICMPGE), "pack budget loop");

        MethodInsnNode choice = call(live, INVOKEVIRTUAL, WORLD, "(" + CATEGORY + "Lnet/minecraft/util/math/BlockPos;)" + ROW,
                "func_175734_a", "getSpawnListEntryForTypeAt");
        AbstractInsnNode rowStore = next(choice);
        int row = local(rowStore, ASTORE);
        require(local(prev(prev(choice)), ALOAD) == category && local(next(rowStore), ALOAD) == row
                && op(next(next(rowStore)), IFNONNULL), "selected spawn row");

        MethodInsnNode insert = call(live, INVOKEVIRTUAL, WORLD, "(Lnet/minecraft/entity/Entity;)Z", "func_72838_d", "spawnEntity");
        int entity = local(prev(insert), ALOAD);
        AbstractInsnNode discardResult = next(insert);
        require(local(prev(prev(insert)), ALOAD) == 1 && prev(prev(prev(insert))) instanceof IincInsnNode
                && op(discardResult, POP), "insertion result");
        IincInsnNode increment = (IincInsnNode) prev(prev(prev(insert)));
        MethodInsnNode packCap = call(live, INVOKESTATIC, "net/minecraftforge/event/ForgeEventFactory",
                "(" + LIVING + ")I", "getMaxSpawnPackSize");
        require(increment.incr == 1 && local(prev(packCap), ALOAD) == entity
                && local(prev(prev(packCap)), ILOAD) == increment.var && op(next(packCap), IF_ICMPLT), "chunk counter");
        require(before(gate, iterator) && before(iterator, random) && before(random, choice)
                && before(choice, increment) && before(insert, packCap), "live loop ordering");

        live.instructions.insertBefore(gate, context(category, "highestAllowedCount", "(I" + CONTEXT + ")I"));
        live.instructions.insert(iterator, context(category, "eligibleChunks", "(" + ITERATOR + CONTEXT + ")" + ITERATOR));
        live.instructions.insertBefore(random, context(category, "initialRandom", "(" + CONTEXT + ")D"));
        live.instructions.remove(random);
        InsnList newBudget = new InsnList();
        newBudget.add(new VarInsnNode(ILOAD, budget));
        newBudget.add(new VarInsnNode(ALOAD, row));
        newBudget.add(context(category, "selectedBudget", "(I" + ROW + CONTEXT + ")I"));
        newBudget.add(new VarInsnNode(ISTORE, budget));
        live.instructions.insert(rowStore, newBudget);

        InsnList confirmedInsert = new InsnList();
        confirmedInsert.add(new VarInsnNode(ALOAD, cursor));
        confirmedInsert.add(new VarInsnNode(ALOAD, entity));
        confirmedInsert.add(hook("insertionDelta", "(Z" + ITERATOR + LIVING + ")I"));
        confirmedInsert.add(new VarInsnNode(ILOAD, increment.var));
        confirmedInsert.add(new InsnNode(IADD));
        confirmedInsert.add(new VarInsnNode(ISTORE, increment.var));
        live.instructions.insert(insert, confirmedInsert);
        live.instructions.remove(discardResult);
        live.instructions.remove(increment);
    }

    private static InsnList context(int category, String name, String desc) {
        InsnList args = new InsnList();
        args.add(new VarInsnNode(ALOAD, 1));
        args.add(new VarInsnNode(ALOAD, category));
        args.add(hook(name, desc));
        return args;
    }

    private static MethodInsnNode hook(String name, String desc) {
        return new MethodInsnNode(INVOKESTATIC, HOOKS, name, desc, false);
    }

    private static MethodInsnNode call(MethodNode method, int opcode, String owner, String desc, String... names) {
        MethodInsnNode found = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (isCall(insn, opcode, owner, desc, names)) {
                require(found == null, "duplicate " + names[0]);
                found = (MethodInsnNode) insn;
            }
        }
        require(found != null, "missing " + names[0]);
        return found;
    }

    private static boolean isCall(AbstractInsnNode insn, int opcode, String owner, String desc, String... names) {
        if (!(insn instanceof MethodInsnNode) || !op(insn, opcode)) return false;
        MethodInsnNode call = (MethodInsnNode) insn;
        if (!owner.equals(call.owner) || !desc.equals(call.desc)) return false;
        for (String name : names) if (name.equals(call.name)) return true;
        return false;
    }

    private static int local(AbstractInsnNode insn, int opcode) {
        require(insn instanceof VarInsnNode && op(insn, opcode), "unexpected local opcode " + opcode);
        return ((VarInsnNode) insn).var;
    }

    private static boolean before(AbstractInsnNode first, AbstractInsnNode second) {
        for (AbstractInsnNode n = first.getNext(); n != null; n = n.getNext()) if (n == second) return true;
        return false;
    }

    private static boolean op(AbstractInsnNode insn, int opcode) {
        return insn != null && insn.getOpcode() == opcode;
    }

    private static AbstractInsnNode next(AbstractInsnNode insn) {
        if (insn != null) do { insn = insn.getNext(); } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static AbstractInsnNode prev(AbstractInsnNode insn) {
        if (insn != null) do { insn = insn.getPrevious(); } while (insn != null && insn.getOpcode() < 0);
        return insn;
    }

    private static void require(boolean matched, String stage) {
        if (!matched) throw new IllegalStateException("unexpected live spawner shape at " + stage);
    }
}
