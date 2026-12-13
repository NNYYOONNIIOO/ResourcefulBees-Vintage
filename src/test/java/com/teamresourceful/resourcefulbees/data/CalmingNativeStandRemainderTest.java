package com.teamresourceful.resourcefulbees.data;

import com.google.common.collect.ImmutableBiMap;
import com.google.common.collect.ImmutableMap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.registry.CalmingContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.init.PotionTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.launchwrapper.Launch;
import net.minecraft.potion.PotionEffect;
import net.minecraft.potion.PotionType;
import net.minecraft.potion.PotionUtils;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntityBrewingStand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.brewing.BrewingRecipeRegistry;
import net.minecraftforge.common.brewing.IBrewingRecipe;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.brewing.PotionBrewEvent;
import net.minecraftforge.fml.common.asm.transformers.deobf.FMLDeobfuscatingRemapper;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.IEventListener;
import net.minecraftforge.fml.common.eventhandler.ListenerList;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.registries.GameData;
import org.junit.Test;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static org.junit.Assert.*;

public final class CalmingNativeStandRemainderTest {
    @Test public void stock2859LosesLastHoneyButDropsGlassFromStacks() throws Throwable {
        run(false, "normalAndCanceledCycles");
    }

    @Test public void transformed2859KeepsLastHoneyRemainderAndStockEventBehavior() throws Throwable {
        run(true, "normalAndCanceledCycles");
    }

    @Test public void onlyActualDirectCalmingWinnersReceiveTheirDeclaredRemainder() throws Throwable {
        run(true, "winnerSelection");
    }

    @Test public void standHintsSurviveMissesAndReloadWithoutFreezingRecipeBodies() throws Throwable {
        run(true, "currentRecipeSelection");
    }

    private void run(boolean transformed, String scenario) throws Throwable {
        URL[] urls = ((URLClassLoader) getClass().getClassLoader()).getURLs();
        try (ForgeLoader isolated = new ForgeLoader(urls, transformed)) {
            Class<?> fixture = isolated.loadClass(Fixture.class.getName());
            ThreadGroup server = (ThreadGroup) isolated.loadClass(SidedThreadGroups.class.getName()).getField("SERVER").get(null);
            FutureTask<Void> task = new FutureTask<>(() -> {
                fixture.getMethod(scenario).invoke(fixture.getConstructor(boolean.class).newInstance(transformed));
                return null;
            });
            Thread thread = new Thread(server, task, "native calming stand test");
            thread.setContextClassLoader(isolated);
            thread.setDaemon(true);
            thread.start();
            try {
                task.get(30, TimeUnit.SECONDS);
            } catch (ExecutionException failure) {
                Throwable cause = failure.getCause();
                throw cause instanceof InvocationTargetException ? cause.getCause() : cause;
            } finally {
                task.cancel(true);
            }
        }
    }

    private static final class ForgeLoader extends URLClassLoader {
        private static final String STAND = "net.minecraft.tileentity.TileEntityBrewingStand";
        private static final String REGISTRY = "net.minecraftforge.common.brewing.BrewingRecipeRegistry";
        private static final String BREW_EVENT = "net.minecraftforge.event.brewing.PotionBrewEvent";
        private static final String REMAINDER_TRANSFORMER = "com.teamresourceful.resourcefulbees.core.CalmingRemainderTransformer";
        private static final String EVENT_TRANSFORMER = "net.minecraftforge.fml.common.asm.transformers.EventSubscriptionTransformer";
        private final boolean transformed;
        private final Map<String, Object> transformers = new HashMap<>();

        ForgeLoader(URL[] urls, boolean transformed) {
            super(urls, null);
            this.transformed = transformed;
        }

        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            boolean brewEvent = name.equals(BREW_EVENT) || name.startsWith(BREW_EVENT + "$");
            boolean remainder = transformed && (name.equals(STAND) || name.equals(REGISTRY));
            if (!brewEvent && !remainder) return super.findClass(name);
            URL resource = findResource(name.replace('.', '/') + ".class");
            if (resource == null) throw new ClassNotFoundException(name);
            try (InputStream stream = resource.openStream()) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] block = new byte[4096];
                for (int read; (read = stream.read(block)) != -1;) buffer.write(block, 0, read);
                byte[] stock = buffer.toByteArray();
                // Run Forge's own event transformer in both lanes; @Cancelable does not work on
                // the raw mapped Pre class. Only the two actual mapped 2859 brewing classes differ.
                String transformerName = brewEvent ? EVENT_TRANSFORMER : REMAINDER_TRANSFORMER;
                Object transformer = transformers.get(transformerName);
                if (transformer == null) {
                    transformer = loadClass(transformerName).getConstructor().newInstance();
                    transformers.put(transformerName, transformer);
                }
                byte[] defined = (byte[]) transformer.getClass().getMethod("transform", String.class, String.class, byte[].class)
                        .invoke(transformer, name, name, stock.clone());
                assertNotNull(name, defined);
                if (remainder) assertFalse("R94 did not transform " + name, Arrays.equals(stock, defined));
                return defineClass(name, defined, 0, defined.length);
            } catch (InvocationTargetException failure) {
                throw new ClassNotFoundException("Transforming " + name, failure.getCause());
            } catch (IOException | ReflectiveOperationException failure) {
                throw new ClassNotFoundException("Preparing " + name, failure);
            }
        }
    }

    public static final class Fixture {
        private final boolean transformed;
        private final Item rainbow;
        private final int busId;
        private final ListenerList preListeners;
        private final ListenerList postListeners;

        public Fixture(boolean transformed) throws Exception {
            this.transformed = transformed;
            assertEquals(2859, ForgeVersion.getBuildVersion());
            // Same isolated bootstrap as CalmingBrewingTagTest. Use the mapped official FFD
            // 1.7.1 (9983436) from the build's pinned dependency, not a stand-in item.
            Launch.blackboard = new HashMap<>();
            Launch.blackboard.put("fml.deobfuscatedEnvironment", true);
            Bootstrap.register();
            String tabs = "net/minecraft/creativetab/CreativeTabs";
            field(FMLDeobfuscatingRemapper.class, "classNameBiMap").set(FMLDeobfuscatingRemapper.INSTANCE, ImmutableBiMap.of(tabs, tabs));
            field(FMLDeobfuscatingRemapper.class, "fieldNameMaps").set(FMLDeobfuscatingRemapper.INSTANCE,
                    ImmutableMap.of(tabs, ImmutableMap.of("field_78033_n:null", "tabIndex")));
            field(FMLDeobfuscatingRemapper.class, "methodNameMaps").set(FMLDeobfuscatingRemapper.INSTANCE, ImmutableMap.of());
            ForgeRegistries.ITEMS.register(FFDItems.HONEY_BOTTLE);
            HoneyContent.load(BundledDefaults.load(false, false));
            HoneyContent.registerBlocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            HoneyContent.registerItems(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            rainbow = ForgeRegistries.ITEMS.getValue(new ResourceLocation("resourcefulbees", "rainbow_honey_bottle"));
            assertNotNull(rainbow);
            CalmingContent.effects(new RegistryEvent.Register<>(new ResourceLocation("potions"), ForgeRegistries.POTIONS));
            CalmingContent.types(new RegistryEvent.Register<>(new ResourceLocation("potion_types"), ForgeRegistries.POTION_TYPES));
            publishBrewing(RecipeItemTags.prepare(Collections.emptyMap()));
            assertArrayEquals(new int[]{0, 1, 2, 4}, (int[]) field(TileEntityBrewingStand.class, "OUTPUT_SLOTS").get(null));

            // Use the real event bus without starting FML's mod-container discovery.
            busId = field(MinecraftForge.EVENT_BUS.getClass(), "busID").getInt(MinecraftForge.EVENT_BUS);
            preListeners = new PotionBrewEvent.Pre(NonNullList.create()).getListenerList();
            postListeners = new PotionBrewEvent.Post(NonNullList.create()).getListenerList();
            assertNotSame(preListeners, postListeners);
        }

        public void normalAndCanceledCycles() {
            CalmingContent.brewing();
            ItemStack last = transformed ? new ItemStack(Items.GLASS_BOTTLE) : ItemStack.EMPTY;
            for (Item honey : Arrays.asList(FFDItems.HONEY_BOTTLE, rainbow)) {
                assertTrue(BrewingRecipeRegistry.isValidIngredient(new ItemStack(honey)));
                for (Item[] forms : Arrays.asList(new Item[]{Items.POTIONITEM},
                        new Item[]{Items.POTIONITEM, Items.SPLASH_POTION, Items.LINGERING_POTION})) {
                    BrewWorld single = new BrewWorld(honey(honey, 1));
                    fill(single, forms);
                    tickBrew(single, pre -> {
                        pre.setItem(0, CalmingContent.potionStack(PotionTypes.WATER));
                        pre.getItem(3).setCount(2);
                    });
                    single.expect(last, 0, "pre", "1035", "post");
                    assertCalmed(single, forms);

                    BrewWorld stacked = new BrewWorld(honey(honey, 2));
                    fill(stacked, forms);
                    tickBrew(stacked);
                    stacked.expect(honey(honey, 1), 1, "pre", "drop", "1035", "post");
                    assertCalmed(stacked, forms);
                    fill(stacked, forms);
                    tickBrew(stacked);
                    stacked.expect(last, 0, "pre", "1035", "post");
                    assertCalmed(stacked, forms);
                }
            }

            ItemStack honey = honey(FFDItems.HONEY_BOTTLE, 1);
            BrewWorld unchanged = new BrewWorld(honey.copy(), awkward(Items.POTIONITEM));
            tickBrew(unchanged, pre -> pre.setCanceled(true));
            // Forge 2859 posts Post on cancellation if at least one event slot equals its live slot.
            unchanged.expect(honey, 0, "pre", "post");
            assertStack(awkward(Items.POTIONITEM), unchanged.slot(0));

            ItemStack replacement = honey(rainbow, 1);
            BrewWorld edited = new BrewWorld(honey.copy(), awkward(Items.POTIONITEM));
            tickBrew(edited, pre -> {
                pre.setItem(3, replacement.copy());
                pre.setItem(1, new ItemStack(Items.STICK));
                pre.setCanceled(true);
            });
            edited.expect(replacement, 0, "pre", "post");
            assertStack(new ItemStack(Items.STICK), edited.slot(1));
            assertStack(awkward(Items.POTIONITEM), edited.slot(0));

            ItemStack erased = new ItemStack(Items.STICK);
            BrewWorld allEdited = new BrewWorld(honey.copy(), awkward(Items.POTIONITEM));
            tickBrew(allEdited, pre -> {
                for (int i = 0; i < pre.getLength(); i++) pre.setItem(i, erased.copy());
                pre.setCanceled(true);
            });
            allEdited.expect(erased, 0, "pre");
            for (int i = 0; i < allEdited.stand.getSizeInventory(); i++) assertStack(erased, allEdited.slot(i));
        }

        private static void publishBrewing(RecipeItemTags tags) throws IOException {
            BrewingRecipeRuntime.publish(BrewingRecipeRuntime.prepare(Collections.emptyMap(), Collections.emptyMap(),
                    tags, LegacyRecipeOrder.FILE_ORDER, LegacyRecipeConditions.Context.withoutTags()));
        }

        public void winnerSelection() throws Exception {
            Item ffd = FFDItems.HONEY_BOTTLE;
            ItemStack glass = new ItemStack(Items.GLASS_BOTTLE);
            boolean[] shadow = {true};
            boolean[] probe = {false};
            int[] nestedCalls = {0};
            assertTrue(BrewingRecipeRegistry.addRecipe(recipe((input, ingredient) -> {
                if (!shadow[0] || ingredient.getItem() != ffd || input.getItem() != Items.POTIONITEM
                        || PotionUtils.getPotionFromItem(input) != PotionTypes.AWKWARD) return ItemStack.EMPTY;
                if (probe[0]) {
                    nestedCalls[0]++;
                    // Same live reagent, different input to bypass this earlier recipe in the nested lookup.
                    ItemStack nested = BrewingRecipeRegistry.getOutput(awkward(Items.LINGERING_POTION), ingredient);
                    assertPotion(nested, Items.LINGERING_POTION, CalmingContent.NORMAL);
                }
                return CalmingContent.potionStack(CalmingContent.NORMAL);
            })));
            CalmingContent.brewing();

            BrewWorld shadowed = new BrewWorld(new ItemStack(ffd), awkward(Items.POTIONITEM));
            tickBrew(shadowed);
            shadowed.expect(ItemStack.EMPTY, 0, "pre", "1035", "post");
            assertPotion(shadowed.slot(0), Items.POTIONITEM, CalmingContent.NORMAL);

            BrewWorld mixed = new BrewWorld(new ItemStack(ffd), awkward(Items.POTIONITEM), glass.copy(), awkward(Items.GLASS_BOTTLE));
            tickBrew(mixed);
            mixed.expect(glass, 0, "pre", "1035", "post");
            assertPotion(mixed.slot(0), Items.POTIONITEM, CalmingContent.NORMAL);
            assertStack(glass, mixed.slot(1));
            assertPotion(mixed.slot(2), Items.GLASS_BOTTLE, CalmingContent.NORMAL);

            BrewWorld nested = new BrewWorld(new ItemStack(ffd), awkward(Items.POTIONITEM));
            tickBrew(nested, pre -> probe[0] = true);
            assertEquals("one nested lookup during apply, none during preview", 1, nestedCalls[0]);
            nested.expect(ItemStack.EMPTY, 0, "pre", "1035", "post");
            assertPotion(nested.slot(0), Items.POTIONITEM, CalmingContent.NORMAL);
            probe[0] = false;

            shadow[0] = false;
            BrewWorld previewOnly = new BrewWorld(new ItemStack(ffd), awkward(Items.POTIONITEM));
            tickBrew(previewOnly, pre -> shadow[0] = true);
            previewOnly.expect(ItemStack.EMPTY, 0, "pre", "1035", "post");
            assertPotion(previewOnly.slot(0), Items.POTIONITEM, CalmingContent.NORMAL);

            ItemStack tooMany = awkward(Items.POTIONITEM);
            tooMany.setCount(2);
            BrewWorld noMatch = new BrewWorld(new ItemStack(ffd), glass.copy(), tooMany.copy());
            noMatch.stand.update();
            assertEquals(0, noMatch.stand.getField(0));
            noMatch.expect(new ItemStack(ffd), 0);
            assertStack(glass, noMatch.slot(0));
            assertStack(tooMany, noMatch.slot(1));

            ResourceLocation tag = RecipeItemTags.HONEY_BOTTLES;
            publishBrewing(RecipeItemTags.prepare(Collections.singletonMap(tag, Collections.singletonList(
                    LegacyDataPacks.generatedTag(tag, Arrays.asList(Items.WATER_BUCKET.getRegistryName(),
                            Items.STICK.getRegistryName(), Items.DRAGON_BREATH.getRegistryName()))))));
            BrewWorld bucket = new BrewWorld(new ItemStack(Items.WATER_BUCKET), awkward(Items.POTIONITEM));
            tickBrew(bucket);
            bucket.expect(new ItemStack(Items.BUCKET), 0, "pre", "1035", "post");
            assertPotion(bucket.slot(0), Items.POTIONITEM, CalmingContent.NORMAL);

            BrewWorld stick = new BrewWorld(new ItemStack(Items.STICK), awkward(Items.POTIONITEM));
            tickBrew(stick);
            stick.expect(ItemStack.EMPTY, 0, "pre", "1035", "post");
            assertPotion(stick.slot(0), Items.POTIONITEM, CalmingContent.NORMAL);

            for (int count : new int[]{1, 2}) {
                BrewWorld vanilla = new BrewWorld(new ItemStack(Items.DRAGON_BREATH, count), awkward(Items.SPLASH_POTION));
                tickBrew(vanilla);
                if (count == 1) vanilla.expect(ItemStack.EMPTY, 0, "pre", "1035", "post");
                else vanilla.expect(new ItemStack(Items.DRAGON_BREATH), 1, "pre", "drop", "1035", "post");
                assertPotion(vanilla.slot(0), Items.LINGERING_POTION, PotionTypes.AWKWARD);
            }
            BrewWorld vanillaAndCalming = new BrewWorld(new ItemStack(Items.DRAGON_BREATH),
                    awkward(Items.SPLASH_POTION), awkward(Items.POTIONITEM));
            tickBrew(vanillaAndCalming);
            vanillaAndCalming.expect(glass, 0, "pre", "1035", "post");
            assertPotion(vanillaAndCalming.slot(0), Items.LINGERING_POTION, PotionTypes.AWKWARD);
            assertPotion(vanillaAndCalming.slot(1), Items.POTIONITEM, CalmingContent.NORMAL);
        }

        public void currentRecipeSelection() throws IOException {
            CalmingContent.brewing();
            publishOverlap("healing");
            BrewWorld first = new BrewWorld(new ItemStack(Items.WATER_BUCKET), CalmingContent.potionStack(PotionTypes.WATER));
            first.stand.update(); // Only the lower-ranked recipe matches this preview.
            assertEquals(400, first.stand.getField(0));
            first.stand.setInventorySlotContents(0, awkward(Items.POTIONITEM));
            first.stand.setInventorySlotContents(1, awkward(Items.SPLASH_POTION));
            publishOverlap("swiftness"); // Same ID, new output; the stand is still mid-timer.

            BrewWorld fresh = new BrewWorld(new ItemStack(Items.WATER_BUCKET), awkward(Items.POTIONITEM));
            tickBrew(fresh);
            fresh.expect(new ItemStack(Items.BUCKET), 0, "pre", "1035", "post");
            assertPotion(fresh.slot(0), Items.POTIONITEM, PotionTypes.STRENGTH);
            tickBrew(first, pre -> {}, true);
            first.expect(new ItemStack(Items.BUCKET), 0, "pre", "1035", "post");
            assertPotion(first.slot(0), Items.POTIONITEM, PotionTypes.SWIFTNESS);
            assertPotion(first.slot(1), Items.SPLASH_POTION, PotionTypes.SWIFTNESS);

            BrewWorld mixed = new BrewWorld(new ItemStack(Items.WATER_BUCKET), awkward(Items.POTIONITEM),
                    CalmingContent.potionStack(Items.SPLASH_POTION, PotionTypes.WATER), awkward(Items.LINGERING_POTION));
            tickBrew(mixed);
            mixed.expect(new ItemStack(Items.BUCKET), 0, "pre", "1035", "post");
            assertPotion(mixed.slot(0), Items.POTIONITEM, PotionTypes.STRENGTH);
            assertPotion(mixed.slot(1), Items.SPLASH_POTION, PotionTypes.SWIFTNESS);
            assertPotion(mixed.slot(2), Items.LINGERING_POTION, PotionTypes.SWIFTNESS);

            // A miss cancels this native timer but must not clear this stand's last successful ID.
            mixed.stand.setInventorySlotContents(0, CalmingContent.potionStack(PotionTypes.WATER));
            mixed.stand.setInventorySlotContents(1, ItemStack.EMPTY);
            mixed.stand.setInventorySlotContents(2, ItemStack.EMPTY);
            mixed.stand.setInventorySlotContents(3, new ItemStack(Items.WATER_BUCKET));
            mixed.stand.update();
            assertEquals(400, mixed.stand.getField(0));
            mixed.stand.setInventorySlotContents(0, CalmingContent.potionStack(PotionTypes.THICK));
            mixed.stand.update();
            assertEquals(0, mixed.stand.getField(0));
            mixed.stand.setInventorySlotContents(0, awkward(Items.POTIONITEM));
            tickBrew(mixed);
            assertPotion(mixed.slot(0), Items.POTIONITEM, PotionTypes.SWIFTNESS);

            BrewWorld removed = new BrewWorld(new ItemStack(Items.WATER_BUCKET), CalmingContent.potionStack(PotionTypes.WATER));
            removed.stand.update();
            assertEquals(400, removed.stand.getField(0));
            removed.stand.setInventorySlotContents(0, awkward(Items.POTIONITEM));
            publishOverlap(null);
            tickBrew(removed, pre -> {}, true);
            removed.expect(new ItemStack(Items.BUCKET), 0, "pre", "1035", "post");
            assertPotion(removed.slot(0), Items.POTIONITEM, PotionTypes.STRENGTH);
        }

        private static void publishOverlap(String lowOutput) throws IOException {
            Map<ResourceLocation, JsonObject> recipes = new HashMap<>();
            recipes.put(new ResourceLocation("lab", "a_high"), customBrew("\"minecraft:awkward\"", "strength"));
            if (lowOutput != null) recipes.put(new ResourceLocation("lab", "z_low"),
                    customBrew("[\"minecraft:awkward\",\"minecraft:water\"]", lowOutput));
            BrewingRecipeRuntime.publish(BrewingRecipeRuntime.prepare(recipes, Collections.emptyMap(),
                    RecipeItemTags.prepare(Collections.emptyMap()), LegacyRecipeOrder.FILE_ORDER, LegacyRecipeConditions.Context.withoutTags()));
        }

        private static JsonObject customBrew(String input, String output) {
            return new JsonParser().parse("{\"type\":\"resourcefulbees:potion_ingredient_brewing\",\"input\":{\"potions\":" + input
                    + "},\"reagent\":\"minecraft:water_bucket\",\"output\":\"minecraft:" + output + "\"}").getAsJsonObject();
        }

        private void tickBrew(BrewWorld world) { tickBrew(world, pre -> {}); }

        private void tickBrew(BrewWorld world, Consumer<PotionBrewEvent.Pre> edit) { tickBrew(world, edit, false); }

        private void tickBrew(BrewWorld world, Consumer<PotionBrewEvent.Pre> edit, boolean alreadyStarted) {
            TileEntityBrewingStand stand = world.stand;
            world.trace.clear();
            world.drops.clear();
            world.post.clear();
            IEventListener pre = event -> {
                assertTrue(event.isCancelable());
                PotionBrewEvent.Pre brewing = (PotionBrewEvent.Pre) event;
                assertEquals(5, brewing.getLength());
                for (int i = 0; i < brewing.getLength(); i++) {
                    assertStack(world.slot(i), brewing.getItem(i));
                    if (!world.slot(i).isEmpty()) assertNotSame(world.slot(i), brewing.getItem(i));
                }
                world.trace.add("pre");
                edit.accept(brewing);
            };
            IEventListener post = event -> {
                assertFalse(event.isCancelable());
                PotionBrewEvent.Post brewing = (PotionBrewEvent.Post) event;
                assertEquals(5, brewing.getLength());
                world.trace.add("post");
                for (int i = 0; i < brewing.getLength(); i++) {
                    assertSame(world.slot(i), brewing.getItem(i));
                    world.post.add(brewing.getItem(i).copy());
                }
            };
            preListeners.register(busId, EventPriority.NORMAL, pre);
            postListeners.register(busId, EventPriority.NORMAL, post);
            try {
                assertEquals(alreadyStarted ? 400 : 0, stand.getField(0));
                if (!alreadyStarted) stand.update();
                for (int remaining = 400; remaining > 0; remaining--) {
                    assertEquals("native brew timer", remaining, stand.getField(0));
                    assertTrue("no events before brew completion", world.trace.isEmpty());
                    stand.update();
                }
                assertEquals(0, stand.getField(0));
            } finally {
                preListeners.unregister(busId, pre);
                postListeners.unregister(busId, post);
            }
        }

        private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        }

        private static IBrewingRecipe recipe(BiFunction<ItemStack, ItemStack, ItemStack> getOutput) {
            return new IBrewingRecipe() {
                @Override public boolean isInput(ItemStack input) { return true; }
                @Override public boolean isIngredient(ItemStack ingredient) { return true; }
                @Override public ItemStack getOutput(ItemStack input, ItemStack ingredient) { return getOutput.apply(input, ingredient); }
            };
        }

        private static ItemStack honey(Item item, int count) {
            return new ItemStack(item, count).setStackDisplayName("Named honey");
        }

        private static ItemStack awkward(Item form) { return CalmingContent.potionStack(form, PotionTypes.AWKWARD); }

        private static void fill(BrewWorld world, Item[] forms) {
            for (int i = 0; i < forms.length; i++) {
                ItemStack input = awkward(forms[i]).setStackDisplayName("Bottle " + i);
                input.getTagCompound().setString("rbtest", "Keep " + i);
                input.getTagCompound().setInteger("CustomPotionColor", 34);
                PotionUtils.appendEffects(input, Collections.singletonList(new PotionEffect(MobEffects.SPEED, 42)));
                world.stand.setInventorySlotContents(i, input);
            }
        }

        private static void assertCalmed(BrewWorld world, Item[] forms) {
            for (int i = 0; i < forms.length; i++) {
                ItemStack result = world.slot(i);
                assertPotion(result, forms[i], CalmingContent.NORMAL);
                assertEquals("Bottle " + i, result.getDisplayName());
                assertEquals("Keep " + i, result.getTagCompound().getString("rbtest"));
                assertFalse(result.getTagCompound().hasKey("CustomPotionEffects"));
                assertFalse(result.getTagCompound().hasKey("CustomPotionColor"));
            }
            for (int i = forms.length; i < 3; i++) assertTrue(world.slot(i).isEmpty());
            assertStack(new ItemStack(Items.BLAZE_POWDER), world.slot(4));
        }

        private static void assertPotion(ItemStack stack, Item form, PotionType type) {
            assertSame(form, stack.getItem());
            assertEquals(1, stack.getCount());
            assertSame(type, PotionUtils.getPotionFromItem(stack));
        }
    }

    private static void assertStack(ItemStack expected, ItemStack actual) {
        assertTrue("expected " + expected + " " + expected.getTagCompound() + ", got " + actual + " " + actual.getTagCompound(),
                ItemStack.areItemStacksEqual(expected, actual));
    }

    private static final class BrewWorld extends World {
        private static final BlockPos POS = new BlockPos(12, 64, -5);
        final TileEntityBrewingStand stand = new TileEntityBrewingStand();
        final List<String> trace = new ArrayList<>();
        final List<ItemStack> post = new ArrayList<>();
        final List<ItemStack> drops = new ArrayList<>();

        BrewWorld(ItemStack reagent, ItemStack... bottles) {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "brewing test"),
                    new WorldProviderSurface(), new Profiler(), false);
            stand.setWorld(this);
            stand.setPos(POS);
            for (int i = 0; i < bottles.length; i++) stand.setInventorySlotContents(i, bottles[i]);
            stand.setInventorySlotContents(3, reagent);
            stand.setInventorySlotContents(4, new ItemStack(Items.BLAZE_POWDER, 2));
        }

        ItemStack slot(int slot) { return stand.getStackInSlot(slot); }

        void expect(ItemStack reagent, int dropCount, String... events) {
            assertEquals(Arrays.asList(events), trace);
            assertStack(reagent, slot(3));
            assertEquals(dropCount, drops.size());
            for (ItemStack drop : drops) assertStack(new ItemStack(Items.GLASS_BOTTLE), drop);
            if (trace.contains("post")) {
                assertEquals(5, post.size());
                for (int i = 0; i < post.size(); i++) assertStack(slot(i), post.get(i));
            }
        }

        @Override public void playEvent(int type, BlockPos pos, int data) {
            assertEquals(1035, type);
            assertEquals(POS, pos);
            assertEquals(0, data);
            trace.add("1035");
        }

        @Override public boolean spawnEntity(Entity entity) {
            assertTrue(entity instanceof EntityItem);
            trace.add("drop");
            drops.add(((EntityItem) entity).getItem().copy());
            return true;
        }

        // No chunks, save handler, or block-state simulation; the actual stand ticks against air.
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }
}
