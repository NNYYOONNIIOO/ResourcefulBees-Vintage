package com.teamresourceful.resourcefulbees.core;

import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import xy177.farmersfuturedelight.core.FFDHeightTransformer;

import java.io.IOException;
import java.io.InputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;

public class HiveBreakPoolTransformerTest {
    private static final String LOOT = "net.minecraft.world.storage.loot.functions.EnchantRandomly";
    private static final String TRADE = "net.minecraft.entity.passive.EntityVillager$ListEnchantedBookForEmeralds";
    private static final String FFD = "xy177/farmersfuturedelight/common/enchantment/EnchantmentSwiftSneak";
    private static final String HOOKS = "com/teamresourceful/resourcefulbees/enchantment/HiveBreakPoolHooks";
    private final HiveBreakPoolTransformer transformer = new HiveBreakPoolTransformer();

    @Test public void retainsFfdAndChangesOnlyTheImplicitLootGuardAndSelection() throws IOException {
        byte[] ffd = postFfd(LOOT);
        ClassNode patched = read(transformer.transform(LOOT, LOOT, ffd));
        int guards = 0, picks = 0;
        for (MethodNode method : patched.methods) {
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode) || !HOOKS.equals(((MethodInsnNode) insn).owner)) continue;
                MethodInsnNode hook = (MethodInsnNode) insn;
                assertEquals("apply", method.name);
                if ("noLootChoice".equals(hook.name)) {
                    guards++;
                    method.instructions.set(hook, new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/List", "isEmpty", "()Z", true));
                } else {
                    assertEquals("lootChoice", hook.name);
                    picks++;
                    VarInsnNode rng = (VarInsnNode) hook.getPrevious();
                    assertEquals(Opcodes.ALOAD, rng.getOpcode());
                    assertEquals(2, rng.var);
                    method.instructions.remove(rng);
                    method.instructions.set(hook, new MethodInsnNode(Opcodes.INVOKEINTERFACE, "java/util/List", "get", "(I)Ljava/lang/Object;", true));
                }
            }
        }
        assertEquals(1, guards);
        assertEquals(1, picks);
        assertArrayEquals(write(read(ffd)), write(patched));
    }

    @Test public void keepsLegacyTradeLevelAndPricingBytecode() throws IOException {
        byte[] ffd = postFfd(TRADE);
        ClassNode patched = read(transformer.transform(TRADE, TRADE, ffd));
        int picks = 0;
        for (MethodNode method : patched.methods) {
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode) || !HOOKS.equals(((MethodInsnNode) insn).owner)) continue;
                MethodInsnNode hook = (MethodInsnNode) insn;
                assertEquals("addMerchantRecipe", method.name);
                assertEquals("tradeChoice", hook.name);
                picks++;
                hook.owner = FFD;
                hook.name = "randomTrade";
            }
        }
        assertEquals(1, picks);
        assertArrayEquals(write(read(ffd)), write(patched));
    }

    @Test public void legacyTradeHasIdenticalBytecodeInBothTransformerOrders() throws IOException {
        assertSameAfterEitherOrder(TRADE, resource(TRADE));
    }

    @Test public void cleanroomSrgBookTradeHasIdenticalBytecodeInBothTransformerOrders() throws IOException {
        ClassNode srg = read(resource(TRADE));
        MethodNode trade = bookOffer(srg);
        trade.name = "func_190888_a";
        tradeRegistry(trade).name = "field_185264_b";
        for (AbstractInsnNode instruction : trade.instructions.toArray()) {
            if (instruction instanceof MethodInsnNode && "getRandomObject".equals(((MethodInsnNode) instruction).name)) {
                ((MethodInsnNode) instruction).name = "func_186801_a";
            }
        }
        assertSameAfterEitherOrder(TRADE, write(srg));
    }

    @Test public void implicitLootRetainsFfdDiscoveryFilterWhenFfdRunsLast() throws IOException {
        assertSameAfterEitherOrder(LOOT, resource(LOOT));
    }

    @Test(expected = IllegalStateException.class)
    public void refusesToPatchADrawFromAnUnknownRegistry() throws IOException {
        ClassNode vanilla = read(resource(TRADE));
        tradeRegistry(bookOffer(vanilla)).name = "unknownRegistry";
        transformer.transform(TRADE, TRADE, write(vanilla));
    }

    @Test(expected = IllegalStateException.class)
    public void refusesToChooseBetweenVanillaAndFfdDrawsInTheSameMethod() throws IOException {
        ClassNode vanilla = read(resource(TRADE));
        MethodNode trade = bookOffer(vanilla);
        FieldInsnNode registry = tradeRegistry(trade);
        MethodInsnNode ffdDraw = null;
        for (AbstractInsnNode instruction : bookOffer(read(postFfd(TRADE))).instructions.toArray()) {
            if (instruction instanceof MethodInsnNode && FFD.equals(((MethodInsnNode) instruction).owner)) {
                ffdDraw = (MethodInsnNode) instruction;
            }
        }
        assertNotNull(ffdDraw);
        InsnList extra = new InsnList();
        extra.add(new FieldInsnNode(registry.getOpcode(), registry.owner, registry.name, registry.desc));
        extra.add(new VarInsnNode(Opcodes.ALOAD, 3));
        extra.add(new MethodInsnNode(ffdDraw.getOpcode(), ffdDraw.owner, ffdDraw.name, ffdDraw.desc, ffdDraw.itf));
        extra.add(new TypeInsnNode(Opcodes.CHECKCAST, registry.owner));
        extra.add(new InsnNode(Opcodes.POP));
        trade.instructions.insertBefore(registry, extra);
        transformer.transform(TRADE, TRADE, write(vanilla));
    }

    @Test public void leavesOtherCallersAndRegistriesUntouched() throws IOException {
        for (String type : new String[]{"net.minecraft.enchantment.EnchantmentHelper",
                "net.minecraft.util.registry.RegistryNamespaced", FFD.replace('/', '.')}) {
            byte[] input = resource(type);
            assertSame(input, transformer.transform(type, type, input));
        }
    }

    private void assertSameAfterEitherOrder(String type, byte[] vanilla) {
        FFDHeightTransformer ffd = new FFDHeightTransformer();
        byte[] ffdOnly = ffd.transform(type, type, vanilla);
        assertNotSame("FFD must transform " + type, vanilla, ffdOnly);
        byte[] ffdThenBees = transformer.transform(type, type, ffdOnly);
        byte[] beesThenFfd = ffd.transform(type, type, transformer.transform(type, type, vanilla));
        assertArrayEquals(write(read(ffdThenBees)), write(read(beesThenFfd)));
    }

    private static MethodNode bookOffer(ClassNode node) {
        for (MethodNode method : node.methods) if ("addMerchantRecipe".equals(method.name)) return method;
        throw new AssertionError("Missing MCP librarian offer");
    }

    private static FieldInsnNode tradeRegistry(MethodNode trade) {
        for (AbstractInsnNode instruction : trade.instructions.toArray()) {
            if (instruction instanceof FieldInsnNode && "REGISTRY".equals(((FieldInsnNode) instruction).name)) {
                return (FieldInsnNode) instruction;
            }
        }
        throw new AssertionError("Missing vanilla enchantment registry load");
    }

    private static byte[] postFfd(String type) throws IOException {
        byte[] before = resource(type);
        byte[] after = new FFDHeightTransformer().transform(type, type, before);
        assertNotSame("FFD must transform " + type, before, after);
        return after;
    }

    private static byte[] resource(String type) throws IOException {
        try (InputStream input = HiveBreakPoolTransformerTest.class.getResourceAsStream("/" + type.replace('.', '/') + ".class")) {
            assertNotNull(type, input);
            ClassWriter writer = new ClassWriter(0);
            new ClassReader(input).accept(writer, 0);
            return writer.toByteArray();
        }
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    private static byte[] write(ClassNode node) {
        ClassWriter writer = new ClassWriter(0);
        node.accept(writer);
        return writer.toByteArray();
    }
}
