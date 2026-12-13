package com.teamresourceful.resourcefulbees.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IResourcePack;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.IMetadataSection;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import org.apache.commons.io.IOUtils;
import org.junit.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import sun.misc.Unsafe;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

public class BeeEnchantedLayerDispatchTest {
    @Test public void packOnlyBoneJoinsAndLeavesTheSameRenderer() throws Throwable { run("packOnlyBone"); }
    @Test public void disappearingTargetDoesNotBindItsAtlas() throws Throwable { run("disappearingTarget"); }
    @Test public void existingTargetsKeepOrderAndTheSeventhLayerIsNotBaked() throws Throwable { run("orderAndLimit"); }

    private static void run(String scenario) throws Throwable {
        try {
            new DrawProbeLoader().loadClass(BeeEnchantedLayerDispatchTest.class.getName() + "$Probe")
                    .getMethod(scenario).invoke(null);
        } catch (InvocationTargetException error) {
            throw error.getCause();
        }
    }

    // Run the actual renderer and baked model (MCP or SRG). Only intercept the texture bind,
    // the material sink and the two entrances to native drawing. No OpenGL or fake render planner.
    private static final class DrawProbeLoader extends ClassLoader {
        private static final String CLIENT = "com.teamresourceful.resourcefulbees.client.";
        private static final String LIVING = "net.minecraft.client.renderer.entity.RenderLiving";
        private static final String RENDERER = "com/teamresourceful/resourcefulbees/client/RenderResourcefulBee";
        private static final String PROBE = "com/teamresourceful/resourcefulbees/client/BeeEnchantedLayerDispatchTest$Probe";

        DrawProbeLoader() { super(BeeEnchantedLayerDispatchTest.class.getClassLoader()); }

        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith(CLIENT) && !name.equals(LIVING) && !name.equals(LIVING + "Base")) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                if (type == null) {
                    try (InputStream input = getResourceAsStream(name.replace('.', '/') + ".class")) {
                        if (input == null) throw new ClassNotFoundException(name);
                        byte[] code = IOUtils.toByteArray(input);
                        if (name.equals(CLIENT + "RenderResourcefulBee") || name.equals(CLIENT + "LegacyBeeModel")
                                || name.equals(LIVING + "Base")) {
                            code = intercept(code, name);
                        }
                        type = defineClass(name, code, 0, code.length);
                    } catch (IOException error) {
                        throw new ClassNotFoundException(name, error);
                    }
                }
                if (resolve) resolveClass(type);
                return type;
            }
        }

        private static byte[] intercept(byte[] code, String type) {
            boolean renderer = type.equals(CLIENT + "RenderResourcefulBee");
            ClassReader reader = new ClassReader(code);
            ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_MAXS);
            reader.accept(new ClassVisitor(Opcodes.ASM5, writer) {
                @Override public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                                                           String[] exceptions) {
                    MethodVisitor method = super.visitMethod(access, name, descriptor, signature, exceptions);
                    if (type.equals(LIVING + "Base")) {
                        if (!"<clinit>".equals(name)) return method;
                        // Its static initializer uploads the vanilla brightness atlas. This probe never uses it.
                        method.visitCode();
                        method.visitInsn(Opcodes.RETURN);
                        method.visitMaxs(0, 0);
                        method.visitEnd();
                        return null;
                    }
                    if (!(renderer ? "renderModel" : "drawReplacement").equals(name)) return method;
                    return new MethodVisitor(Opcodes.ASM5, method) {
                        @Override public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean itf) {
                            if (renderer && RENDERER.equals(owner) && ("bindTexture".equals(name) || "func_110776_a".equals(name))) {
                                // The default base atlas bind isn't what this test measures.
                                super.visitInsn(Opcodes.POP2);
                            } else if (renderer && owner.endsWith("/EnchantedBeeMaterial") && "draw".equals(name)) {
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, PROBE, "material", desc, false);
                            } else if (renderer && "org/lwjgl/opengl/GL11".equals(owner) && "glPushAttrib".equals(name)) {
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, PROBE, "stopAtBase", desc, false);
                            } else if (!renderer && "net/minecraft/client/renderer/GlStateManager".equals(owner)
                                    && ("pushMatrix".equals(name) || "func_179094_E".equals(name))) {
                                super.visitVarInsn(Opcodes.ALOAD, 1); // selected bone, after the model has checked for cubes
                                super.visitMethodInsn(Opcodes.INVOKESTATIC, PROBE, "stopAtReplacement", "(Ljava/lang/String;)V", false);
                            } else {
                                super.visitMethodInsn(opcode, owner, name, desc, itf);
                            }
                        }
                    };
                }
            }, 0);
            return writer.toByteArray();
        }
    }

    // Runs in the private loader so package-private model calls and probe state are isolated.
    public static final class Probe implements AutoCloseable {
        private static final String PACK_BONE = "r85_pack_shell";
        private static final String BASE_ATLAS = "resourcefulbees:textures/entity/r85/base.png";
        private static final ResourceLocation MODEL = new ResourceLocation("resourcefulbees", "geckolib/models/slime.geo.json");
        private static final RuntimeException AT_BASE = new RuntimeException(), AT_REPLACEMENT = new RuntimeException();
        private static final List<String> CALLS = new ArrayList<>();
        private static String selectedBone;

        private final Field singleton = field(Minecraft.class, "instance", "field_71432_P");
        private final Object previous = singleton.get(null);
        private final SimpleReloadableResourceManager resources = new SimpleReloadableResourceManager(new MetadataSerializer());
        private final ProbeBee bee;

        private Probe() throws Exception {
            Bootstrap.register();
            Unsafe unsafe = (Unsafe) field(Unsafe.class, "theUnsafe").get(null);
            bee = (ProbeBee) unsafe.allocateInstance(ProbeBee.class);
            Minecraft client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
            field(Minecraft.class, "mcResourceManager", "field_110451_am").set(client, resources);
            singleton.set(null, client);
        }

        @Override public void close() throws IllegalAccessException { singleton.set(null, previous); }

        public static void packOnlyBone() throws Exception {
            try (Probe fixture = new Probe()) {
                RenderResourcefulBee renderer = renderer(layer(PACK_BONE, "pack"));
                LegacyBeeModel model = (LegacyBeeModel) renderer.getMainModel();
                assertFalse(model.selectedGeometry().hasReplacement(PACK_BONE));
                fixture.expect("bundled mesh", renderer);
                fixture.reload(pack(true));
                assertTrue("override baked a replacement cuboid", model.selectedGeometry().hasReplacement(PACK_BONE));
                fixture.expect("after installing the pack", renderer, "pack@" + PACK_BONE);
                fixture.reload(null);
                assertSame(model, model.selectedGeometry());
                fixture.expect("after removing the pack", renderer);
                fixture.reload(pack(true));
                fixture.expect("after restoring the pack", renderer, "pack@" + PACK_BONE);
            }
        }

        public static void disappearingTarget() throws Exception {
            try (Probe fixture = new Probe()) {
                RenderResourcefulBee renderer = renderer(layer("torso", "torso"), layer("rightWing", "wing"));
                fixture.expect("both bundled targets", renderer, "torso@torso", "wing@rightWing");
                fixture.reload(pack(false));
                fixture.expect("pack has no torso", renderer, "wing@rightWing");
                fixture.reload(null);
                fixture.expect("restored torso", renderer, "torso@torso", "wing@rightWing");
            }
        }

        public static void orderAndLimit() throws Exception {
            try (Probe fixture = new Probe()) {
                fixture.reload(pack(true));
                RenderResourcefulBee renderer = renderer(layer("rightWing", "wing"), layer("torso", "torso"),
                        layer("absent_a", "a"), layer("absent_b", "b"), layer("absent_c", "c"), layer("absent_d", "d"),
                        layer(PACK_BONE, "over_limit"));
                LegacyBeeModel geometry = ((LegacyBeeModel) renderer.getMainModel()).selectedGeometry();
                assertFalse("the seventh layer must not remove its target from the base geometry", geometry.hasReplacement(PACK_BONE));
                fixture.expect("same authored order and six-layer cap", renderer, "wing@rightWing", "torso@torso");
            }
        }

        public static void material(ResourceLocation base, ResourceLocation material, boolean hurt, Runnable draw) {
            assertEquals(BASE_ATLAS, base.toString());
            selectedBone = null;
            try {
                draw.run();
            } catch (RuntimeException stop) {
                if (stop != AT_REPLACEMENT) throw stop;
            }
            // Record every actual material dispatch, including a dispatch whose target has no cuboids.
            CALLS.add(material + "@" + selectedBone);
        }

        public static void stopAtBase(int attribs) { throw AT_BASE; }
        public static void stopAtReplacement(String name) { selectedBone = name; throw AT_REPLACEMENT; }

        private void expect(String phase, RenderResourcefulBee renderer, String... wanted) {
            CALLS.clear();
            try {
                renderer.renderModel(bee, 0F, 0F, 0F, 0F, 0F, 1F / 16F);
                fail("Did not reach the visible base draw boundary");
            } catch (RuntimeException stop) {
                if (stop != AT_BASE) throw stop;
            }
            List<String> expected = new ArrayList<>();
            for (String pass : wanted) expected.add("resourcefulbees:textures/entity/r85/" + pass.replace("@", ".png@"));
            assertEquals(phase, expected, CALLS);
        }

        private void reload(JsonObject model) {
            resources.reloadResources(model == null ? Collections.emptyList() : Collections.singletonList(new GeometryPack(model)));
        }

        private static RenderResourcefulBee renderer(String... layers) throws IOException {
            JsonObject data = new JsonParser().parse("{\"resourcefulbees:rendering/v1\":{\"model\":\"resourcefulbees:slime\","
                    + "\"texture\":\"r85/base\",\"layers\":[" + String.join(",", layers) + "]}}").getAsJsonObject();
            BeeDefinition definition = BeeDefinition.decode(BundledDefaults.load(), new ResourceLocation("resourcefulbees", "r85_dispatch"), data);
            assertEquals(layers.length, definition.layers().size());
            return new RenderResourcefulBee(null, definition);
        }

        private static String layer(String bone, String atlas) {
            return "{\"layerEffect\":\"enchanted\",\"bone\":\"" + bone + "\",\"texture\":\"r85/" + atlas + "\"}";
        }

        private static JsonObject pack(boolean retainTorso) {
            JsonObject asset = LegacyGeometry.read(MODEL.getResourceDomain(), MODEL.getResourcePath());
            JsonArray bones = asset.getAsJsonArray("minecraft:geometry").get(0).getAsJsonObject().getAsJsonArray("bones");
            JsonObject shell = null;
            for (JsonElement element : bones) {
                JsonObject bone = element.getAsJsonObject();
                if ("torso".equals(bone.get("name").getAsString())) {
                    shell = retainTorso ? new JsonParser().parse(bone.toString()).getAsJsonObject() : bone;
                    shell.addProperty("name", PACK_BONE);
                }
                if (!retainTorso && bone.has("parent") && "torso".equals(bone.get("parent").getAsString())) {
                    bone.addProperty("parent", PACK_BONE);
                }
            }
            assertNotNull("bundled slime has a torso", shell);
            if (retainTorso) bones.add(shell);
            return asset;
        }

        private static Field field(Class<?> owner, String... names) throws NoSuchFieldException {
            for (String name : names) try {
                Field f = owner.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) { }
            throw new NoSuchFieldException(owner + ": " + Arrays.toString(names));
        }
    }

    private static final class ProbeBee extends EntityResourcefulBee {
        private ProbeBee() { super(null, null); }
        @Override public boolean isInvisible() { return false; }
        @Override public boolean isAIDisabled() { return true; }
        @Override public boolean hasStung() { return false; }
        @Override public int getAnger() { return 0; }
    }

    private static final class GeometryPack implements IResourcePack {
        private final byte[] json;
        GeometryPack(JsonObject mesh) { json = mesh.toString().getBytes(StandardCharsets.UTF_8); }
        @Override public InputStream getInputStream(ResourceLocation id) throws IOException {
            if (!resourceExists(id)) throw new FileNotFoundException(id.toString());
            return new ByteArrayInputStream(json);
        }
        @Override public boolean resourceExists(ResourceLocation id) { return Probe.MODEL.equals(id); }
        @Override public Set<String> getResourceDomains() { return Collections.singleton("resourcefulbees"); }
        @Override public <T extends IMetadataSection> T getPackMetadata(MetadataSerializer metadata, String name) { return null; }
        @Override public BufferedImage getPackImage() { return null; }
        @Override public String getPackName() { return "R85 in-memory geometry only"; }
    }
}
