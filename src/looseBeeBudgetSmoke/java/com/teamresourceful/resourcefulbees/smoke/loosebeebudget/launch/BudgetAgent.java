package com.teamresourceful.resourcefulbees.smoke.loosebeebudget.launch;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.security.MessageDigest;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Java 8 receives the class at defineClass, after LaunchWrapper/Forge/FFD transformers. */
public final class BudgetAgent implements Opcodes {
    private static final String SPAWNER = "net/minecraft/world/WorldEntitySpawner";
    private static final String WORLD = "net/minecraft/world/WorldServer";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/smoke/loosebeebudget/BudgetTrace";
    private static final String PRODUCTION_HOOKS = "com/teamresourceful/resourcefulbees/worldgen/LooseBeeSpawnHooks";
    private static final String FFD = "xy177/farmersfuturedelight/core/FFDGameplayHooks";
    private static final String POS = "Lnet/minecraft/util/math/BlockPos;";
    private static final String MUTABLE = "net/minecraft/util/math/BlockPos$MutableBlockPos";
    private static final String SPAWN_ROW = "Lnet/minecraft/world/biome/Biome$SpawnListEntry;";
    private static final String ITERATOR = "Ljava/util/Iterator;";
    private static final String DATA = "Lnet/minecraft/entity/IEntityLivingData;";
    private static final String LIVING = "Lnet/minecraft/entity/EntityLiving;";
    private static final String CATEGORY = "Lnet/minecraft/entity/EnumCreatureType;";
    private static final String CONTEXT = "L" + WORLD + ";" + CATEGORY;
    private static final String RESULT = "Lnet/minecraftforge/fml/common/eventhandler/Event$Result;";
    private static final String FORGE = "net/minecraftforge/event/ForgeEventFactory";

    public static void premain(String args, Instrumentation instrumentation) {
        boolean production = Boolean.getBoolean("rb.looseBeeBudget.production");
        instrumentation.addTransformer(new ClassFileTransformer() {
            @Override public byte[] transform(ClassLoader loader, String name, Class<?> redefining,
                                              ProtectionDomain domain, byte[] bytes) {
                if (!SPAWNER.equals(name)) return null;
                try {
                    byte[] patched = weave(bytes, production);
                    StringBuilder digest = new StringBuilder();
                    for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) {
                        digest.append(Character.forDigit((b >>> 4) & 15, 16));
                        digest.append(Character.forDigit(b & 15, 16));
                    }
                    System.setProperty("rb.looseBeeBudget.transformedInput", digest.toString());
                    return patched;
                } catch (Exception | LinkageError badShape) {
                    // Instrumentation treats exceptions as "no transform". Log the real reason;
                    // the case runner independently fails if no cap hook was reached.
                    badShape.printStackTrace(System.err);
                    return null;
                }
            }
        });
    }

    static byte[] weave(byte[] original) {
        return weave(original, false);
    }

    static byte[] weave(byte[] original, boolean production) {
        ClassNode cls = new ClassNode(ASM5);
        new ClassReader(original).accept(cls, 0);
        require(SPAWNER.equals(cls.name), "wrong input class");
        MethodNode live = method(cls, "(L" + WORLD + ";ZZZ)I", "func_77192_a", "findChunksForSpawning");
        String originDesc = "(Lnet/minecraft/world/World;II)" + POS;
        MethodNode sampler = method(cls, originDesc, "func_180621_a", "getRandomChunkPosition");
        call(sampler, "xy177/farmersfuturedelight/core/FFDHeightHooks", originDesc, "getRandomChunkPosition");
        MethodInsnNode origin = call(live, SPAWNER, originDesc, sampler.name);
        MethodInsnNode prepare = call(live, FFD, "(" + DATA + ")" + DATA, "prepareNaturalSpawnGroupData");
        MethodInsnNode finish = call(live, FFD, "(" + LIVING + DATA + ")" + DATA, "finishNaturalSpawn");
        MethodInsnNode check = call(live, FORGE, "(" + LIVING + "Lnet/minecraft/world/World;FFFZ)" + RESULT, "canEntitySpawn");
        MethodInsnNode selection = call(live, WORLD, "(" + CATEGORY + POS + ")" + SPAWN_ROW,
                "func_175734_a", "getSpawnListEntryForTypeAt");
        MethodInsnNode insert = call(live, WORLD, "(Lnet/minecraft/entity/Entity;)Z", "func_72838_d", "spawnEntity");
        MethodInsnNode limit = call(live, FORGE, "(" + LIVING + ")I", "getMaxSpawnPackSize");
        MethodInsnNode attempt = call(live, MUTABLE, "(III)L" + MUTABLE + ";", "func_181079_c", "setPos");
        MethodInsnNode ceil = call(live, "net/minecraft/util/math/MathHelper", "(D)I", "func_76143_f", "ceil");
        AbstractInsnNode multiply = previous(ceil), four = previous(multiply), math = previous(four);
        require(multiply.getOpcode() == DMUL && four instanceof LdcInsnNode
                && Double.valueOf(4).equals(((LdcInsnNode) four).cst), "initial draw multiplier changed");
        if (production) {
            require(invokes(math, PRODUCTION_HOOKS, "(" + CONTEXT + ")D", "initialRandom"), "missing production initial draw");
        } else {
            require(invokes(math, "java/lang/Math", "()D", "random"), "baseline requires ceil(Math.random() * 4)");
        }

        MethodInsnNode count = call(live, WORLD, "(" + CATEGORY + "Z)I", "countEntities");
        MethodInsnNode maximum = call(live, "net/minecraft/entity/EnumCreatureType", "()I", "func_75601_b", "getMaxNumberOfCreature");
        require(previous(count).getOpcode() == ICONST_1, "not a for-spawn count");
        int category = local(previous(previous(count)), ALOAD);
        int countSlot = local(next(count), ISTORE), scan = local(next(maximum), ILOAD);
        AbstractInsnNode mul = next(next(maximum)), divisor = next(mul), divide = next(divisor), store = next(divide);
        AbstractInsnNode loadCount = next(store), loadLimit = next(loadCount), effectiveLimit = loadLimit;
        if (production) {
            effectiveLimit = call(live, PRODUCTION_HOOKS, "(I" + CONTEXT + ")I", "highestAllowedCount");
            require(previous(previous(previous(effectiveLimit))) == loadLimit, "production cap does not feed the Forge comparison");
            productionSites(live, ceil, selection, insert, limit);
        }
        AbstractInsnNode branch = next(effectiveLimit);
        require(mul.getOpcode() == IMUL && divisor.getOpcode() == GETSTATIC && divide.getOpcode() == IDIV
                && local(loadCount, ILOAD) == countSlot && local(loadLimit, ILOAD) == local(store, ISTORE)
                && branch.getOpcode() == IF_ICMPGT, "global cap gate shape changed");
        FieldNode eligible = null;
        for (Object member : cls.fields) {
            FieldNode field = (FieldNode) member;
            if ("Ljava/util/Set;".equals(field.desc) && Arrays.asList("field_77193_b", "eligibleChunksForSpawning").contains(field.name)) {
                require(eligible == null, "ambiguous eligible set");
                eligible = field;
            }
        }
        require(eligible != null, "missing eligible set");
        live.instructions.insertBefore(branch, list(new InsnNode(DUP2), new VarInsnNode(ILOAD, scan),
                new VarInsnNode(ALOAD, category), new VarInsnNode(ALOAD, 0), new FieldInsnNode(GETFIELD, SPAWNER, eligible.name, eligible.desc),
                hook("cap", "(III" + CATEGORY + "Ljava/util/Set;)V")));

        List<AbstractInsnNode> steps = new ArrayList<>();
        for (AbstractInsnNode here = ceil.getNext(); here != attempt; here = here.getNext()) {
            require(here != null, "candidate position precedes pack draw");
            if (invokes(here, "java/util/Random", "(I)I", "nextInt")) steps.add(here);
        }
        require(steps.size() == 6, "expected exactly six candidate walk draws");
        for (int i = 0; i < steps.size(); i++) {
            live.instructions.insert(steps.get(i), list(new InsnNode(ICONST_0 + i), hook("walkDraw", "(II)I")));
        }
        AbstractInsnNode collision = null;
        for (AbstractInsnNode here = finish.getNext(); here != insert; here = here.getNext()) {
            require(here != null, "initializer now follows insertion");
            if (invokes(here, "net/minecraft/entity/EntityLiving", "()Z", "func_70058_J", "isNotColliding")) {
                require(collision == null, "ambiguous post-init collision check");
                collision = here;
            }
        }
        require(collision != null, "missing post-init collision check");
        MethodInsnNode instance = call(live, "net/minecraft/world/biome/Biome$SpawnListEntry",
                "(Lnet/minecraft/world/World;)" + LIVING, "newInstance");
        live.instructions.insert(origin, hook("origin", "(" + POS + ")" + POS));
        live.instructions.insert(ceil, hook("beginPack", "(I)I"));
        live.instructions.insert(attempt, list(new InsnNode(DUP), hook("attempt", "(" + POS + ")V")));
        live.instructions.insert(selection, list(new InsnNode(DUP), hook("selected", "(" + SPAWN_ROW + ")V")));
        live.instructions.insert(check, list(new InsnNode(DUP), new VarInsnNode(ALOAD, local(next(instance), ASTORE)),
                hook("check", "(" + RESULT + LIVING + ")V")));
        live.instructions.insertBefore(prepare, list(new InsnNode(DUP), hook("ffdIn", "(" + DATA + ")V")));
        live.instructions.insert(finish, list(new InsnNode(DUP), hook("ffdOut", "(" + DATA + ")V")));
        live.instructions.insert(collision, list(new InsnNode(DUP), hook("postInitClear", "(Z)V")));
        live.instructions.insert(insert, list(new InsnNode(DUP), hook("inserted", "(Z)V")));
        live.instructions.insert(limit, list(new InsnNode(DUP2), hook("chunkLimit", "(II)V")));
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS); // No added branches or frame resolution.
        cls.accept(writer);
        return writer.toByteArray();
    }

    private static void productionSites(MethodNode live, MethodInsnNode ceil, MethodInsnNode selection,
                                        MethodInsnNode insert, MethodInsnNode limit) {
        MethodInsnNode chunks = call(live, PRODUCTION_HOOKS, "(" + ITERATOR + CONTEXT + ")" + ITERATOR, "eligibleChunks");
        require(invokes(previous(previous(previous(chunks))), "java/util/ArrayList", "()" + ITERATOR, "iterator")
                && next(chunks).getOpcode() == ASTORE, "missing lazy cap iterator around Forge's candidate chunks");
        MethodInsnNode budget = call(live, PRODUCTION_HOOKS, "(I" + SPAWN_ROW + CONTEXT + ")I", "selectedBudget");
        int budgetSlot = local(next(ceil), ISTORE);
        require(previous(previous(previous(previous(previous(budget))))) == next(selection)
                && local(next(budget), ISTORE) == budgetSlot, "selected row does not update the live pack bound");
        MethodInsnNode delta = call(live, PRODUCTION_HOOKS, "(Z" + ITERATOR + LIVING + ")I", "insertionDelta");
        require(next(next(next(insert))) == delta && next(next(delta)).getOpcode() == IADD
                && local(next(next(next(delta))), ISTORE) == local(previous(previous(limit)), ILOAD),
                "actual insertion result does not update the live chunk counter");
        live.instructions.insert(chunks, hook("localGate", "()V"));
        live.instructions.insert(budget, list(new InsnNode(DUP), hook("selectedBudget", "(I)V")));
    }

    private static MethodNode method(ClassNode cls, String desc, String... names) {
        MethodNode found = null;
        for (Object member : cls.methods) {
            MethodNode m = (MethodNode) member;
            if (m.desc.equals(desc) && Arrays.asList(names).contains(m.name)) {
                require(found == null, "ambiguous method " + names[0]);
                found = m;
            }
        }
        require(found != null, "missing method " + names[0]);
        return found;
    }

    private static MethodInsnNode call(MethodNode method, String owner, String desc, String... names) {
        MethodInsnNode found = null;
        for (AbstractInsnNode insn : method.instructions.toArray()) {
            if (invokes(insn, owner, desc, names)) {
                require(found == null, "ambiguous call " + names[0]);
                found = (MethodInsnNode) insn;
            }
        }
        require(found != null, "missing call " + names[0]);
        return found;
    }

    private static boolean invokes(AbstractInsnNode insn, String owner, String desc, String... names) {
        if (!(insn instanceof MethodInsnNode)) return false;
        MethodInsnNode m = (MethodInsnNode) insn;
        return owner.equals(m.owner) && desc.equals(m.desc) && Arrays.asList(names).contains(m.name);
    }

    private static AbstractInsnNode next(AbstractInsnNode n) {
        do { n = n.getNext(); } while (n.getOpcode() < 0);
        return n;
    }

    private static AbstractInsnNode previous(AbstractInsnNode n) {
        do { n = n.getPrevious(); } while (n.getOpcode() < 0);
        return n;
    }

    private static int local(AbstractInsnNode n, int opcode) {
        require(n.getOpcode() == opcode, "unexpected local at opcode " + opcode);
        return ((VarInsnNode) n).var;
    }

    private static MethodInsnNode hook(String method, String signature) {
        return new MethodInsnNode(INVOKESTATIC, HOOKS, method, signature, false);
    }

    private static InsnList list(AbstractInsnNode... instructions) {
        InsnList list = new InsnList();
        for (AbstractInsnNode insn : instructions) list.add(insn);
        return list;
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException("Loose bee budget probe: " + reason);
    }
}
