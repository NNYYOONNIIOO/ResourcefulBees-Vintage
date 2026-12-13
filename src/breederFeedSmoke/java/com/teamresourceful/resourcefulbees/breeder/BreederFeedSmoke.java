package com.teamresourceful.resourcefulbees.breeder;

import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/** Real Forge world pack, placed tile, and inventory. Not included in the production mod. */
@Mod(modid = BreederFeedSmoke.ID, name = "RB Breeder Feed Smoke", version = "1", clientSideOnly = true,
        dependencies = "required-after:resourcefulbees")
@Mod.EventBusSubscriber(modid = BreederFeedSmoke.ID, value = Side.CLIENT)
public final class BreederFeedSmoke {
    static final String ID = "rbfeedprobe";
    private static final String WORLD = "RBBreederFeedSmoke";
    private static final Path RESULT = Paths.get("breeder-feed-result.txt");
    private static final Path EVIDENCE = Paths.get("breeder-feed-evidence.txt");
    private static final Path PACK = Paths.get("saves", WORLD, "datapacks", "rbfeed");
    private static final long DEADLINE = System.nanoTime() + TimeUnit.MINUTES.toNanos(3);
    private static final int TIME = 100;
    private static final ResourceLocation VANILLA_COAL_RECIPE = new ResourceLocation("resourcefulbees", "breeder/coal_bee_coal_bee_coal_bee");
    private static final Case OMITTED = new Case("omitted", "sugar", "", 1, true);
    private static final Case ZERO = new Case("zero", "paper", "0", 0, false);
    private static final Case ZERO_RETURN = new Case("zero_return", "beetroot_seeds", "0", 0, true);
    private static final Case NEGATIVE = new Case("negative", "wheat_seeds", "-1", -1, false);
    private static final Case MIN = new Case("negative_min", "carrot", "-2147483648", Integer.MIN_VALUE, true);
    private static final Case PRECEDENCE = new Case("extract_before_returns", "redstone", "0", 0, true, -2);
    private static final Case AT_LIMIT = new Case("at_limit", "stick", "64", 64, true);
    private static final Case ABOVE_LIMIT = new Case("above_limit", "potato", "65", 65, true);
    private static final Case LARGE = new Case("large", "pumpkin_seeds", "130", 130, true);
    private static final Case FRACTION = new Case("fraction", "melon_seeds", "2.75", 2, true);
    private static final Case NEG_FRACTION = new Case("negative_fraction", "feather", "-1.75", -1, false);
    private static final Case SMALL_NEG_FRACTION = new Case("small_negative_fraction", "nether_wart", "-0.75", 0, false);
    private static final Case NULL = new Case("explicit_null", "apple", "null", 1, true);
    private static final List<Case> CASES = Arrays.asList(OMITTED, ZERO, ZERO_RETURN, NEGATIVE, MIN, PRECEDENCE, AT_LIMIT,
            ABOVE_LIMIT, LARGE, FRACTION, NEG_FRACTION, SMALL_NEG_FRACTION, NULL);
    private static boolean launched, submitted, stopping;
    private static volatile String result;
    // Accessed only on the integrated server thread.
    private static TileBreeder[] controls;
    private static ItemStack[][] controlBefore;
    private static int controlTicks, completed;

    @SubscribeEvent public static void clientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stopping) return;
        Minecraft client = Minecraft.getMinecraft();
        try {
            if (result == null && System.nanoTime() - DEADLINE >= 0) throw new IllegalStateException("Timed out");
            if (result == null && !launched && client.currentScreen instanceof GuiMainMenu) {
                writePack();
                launched = true;
                client.gameSettings.pauseOnLostFocus = false;
                client.gameSettings.renderDistanceChunks = 3;
                client.launchIntegratedServer(WORLD, WORLD, new WorldSettings(9963505L, GameType.CREATIVE, false, false, WorldType.FLAT));
            } else if (result == null && launched && client.world != null && client.player != null) {
                if (client.currentScreen instanceof GuiIngameMenu) client.displayGuiScreen(null);
                if (!submitted && client.currentScreen == null) {
                    MinecraftServer server = client.getIntegratedServer();
                    require(server != null && !server.isDedicatedServer(), "Expected local integrated server");
                    submitted = true;
                    server.addScheduledTask(() -> serverTest(server));
                }
            }
        } catch (Throwable failure) {
            failed(failure);
        }
        if (result != null) {
            stopping = true;
            try { Files.write(RESULT, (result + "\n").getBytes(StandardCharsets.UTF_8)); }
            catch (IOException failure) { FMLLog.log.error("[breeder feed smoke] cannot write result", failure); }
            client.shutdown();
        }
    }

    private static void serverTest(MinecraftServer server) {
        try {
            WorldServer world = server.getWorld(0);
            BlockPos pos = server.getPlayerList().getPlayers().get(0).getPosition().add(2, 2, 0);
            List<BreederDisplay> displays = BreederRecipes.active().displays();
            BreederDisplay zero = displays.stream().filter(row -> ZERO.id().equals(row.recipe)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("Runnable zero-feed recipe is missing from the live snapshot"));
            require(zero.first.feed.amount == 0 && zero.first.returnItem().isEmpty()
                    && zero.first.feed.stacks().size() == 1
                    && ItemStack.areItemStacksEqual(zero.first.feed.stacks().get(0), new ItemStack(Items.PAPER)),
                    "Zero-feed recipe must display one matching paper and consume none");
            require(displays.stream().anyMatch(row -> VANILLA_COAL_RECIPE.equals(row.recipe))
                    && displays.stream().anyMatch(row -> OMITTED.id().equals(row.recipe))
                    && displays.stream().noneMatch(row -> ZERO_RETURN.id().equals(row.recipe) || NEGATIVE.id().equals(row.recipe)
                            || ABOVE_LIMIT.id().equals(row.recipe)), "Feed boundary recipe disturbed the live display snapshot");
            run(world, pos, OMITTED, Stock.NORMAL, 3, Expect.COMMIT, 1);
            run(world, pos, ZERO, Stock.NORMAL, 3, Expect.COMMIT);
            run(world, pos, ZERO, Stock.EMPTY, 0, Expect.NO_MATCH);
            run(world, pos, ZERO, Stock.WRONG, 3, Expect.NO_MATCH);
            run(world, pos, ZERO_RETURN, Stock.NORMAL, 3, Expect.REJECTED_ZERO_RETURN);
            run(world, pos, NEGATIVE, Stock.NORMAL, 3, Expect.REJECTED_NEGATIVE);
            run(world, pos, NEGATIVE, Stock.EMPTY, 0, Expect.NO_MATCH);
            run(world, pos, MIN, Stock.NORMAL, 3, Expect.REJECTED_NEGATIVE);
            run(world, pos, NEGATIVE, Stock.BLOCK_CHILD, 3, Expect.BLOCKED);
            run(world, pos, PRECEDENCE, Stock.NORMAL, 3, Expect.REJECTED_NEGATIVE);
            run(world, pos, AT_LIMIT, Stock.NORMAL, 64, Expect.COMMIT, 64);
            run(world, pos, ABOVE_LIMIT, Stock.NORMAL, 66, Expect.NO_MATCH);
            run(world, pos, ABOVE_LIMIT, Stock.RAW, 65, Expect.COMMIT, 64, 1);
            run(world, pos, ABOVE_LIMIT, Stock.BLOCK_FIRST_RETURN, 66, Expect.BLOCKED);
            run(world, pos, LARGE, Stock.NORMAL, 131, Expect.NO_MATCH);
            run(world, pos, LARGE, Stock.RAW, 131, Expect.COMMIT, 64, 64, 2);
            run(world, pos, FRACTION, Stock.NORMAL, 3, Expect.COMMIT, 2);
            run(world, pos, FRACTION, Stock.BLOCK_SECOND_RETURN, 3, Expect.BLOCKED);
            run(world, pos, NEG_FRACTION, Stock.NORMAL, 3, Expect.REJECTED_NEGATIVE);
            run(world, pos, SMALL_NEG_FRACTION, Stock.NORMAL, 3, Expect.COMMIT);
            run(world, pos, NULL, Stock.NORMAL, 3, Expect.COMMIT, 1);
            controls = new TileBreeder[] {
                    setup(world, pos, OMITTED, 3, Stock.NORMAL, 0, false),
                    setup(world, pos.add(2, 0, 0), NEGATIVE, 3, Stock.NORMAL, 0, false),
                    setup(world, pos.add(4, 0, 0), ZERO_RETURN, 3, Stock.NORMAL, 0, false)
            };
            controlBefore = Arrays.stream(controls).map(BreederFeedSmoke::snapshot).toArray(ItemStack[][]::new);
        } catch (Throwable failure) {
            failed(failure);
        }
    }

    @SubscribeEvent public static void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || result != null || controls == null) return;
        try {
            if (++controlTicks == 60) {
                for (int i = 0; i < controls.length; i++) assertInventory("natural control before completion " + i, controls[i], controlBefore[i]);
            }
            if (controlTicks < 210) return;
            assertInventory("natural legal commit", controls[0], committed(controlBefore[0], 0, false, 1, 1));
            for (int i = 1; i < controls.length; i++) {
                TileBreeder rejected = controls[i];
                require(rejected.end(0) == TIME && rejected.elapsed(0) > 0, "Invalid natural control did not keep ticking " + i);
                assertInventory("natural rollback " + i, rejected, controlBefore[i]);
            }
            require(completed == 21, "Incomplete transaction matrix: " + completed);
            note("PASS BREEDER_FEED_MATRIX " + completed + " cases + 3 natural-tick controls");
            result = "PASS";
        } catch (Throwable failure) {
            failed(failure);
        }
    }

    private static void run(WorldServer world, BlockPos pos, Case c, Stock stock, int supplied, Expect expected, int... returns) throws IOException {
        int row = c == MIN ? 1 : 0;
        boolean swap = row == 1;
        TileBreeder tile = setup(world, pos, c, supplied, stock, row, swap);
        ItemStack[] before = snapshot(tile);
        int start = TileBreeder.start(row);
        int firstFood = start + (swap ? 3 : 1);
        String name = c.name + "/" + stock;
        boolean match = expected != Expect.NO_MATCH;
        require((BreederRecipes.find(before[start], before[start + 1], before[start + 2], before[start + 3], before[start + 4]) != null) == match,
                "Invalid match expectation " + name);
        for (int tick = 1; tick < TIME; tick++) tile.update();
        require(tile.elapsed(row) == (match ? TIME - 1 : 0) && tile.end(row) == (match ? TIME : 0), "Unexpected cached recipe/timing: " + name);
        assertInventory(name + " at tick 99", tile, before);
        tile.update(); // Even rejected feed transfers must return normally.
        require(tile.elapsed(row) == 0, "Timer did not reset " + name);
        assertInventory(name + " at tick 100", tile, expected == Expect.COMMIT ? committed(before, row, swap, c.amount, returns) : before);
        note(name + " raw=" + (c.raw.isEmpty() ? "<omitted>" : c.raw) + " decoded=" + c.amount + "/" + c.second
                + " supplied=" + supplied + " stored=" + before[firstFood].getCount() + " matched=" + match
                + " result=" + expected
                + " before=" + contents(before) + " after=" + contents(snapshot(tile)));
        completed++;
    }

    private static TileBreeder setup(WorldServer world, BlockPos pos, Case c, int supplied, Stock stock, int row, boolean swap) {
        world.setBlockToAir(pos);
        require(world.setBlockState(pos, BreederContent.BREEDER.getDefaultState()), "could not place breeder");
        require(world.getTileEntity(pos) instanceof TileBreeder, "real breeder tile missing");
        TileBreeder tile = (TileBreeder) world.getTileEntity(pos);
        int start = TileBreeder.start(row);
        int firstFood = start + (swap ? 3 : 1), secondFood = start + (swap ? 1 : 3);
        tile.items().setStackInSlot(start, new ItemStack(BeeContainers.jar()).setStackDisplayName("First parent"));
        tile.items().setStackInSlot(start + 2, new ItemStack(BeeContainers.jar()).setStackDisplayName("Second parent"));
        tile.items().setStackInSlot(start + 4, new ItemStack(Items.PRISMARINE_SHARD));
        tile.items().setStackInSlot(secondFood, new ItemStack(Items.FLINT, 3));
        if (supplied > 0) {
            ItemStack food = stock == Stock.WRONG ? new ItemStack(Blocks.DIRT) : LegacyItemIds.requireItem(new ResourceLocation("minecraft", c.food));
            food.setCount(supplied);
            if (stock == Stock.RAW || stock == Stock.BLOCK_FIRST_RETURN) {
                require(supplied > food.getMaxStackSize(), "Fixture must really be an overstack");
                tile.items().setStackInSlot(firstFood, food);
                require(tile.items().getStackInSlot(firstFood).getCount() == supplied, "Public handler did not hold a real overstack");
            } else {
                int inserted = Math.min(supplied, food.getMaxStackSize());
                require(tile.items().insertItem(firstFood, food, false).getCount() == supplied - inserted
                        && tile.items().getStackInSlot(firstFood).getCount() == inserted, "Normal insertion exceeded stack capacity");
            }
        }
        tile.items().setStackInSlot(11, new ItemStack(Items.EMERALD, stock == Stock.BLOCK_CHILD ? 64 : 2));
        if (stock == Stock.BLOCK_CHILD || stock == Stock.BLOCK_FIRST_RETURN || stock == Stock.BLOCK_SECOND_RETURN) {
            for (int slot = 12; slot < TileBreeder.SLOTS; slot++) tile.items().setStackInSlot(slot, new ItemStack(Blocks.COBBLESTONE, 64));
            if (stock == Stock.BLOCK_FIRST_RETURN) tile.items().setStackInSlot(12, new ItemStack(Items.DYE, 63, 15));
            if (stock == Stock.BLOCK_SECOND_RETURN) {
                tile.items().setStackInSlot(12, new ItemStack(Items.DYE, 62, 15));
                tile.items().setStackInSlot(13, new ItemStack(Items.GLASS_BOTTLE, 63));
            }
        }
        BreederRecipes.Recipe defined = BreederRecipes.all().stream().filter(recipe -> c.id().equals(recipe.id)).findFirst()
                .orElseThrow(() -> new AssertionError("World pack recipe not loaded: " + c.id()));
        require(defined.first.amount == c.amount && defined.second.amount == c.second, "Wrong decoded count: " + c.id());
        ItemStack[] input = snapshot(tile);
        List<BreederRecipes.Recipe> matches = BreederRecipes.all().stream().filter(recipe -> recipe.matches(
                input[start], input[start + 1], input[start + 2], input[start + 3], input[start + 4])).collect(Collectors.toList());
        require(matches.equals(defined.matches(input[start], input[start + 1], input[start + 2], input[start + 3], input[start + 4])
                ? Collections.singletonList(defined) : Collections.emptyList()), "Ambiguous tile recipe: " + c.id());
        return tile;
    }

    private static ItemStack[] committed(ItemStack[] before, int row, boolean swap, int taken, int... returns) {
        ItemStack[] after = before.clone();
        int start = TileBreeder.start(row);
        int first = start + (swap ? 3 : 1), second = start + (swap ? 1 : 3);
        after[first] = before[first].copy();
        after[first].shrink(taken);
        if (after[first].isEmpty()) after[first] = ItemStack.EMPTY;
        after[second] = new ItemStack(Items.FLINT);
        after[start + 4] = ItemStack.EMPTY;
        after[11] = new ItemStack(Items.EMERALD, 3);
        int output = 12;
        for (int count : returns) after[output++] = new ItemStack(Items.DYE, count, 15);
        after[output] = new ItemStack(Items.GLASS_BOTTLE, 2);
        return after;
    }

    private static ItemStack[] snapshot(TileBreeder tile) {
        ItemStack[] state = new ItemStack[TileBreeder.SLOTS];
        for (int i = 0; i < state.length; i++) state[i] = tile.items().getStackInSlot(i).copy();
        return state;
    }

    private static String contents(ItemStack[] state) {
        StringJoiner slots = new StringJoiner(", ", "[", "]");
        for (int i = 0; i < state.length; i++) {
            ItemStack stack = state[i];
            if (!stack.isEmpty()) slots.add(i + ":" + stack.getItem().getRegistryName() + "@" + stack.getMetadata() + "*" + stack.getCount());
        }
        return slots.toString();
    }

    private static void assertInventory(String label, TileBreeder tile, ItemStack[] expected) {
        for (int i = 0; i < expected.length; i++) {
            ItemStack actual = tile.items().getStackInSlot(i);
            require(ItemStack.areItemStacksEqual(expected[i], actual), label + " slot " + i + ": expected " + expected[i] + ", got " + actual);
        }
    }

    private static void writePack() throws IOException {
        Files.createDirectories(PACK);
        Files.write(PACK.resolve("pack.mcmeta"), "{\"pack\":{\"description\":\"Forge breeder feed probe\",\"min_format\":121,\"max_format\":121}}".getBytes(StandardCharsets.UTF_8));
        Path recipes = PACK.resolve("data/" + ID + "/recipe");
        Files.createDirectories(recipes);
        for (Case c : CASES) Files.write(recipes.resolve(c.name + ".json"), c.json().getBytes(StandardCharsets.UTF_8));
    }

    private static void note(String message) throws IOException {
        Files.write(EVIDENCE, (message + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        FMLLog.log.info("[breeder feed smoke] {}", message);
    }

    private static void failed(Throwable failure) {
        result = "FAIL: " + failure;
        FMLLog.log.error("[breeder feed smoke] unexpected failure", failure);
    }

    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    private enum Stock { NORMAL, EMPTY, WRONG, RAW, BLOCK_CHILD, BLOCK_FIRST_RETURN, BLOCK_SECOND_RETURN }
    private enum Expect { COMMIT, NO_MATCH, REJECTED_NEGATIVE, REJECTED_ZERO_RETURN, BLOCKED }

    private static final class Case {
        final String name, food, raw;
        final int amount, second;
        final boolean returned;

        Case(String name, String food, String raw, int amount, boolean returned) { this(name, food, raw, amount, returned, 2); }
        Case(String name, String food, String raw, int amount, boolean returned, int second) {
            this.name = name; this.food = food; this.raw = raw; this.amount = amount; this.returned = returned; this.second = second;
        }

        ResourceLocation id() { return new ResourceLocation(ID, name); }

        String json() {
            return "{\"type\":\"resourcefulbees:breeder\",\"time\":" + TIME + ",\"optional\":\"minecraft:prismarine_shard\","
                    + "\"parent1\":{\"parent\":\"resourcefulbees:bee_jar\",\"feedItems\":\"minecraft:" + food + "\""
                    + (raw.isEmpty() ? "" : ",\"feedAmount\":" + raw)
                    + (returned ? ",\"returnItem\":{\"id\":\"minecraft:bone_meal\",\"count\":7}" : "")
                    + "},\"parent2\":{\"parent\":\"resourcefulbees:bee_jar\",\"feedItems\":\"minecraft:flint\",\"feedAmount\":" + second
                    + ",\"returnItem\":{\"id\":\"minecraft:glass_bottle\",\"count\":7}},"
                    + "\"outputs\":[{\"child\":{\"id\":\"minecraft:emerald\",\"count\":7},\"chance\":1,\"weight\":1}]}";
        }
    }
}
