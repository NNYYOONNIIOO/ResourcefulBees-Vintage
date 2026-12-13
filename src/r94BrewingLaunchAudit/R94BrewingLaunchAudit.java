import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.launchwrapper.LaunchClassLoader;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import java.io.File;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Link the post-remap Forge and FFD classes through actual LaunchWrapper and the candidate's common transformer list. */
public final class R94BrewingLaunchAudit {
    private static final String STAND = "net.minecraft.tileentity.TileEntityBrewingStand";
    private static final String REGISTRY = "net.minecraftforge.common.brewing.BrewingRecipeRegistry";
    private static final String POTIONS = "net.minecraft.potion.PotionHelper";
    private static final String CONTAINER = "net.minecraft.inventory.Container";
    private static final String ENTITY = "net.minecraft.entity.Entity";
    private static final String RESTOCKING = "xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking";
    private static final String CORE = "com.teamresourceful.resourcefulbees.core.";
    private static final String REMAINDER = "com/teamresourceful/resourcefulbees/registry/CalmingRemainderHooks";
    private static final String ADVANCEMENTS = "com/teamresourceful/resourcefulbees/advancement/ChangedInventoryStackHooks";
    private static final String CARRIER = "com/teamresourceful/resourcefulbees/registry/R94CalmingCarrierHooks";
    private static final String BEEKEEPER_SALE = "com/teamresourceful/resourcefulbees/trade/FfdBeekeeperSaleHooks";

    private static final String HONEY_CONTACT = "com/teamresourceful/resourcefulbees/honey/R99HoneyContactHooks";

    public static void main(String[] args) throws Exception {
        boolean brewingData = Arrays.asList(args).contains("--brewing-data");
        boolean changedStacks = Arrays.asList(args).contains("--changed-stacks");
        boolean beekeeperSale = Arrays.asList(args).contains("--beekeeper-sale");
        boolean honeyContact = Arrays.asList(args).contains("--honey-contact");
        List<URL> urls = new ArrayList<>();
        for (String path : System.getProperty("java.class.path").split(File.pathSeparator)) {
            urls.add(new File(path).getCanonicalFile().toURI().toURL());
        }
        try (LaunchClassLoader loader = new LaunchClassLoader(urls.toArray(new URL[0]))) {
            Launch.classLoader = loader;
            Launch.blackboard = new HashMap<>();
            // The input Forge jar already contains the post-remap patched vanilla classes.
            loader.addClassLoaderExclusion("net.minecraftforge.fml.relauncher.");
            loader.addClassLoaderExclusion("net.minecraftforge.classloading.");
            loader.addClassLoaderExclusion("org.objectweb.asm.");
            loader.addTransformerExclusion(CORE);
            Class<?> plugin = loader.loadClass(CORE + "HoneyBoatCorePlugin");
            String[] common = (String[]) plugin.getMethod("getASMTransformerClass").invoke(plugin.newInstance());
            require(Arrays.asList(common).contains(CORE + "CalmingRemainderTransformer"), "common core plugin does not register R94");
            require(Arrays.asList(common).contains(CORE + "R94CalmingCarrierTransformer"), "carrier guard not registered");
            if (changedStacks) require(Arrays.asList(common).contains(CORE + "R95InventoryChangeTransformer"),
                    "common core plugin does not register R95 changed-stack delivery");
            if (beekeeperSale) require(Arrays.asList(common).contains(CORE + "FfdBeekeeperSaleTransformer"),
                    "common core plugin does not register the FFD sale hook");
            if (honeyContact) require(Arrays.stream(common).filter((CORE + "R99HoneyContactTransformer")::equals).count() == 1,
                    "common core plugin does not register the honey contact hook exactly once");
            for (String transformer : common) loader.registerTransformer(transformer);
            loader.registerTransformer(R94BrewingLaunchAudit.class.getName() + "$Witness");
            link(loader, STAND);
            link(loader, REGISTRY);
            link(loader, POTIONS);
            if (changedStacks) link(loader, CONTAINER);
            if (beekeeperSale) link(loader, RESTOCKING);
            if (honeyContact) link(loader, ENTITY);
            Class<?> witness = loader.loadClass(R94BrewingLaunchAudit.class.getName() + "$Witness");
            witness.getMethod("verify", boolean.class, boolean.class, boolean.class, boolean.class)
                    .invoke(null, brewingData, changedStacks, beekeeperSale, honeyContact);
        }
        System.out.println("PASS: common Forge transformer list linked "
                + (3 + (changedStacks ? 1 : 0) + (beekeeperSale ? 1 : 0) + (honeyContact ? 1 : 0))
                + " post-remap classes through LaunchWrapper; checked "
                + (5 + (brewingData ? 1 : 0) + (changedStacks ? 4 : 0) + (beekeeperSale ? 2 : 0)
                        + (honeyContact ? 1 : 0))
                + " transformed hook call sites");
    }

    private static void link(LaunchClassLoader loader, String name) throws ClassNotFoundException {
        Class<?> linked = Class.forName(name, false, loader);
        require(linked.getClassLoader() == loader, "target bypassed the launch loader: " + name);
        linked.getDeclaredMethods(); // Force signature resolution without class initialization or starting Minecraft.
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    public static final class Witness implements IClassTransformer {
        private static final Map<String, Integer> calls = new HashMap<>();

        private static final List<MethodInsnNode> targets = new ArrayList<>();

        @Override public byte[] transform(String name, String transformedName, byte[] bytes) {
            if (!STAND.equals(transformedName) && !REGISTRY.equals(transformedName)
                    && !POTIONS.equals(transformedName) && !CONTAINER.equals(transformedName)
                    && !RESTOCKING.equals(transformedName) && !ENTITY.equals(transformedName)) return bytes;
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, 0);
            for (MethodNode method : node.methods) {
                for (AbstractInsnNode instruction : method.instructions.toArray()) {
                    if (!(instruction instanceof MethodInsnNode)) continue;
                    MethodInsnNode call = (MethodInsnNode) instruction;
                    if ((REMAINDER.equals(call.owner) || CARRIER.equals(call.owner)
                            || ADVANCEMENTS.equals(call.owner) || BEEKEEPER_SALE.equals(call.owner)
                            || HONEY_CONTACT.equals(call.owner))
                            && call.getOpcode() == Opcodes.INVOKESTATIC) {
                        targets.add(call);
                        calls.merge(transformedName + '#' + method.name + '#' + call.name, 1, Integer::sum);
                    }
                }
            }
            return bytes;
        }

        public static void verify(boolean brewingData, boolean changedStacks, boolean beekeeperSale, boolean honeyContact)
                throws ClassNotFoundException {
            Map<String, Integer> expected = new HashMap<>();
            expected.put(STAND + "#func_145940_l#brewAndCapture", 1);
            expected.put(STAND + "#func_145940_l#preferSavedRemainder", 1);
            expected.put(REGISTRY + "#getOutput#dispatchAndObserve", 1);
            expected.put(POTIONS + "#func_185206_b#blocksStockCarrier", 1);
            expected.put(POTIONS + "#func_185212_d#blocksStockCarrier", 1);
            if (brewingData) expected.put(STAND + "#func_145934_k#canBrew", 1);
            if (changedStacks) {
                expected.put(CONTAINER + "#func_75142_b#begin", 1);
                expected.put(CONTAINER + "#func_75142_b#read", 1);
                expected.put(CONTAINER + "#func_75142_b#end", 2);
            }
            if (beekeeperSale) {
                expected.put(RESTOCKING + "#useRecipe#rewardsExperience", 1);
                expected.put(RESTOCKING + "#useRecipe#withPromotionBonus", 1);
            }
            Map<String, Integer> observed = new HashMap<>(calls);
            if (honeyContact) expected.put(ENTITY + "#func_70072_I#includeMissedContact", 1);
            else observed.remove(ENTITY + "#func_70072_I#includeMissedContact");
            require(expected.equals(observed), "expected exact SRG hook sites; got " + observed);
            for (MethodInsnNode call : targets) {
                if (!honeyContact && HONEY_CONTACT.equals(call.owner)) continue;
                String name = call.owner.replace('/', '.');
                Class<?> hook = Class.forName(name, false, Witness.class.getClassLoader());
                boolean found = false;
                for (Method method : hook.getDeclaredMethods()) {
                    if (method.getName().equals(call.name) && Type.getMethodDescriptor(method).equals(call.desc)
                            && Modifier.isPublic(method.getModifiers()) && Modifier.isStatic(method.getModifiers())) found = true;
                }
                require(found, "missing public static hook " + name + '.' + call.name + call.desc);
            }
        }
    }
}
