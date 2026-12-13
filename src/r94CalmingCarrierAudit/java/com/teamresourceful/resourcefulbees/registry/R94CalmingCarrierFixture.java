package com.teamresourceful.resourcefulbees.registry;

import com.google.common.io.ByteStreams;
import com.teamresourceful.resourcefulbees.core.R94CalmingCarrierTransformer;
import com.teamresourceful.resourcefulbees.data.R93CalmingBrewingTagPacketFixture;
import mezz.jei.Internal;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.ingredients.IngredientBlacklistInternal;
import mezz.jei.ingredients.IngredientRegistry;
import mezz.jei.ingredients.Ingredients;
import mezz.jei.plugins.vanilla.VanillaPlugin;
import mezz.jei.plugins.vanilla.brewing.BrewingRecipeMaker;
import mezz.jei.plugins.vanilla.brewing.BrewingRecipeWrapper;
import mezz.jei.plugins.vanilla.ingredients.item.ItemStackHelper;
import mezz.jei.plugins.vanilla.ingredients.item.ItemStackRenderer;
import mezz.jei.runtime.SubtypeRegistry;
import mezz.jei.startup.ForgeModIdHelper;
import mezz.jei.startup.ModIngredientRegistration;
import mezz.jei.startup.StackHelper;
import net.minecraft.init.Items;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionHelper;
import net.minecraft.potion.PotionType;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.common.brewing.IBrewingRecipe;
import net.minecraftforge.common.brewing.VanillaBrewingRecipe;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;
import xy177.farmersfuturedelight.common.registry.FFDItems;
import xy177.farmersfuturedelight.common.registry.FFDPotions;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.zip.ZipFile;

import static org.objectweb.asm.Opcodes.*;

/** Headless regression against the pinned Forge, JEI and FFD classes; no stand/world launch. */
public final class R94CalmingCarrierFixture {
    private static final String HELPER = "net.minecraft.potion.PotionHelper";
    private static final String CLASS_FILE = HELPER.replace('.', '/') + ".class";
    private static final int[] BOTTOM = {0, 1, 2};

    public static void main(String[] args) throws Exception {
        if ("transform".equals(args[0])) {
            Path output = Paths.get(args[3]).resolve(CLASS_FILE);
            byte[] mapped = transform(args[1], "hasItemConversions", "doReaction");
            transform(args[2], "func_185206_b", "func_185212_d");
            Files.createDirectories(output.getParent());
            Files.write(output, mapped);
            System.out.println("PASS: actual MCP and SRG carrier splice, verified branches, idempotence and all-or-nothing fallback");
        } else {
            FutureTask<Void> server = new FutureTask<>(() -> {
                exercise("patched".equals(args[0]));
                return null;
            });
            new Thread(net.minecraftforge.fml.common.thread.SidedThreadGroups.SERVER, server, "Calming carrier audit").start();
            server.get();
        }
    }

    private static byte[] transform(String jar, String probe, String reaction) throws Exception {
        byte[] original;
        try (ZipFile file = new ZipFile(jar); InputStream in = file.getInputStream(file.getEntry(CLASS_FILE))) {
            original = ByteStreams.toByteArray(in);
        }
        R94CalmingCarrierTransformer transformer = new R94CalmingCarrierTransformer();
        check(transformer.transform("other.Type", "other.Type", original) == original, "non-target bytes changed");
        byte[] patched = transformer.transform(HELPER, HELPER, original);
        check(patched != original, "carrier transformer did not match " + jar);
        check(transformer.transform(HELPER, HELPER, patched) == patched, "non-idempotent transform " + jar);
        ClassNode node = read(patched);
        String hook = R94CalmingCarrierHooks.class.getName().replace('.', '/');
        int total = 0;
        for (MethodNode method : node.methods) {
            boolean carrier = method.name.equals(probe) || method.name.equals(reaction);
            int hits = 0;
            for (AbstractInsnNode insn : method.instructions.toArray()) {
                if (!(insn instanceof MethodInsnNode) || !((MethodInsnNode) insn).owner.equals(hook)) continue;
                hits++;
                AbstractInsnNode originalCheck = insn.getPrevious().getPrevious().getPrevious().getPrevious().getPrevious();
                check(insn.getOpcode() == INVOKESTATIC && originalCheck.getOpcode() == IFEQ
                                && insn.getNext().getOpcode() == IFNE
                                && ((JumpInsnNode) insn.getNext()).label == ((JumpInsnNode) originalCheck).label,
                        "guard does not reuse the original next-entry branch in " + method.name);
            }
            check(hits == (carrier ? 1 : 0), "wrong hook count in " + method.name);
            if (carrier) new Analyzer<>(new BasicVerifier()).analyze(node.name, method);
            total += hits;
        }
        check(total == 2, "missing carrier hooks");

        ClassNode incompatible = read(original);
        MethodNode mismatched = incompatible.methods.stream().filter(m -> m.name.equals(reaction)).findFirst().get();
        // Break one anchor with a valid no-op; the other method must not be patched in isolation.
        for (AbstractInsnNode insn : mismatched.instructions.toArray()) {
            if (insn instanceof MethodInsnNode && "net/minecraft/item/crafting/Ingredient".equals(((MethodInsnNode) insn).owner)) {
                mismatched.instructions.insert(insn, new InsnNode(NOP));
                break;
            }
        }
        ClassWriter writer = new ClassWriter(0);
        incompatible.accept(writer);
        byte[] mismatchedBytes = writer.toByteArray();
        check(transformer.transform(HELPER, HELPER, mismatchedBytes) == mismatchedBytes, "partial transform on mismatch " + jar);
        return patched;
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode type = new ClassNode();
        new ClassReader(bytes).accept(type, 0);
        return type;
    }

    private static void exercise(boolean patched) throws Exception {
        ItemStack honey = R93CalmingBrewingJeiBootstrap.bootstrap();
        R93CalmingBrewingTagPacketFixture.publishServerOnly(honey);
        R93CalmingBrewingTagPacketFixture.accept(honey);
        ForgeRegistries.ITEMS.register(FFDItems.PHANTOM_MEMBRANE);
        FFDPotions.registerPotions(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
        FFDPotions.registerPotionTypes(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));

        ItemStack powder = new ItemStack(Items.GUNPOWDER);
        ItemStack breath = new ItemStack(Items.DRAGON_BREATH);
        ItemStack redstone = new ItemStack(Items.REDSTONE);
        ItemStack membrane = new ItemStack(FFDItems.PHANTOM_MEMBRANE);
        ItemStack awkward = potion(Items.POTIONITEM, PotionTypes.AWKWARD);
        ItemStack splashAwkward = potion(Items.SPLASH_POTION, PotionTypes.AWKWARD);
        ItemStack lingeringAwkward = potion(Items.LINGERING_POTION, PotionTypes.AWKWARD);
        ItemStack slow = potion(Items.POTIONITEM, FFDPotions.SLOW_FALLING_TYPE);
        brew(awkward, powder, splashAwkward);
        brew(splashAwkward, breath, lingeringAwkward);
        brew(potion(Items.POTIONITEM, PotionTypes.WATER), powder, potion(Items.SPLASH_POTION, PotionTypes.WATER));
        brew(potion(Items.POTIONITEM, PotionTypes.SWIFTNESS), redstone, potion(Items.POTIONITEM, PotionTypes.LONG_SWIFTNESS));
        brew(awkward, membrane, slow);
        brew(slow, redstone, potion(Items.POTIONITEM, FFDPotions.LONG_SLOW_FALLING));
        brew(slow, powder, potion(Items.SPLASH_POTION, FFDPotions.SLOW_FALLING_TYPE));
        brew(potion(Items.SPLASH_POTION, FFDPotions.SLOW_FALLING_TYPE), breath,
                potion(Items.LINGERING_POTION, FFDPotions.SLOW_FALLING_TYPE));
        check(BrewingRecipeRegistry.isValidIngredient(powder) && BrewingRecipeRegistry.isValidIngredient(breath),
                "stock reagents must remain valid in the top slot");

        for (Item form : Arrays.asList(Items.POTIONITEM, Items.SPLASH_POTION, Items.LINGERING_POTION)) {
            ItemStack input = potion(form, PotionTypes.AWKWARD);
            equal(potion(form, CalmingContent.NORMAL), BrewingRecipeRegistry.getOutput(input, honey), "real FFD honey keeps the form");
            for (PotionType type : Arrays.asList(CalmingContent.NORMAL, CalmingContent.LONG)) {
                brew(potion(form, type), redstone, ItemStack.EMPTY);
            }
        }
        for (PotionType type : Arrays.asList(CalmingContent.NORMAL, CalmingContent.LONG)) {
            brew(potion(Items.POTIONITEM, type), powder, patched ? ItemStack.EMPTY : potion(Items.SPLASH_POTION, type));
            brew(potion(Items.SPLASH_POTION, type), breath, patched ? ItemStack.EMPTY : potion(Items.LINGERING_POTION, type));
        }
        if (patched) {
            mixed(awkward, potion(Items.POTIONITEM, CalmingContent.NORMAL), powder, splashAwkward);
            mixed(splashAwkward, potion(Items.SPLASH_POTION, CalmingContent.LONG), breath, lingeringAwkward);
        }

        // Test-only incoming mixes make both types reachable from JEI's vanilla water seed, so
        // disappearance of the outgoing rows is not a false positive from an unreachable input.
        PotionHelper.addMix(PotionTypes.AWKWARD, Items.CLAY_BALL, CalmingContent.NORMAL);
        PotionHelper.addMix(PotionTypes.AWKWARD, Items.BRICK, CalmingContent.LONG);
        IngredientRegistry ingredients = jeiIngredients(powder, breath, redstone, membrane,
                new ItemStack(Items.NETHER_WART), new ItemStack(Items.CLAY_BALL), new ItemStack(Items.BRICK), honey);
        List<BrewingRecipeWrapper> rows = BrewingRecipeMaker.getBrewingRecipes(ingredients);
        edge(rows, awkward, powder, splashAwkward, 1);
        edge(rows, splashAwkward, breath, lingeringAwkward, 1);
        edge(rows, awkward, membrane, slow, 1);
        for (PotionType type : Arrays.asList(CalmingContent.NORMAL, CalmingContent.LONG)) {
            ItemStack normalForm = potion(Items.POTIONITEM, type);
            ItemStack splashForm = potion(Items.SPLASH_POTION, type);
            ItemStack seed = new ItemStack(type == CalmingContent.NORMAL ? Items.CLAY_BALL : Items.BRICK);
            edge(rows, awkward, seed, normalForm, 1);
            edge(rows, splashAwkward, seed, splashForm, 1);
            edge(rows, normalForm, powder, splashForm, patched ? 0 : 1);
            edge(rows, splashForm, breath, potion(Items.LINGERING_POTION, type), patched ? 0 : 1);
        }

        if (patched) {
            ItemStack calming = potion(Items.POTIONITEM, CalmingContent.NORMAL);
            ItemStack splashCalming = potion(Items.SPLASH_POTION, CalmingContent.NORMAL);
            ItemStack splashLong = potion(Items.SPLASH_POTION, CalmingContent.LONG);
            ItemStack splashThick = potion(Items.SPLASH_POTION, PotionTypes.THICK);
            check(BrewingRecipeRegistry.addRecipe(calming, powder, splashCalming), "register third-party Forge recipe");
            equal(ItemStack.EMPTY, vanilla().getOutput(calming, powder), "the untyped carrier is still blocked");
            equal(splashCalming, BrewingRecipeRegistry.getOutput(calming, powder), "explicit Forge output is not vetoed");
            PotionHelper.addMix(CalmingContent.LONG, Items.DRAGON_BREATH, PotionTypes.THICK);
            brew(splashLong, breath, splashThick);
            rows = BrewingRecipeMaker.getBrewingRecipes(ingredients);
            edge(rows, calming, powder, splashCalming, 1);
            edge(rows, splashLong, breath, splashThick, 1);
            edge(rows, splashLong, breath, potion(Items.LINGERING_POTION, CalmingContent.LONG), 0);

            // Later item conversions are still considered; only the stock-shaped match is skipped.
            PotionHelper.addContainerRecipe(Items.POTIONITEM, Items.GUNPOWDER, Items.LINGERING_POTION);
            brew(potion(Items.POTIONITEM, CalmingContent.LONG), powder, potion(Items.LINGERING_POTION, CalmingContent.LONG));
            brew(awkward, powder, splashAwkward);
        }
        System.out.println(patched
                ? "PASS: carrier parity, mixed-slot brews, JEI edges, vanilla/FFD controls and explicit third-party fall-through"
                : "PASS: unpatched control reproduces both stock calming carrier edges in Forge and JEI");
    }

    private static IBrewingRecipe vanilla() {
        IBrewingRecipe recipe = BrewingRecipeRegistry.getRecipes().get(0);
        check(recipe.getClass() == VanillaBrewingRecipe.class, "unexpected first Forge recipe");
        return recipe;
    }

    private static ItemStack potion(Item form, PotionType type) {
        return CalmingContent.potionStack(form, type);
    }

    private static void brew(ItemStack input, ItemStack reagent, ItemStack output) {
        String label = input.serializeNBT() + " + " + reagent.getItem().getRegistryName();
        check(PotionHelper.hasConversions(input, reagent) == !output.isEmpty(), "PotionHelper probe: " + label);
        ItemStack reaction = PotionHelper.doReaction(reagent, input);
        if (output.isEmpty()) check(reaction == input, "no-op must retain original stack: " + label);
        else equal(output, reaction, "PotionHelper reaction: " + label);
        equal(output, vanilla().getOutput(input, reagent), "native recipe: " + label);
        equal(output, BrewingRecipeRegistry.getOutput(input, reagent), "registry recipe: " + label);
        NonNullList<ItemStack> slots = NonNullList.withSize(5, ItemStack.EMPTY);
        slots.set(0, input);
        check(BrewingRecipeRegistry.canBrew(slots, reagent, BOTTOM) == !output.isEmpty(), "stand probe: " + label);
    }

    private static void mixed(ItemStack convertible, ItemStack calming, ItemStack reagent, ItemStack expected) {
        NonNullList<ItemStack> slots = NonNullList.withSize(5, ItemStack.EMPTY);
        slots.set(0, convertible);
        slots.set(2, calming);
        check(BrewingRecipeRegistry.canBrew(slots, reagent, BOTTOM), "mixed stand must brew the awkward slot");
        BrewingRecipeRegistry.brewPotions(slots, reagent, BOTTOM);
        equal(expected, slots.get(0), "awkward slot carrier");
        check(slots.get(2) == calming, "blocked slot changed during a mixed brew");
    }

    private static IngredientRegistry jeiIngredients(ItemStack... reagents) {
        SubtypeRegistry subtypes = new SubtypeRegistry();
        new VanillaPlugin().registerItemSubtypes(subtypes);
        StackHelper stacks = new StackHelper(subtypes);
        Internal.setStackHelper(stacks);
        ModIngredientRegistration registration = new ModIngredientRegistration();
        registration.register(VanillaTypes.ITEM, Arrays.asList(reagents), new ItemStackHelper(stacks), new ItemStackRenderer());
        IngredientRegistry result = registration.createIngredientRegistry(ForgeModIdHelper.getInstance(), new IngredientBlacklistInternal());
        Internal.setIngredientRegistry(result);
        return result;
    }

    private static void edge(List<BrewingRecipeWrapper> rows, ItemStack input, ItemStack reagent, ItemStack output, int count) {
        int seen = 0;
        for (BrewingRecipeWrapper row : rows) {
            Ingredients ingredients = new Ingredients();
            row.getIngredients(ingredients);
            List<List<ItemStack>> inputs = ingredients.getInputs(VanillaTypes.ITEM);
            if (inputs.get(0).stream().anyMatch(i -> ItemStack.areItemStacksEqual(i, input))
                    && inputs.get(3).stream().anyMatch(i -> ItemStack.areItemStacksEqual(i, reagent))
                    && ingredients.getOutputs(VanillaTypes.ITEM).get(0).stream().anyMatch(i -> ItemStack.areItemStacksEqual(i, output))) seen++;
        }
        check(seen == count, "JEI edge " + input.serializeNBT() + " + " + reagent.getItem().getRegistryName()
                + " -> " + output.serializeNBT() + ": expected " + count + ", got " + seen);
    }

    private static void equal(ItemStack expected, ItemStack actual, String label) {
        check(ItemStack.areItemStacksEqual(expected, actual), label + ": " + actual.serializeNBT());
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
