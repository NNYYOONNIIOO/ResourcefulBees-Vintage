package local.rb112.r67client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/** Single-use server-thread lane; the coordinator owns the joined client, ticks, and receipt. */
public final class BreederLane {
    private static final String NAMESPACE = "rbr67breeder";
    private static final ResourceLocation RECIPE = new ResourceLocation(NAMESPACE, "nested_breeding");
    private static final String[] PACK_FILES = {
            "data/" + NAMESPACE + "/tags/item/feed_flowers.json",
            "data/" + NAMESPACE + "/recipe/nested_breeding.json",
            "pack.mcmeta" // Install last so the directory is not a discoverable pack halfway through copy.
    };
    private static final int CYCLE = 100, FIRST_FEED = 3, SECOND_FEED = 2;
    private static final int ROW = TileBreeder.start(0), COLUMNS = 4;
    private static Run run;

    private BreederLane() {}

    /** Call at the end of a tick in the owned overworld, with the joined player at Q0. */
    public static void start(WorldServer world, EntityPlayerMP player, Path gameDir) throws Exception {
        MinecraftServer server = checkContext(world, player);
        require(run == null, "already started");
        Path saves = gameDir.toRealPath().resolve("saves");
        Path save = world.getSaveHandler().getWorldDirectory().toPath().toRealPath();
        require(saves.equals(save.getParent()) && saves.equals(saves.toRealPath()), "save is not directly under gameDir/saves: " + save);
        BlockPos q0 = player.getPosition();
        List<Trial> trials = trials();
        BlockPos pad = findPad(world, q0, trials.size());

        BreederRecipes.Snapshot before = BreederRecipes.active();
        require(before.all().stream().noneMatch(rule -> RECIPE.equals(rule.id)), "fixture recipe was already active");
        Path pack = installPack(save);
        JsonObject reload = reload(server);
        BreederRecipes.Snapshot published = BreederRecipes.active();
        require(before != published, "/reload did not publish a new breeder snapshot for " + pack);
        BreederRecipes.Recipe rule = null;
        for (BreederRecipes.Recipe candidate : published.all()) {
            if (!RECIPE.equals(candidate.id)) continue;
            require(rule == null, "duplicate recipe " + RECIPE);
            rule = candidate;
        }
        require(rule != null, "/reload did not install " + RECIPE);

        JsonObject evidence = new JsonObject();
        evidence.addProperty("schema", "rb-r67-breeder-nested/v1");
        evidence.addProperty("recipe", RECIPE.toString());
        evidence.addProperty("save_dir", save.toString());
        evidence.addProperty("pack_dir", pack.toString());
        evidence.add("q0", position(q0));
        reload.addProperty("snapshot_changed", before != published);
        reload.addProperty("recipes_before", before.all().size());
        reload.addProperty("recipes_after", published.all().size());
        reload.addProperty("fixture_before", 0);
        reload.addProperty("fixture_after", 1);
        evidence.add("reload", reload);
        BreederDisplay display = checkDisplay(published, rule, evidence);
        for (Trial trial : trials) trial.checkMatching(rule, display);

        JsonArray cases = new JsonArray();
        for (int i = 0; i < trials.size(); i++) {
            Trial trial = trials.get(i);
            trial.place(world, player, padPosition(pad, i));
            cases.add(trial.evidence);
        }
        evidence.add("cases", cases);
        Run next = new Run(world, player, published, rule, trials, evidence);
        next.observe(0);
        run = next;
    }

    /** Call once per subsequent overworld END tick. Null means the native cycle has not settled. */
    public static JsonObject tick(WorldServer world, EntityPlayerMP player) throws Exception {
        checkContext(world, player);
        require(run != null && run.world == world && run.player == player, "tick without start in this world/player");
        if (run.result != null) return run.result;
        require(BreederRecipes.active() == run.snapshot, "breeder snapshot changed while the lane was running");
        long offset = world.getTotalWorldTime() - run.startTick;
        if (offset == run.lastOffset) return null; // A repeated callback is not another world tick.
        require(offset == run.lastOffset + 1, "nonconsecutive world tick at +" + offset + " after +" + run.lastOffset);
        run.observe((int) offset);
        return run.result;
    }

    private static MinecraftServer checkContext(WorldServer world, EntityPlayerMP player) {
        MinecraftServer server = world.getMinecraftServer();
        require(server != null && server.isCallingFromMinecraftThread() && !world.isRemote
                && server.getWorld(0) == world && player.world == world, "expected the owning logical overworld thread and player");
        return server;
    }

    private static Path installPack(Path save) throws Exception {
        Path packs = save.resolve("datapacks");
        if (!Files.exists(packs, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(packs);
        require(Files.isDirectory(packs, LinkOption.NOFOLLOW_LINKS) && packs.equals(packs.toRealPath()),
                "datapacks directory redirected: " + packs);
        Path pack = Files.createDirectory(packs.resolve(NAMESPACE + "-nested")); // Never replace a previous probe's pack.
        for (String relative : PACK_FILES) {
            String name = "/" + NAMESPACE + "/pack/" + relative;
            try (InputStream source = BreederLane.class.getResourceAsStream(name)) {
                require(source != null, "missing probe JAR entry " + name);
                Path target = pack.resolve(relative);
                Files.createDirectories(target.getParent());
                Files.copy(source, target);
            }
        }
        return pack;
    }

    private static JsonObject reload(MinecraftServer server) {
        ReloadTrace trace = new ReloadTrace(server);
        int result;
        MinecraftForge.EVENT_BUS.register(trace);
        try {
            result = server.getCommandManager().executeCommand(server, "/reload");
        } finally {
            MinecraftForge.EVENT_BUS.unregister(trace);
        }
        // Forge can return 1 for a canceled command. Inspect the actual event after dispatch.
        require(result == 1 && trace.calls == 1 && !trace.event.isCanceled(), "/reload was not executed normally: result=" + result
                + ", events=" + trace.calls + ", canceled=" + (trace.event != null && trace.event.isCanceled()));
        JsonObject ordinary = new JsonObject();
        ordinary.addProperty("command", "/reload");
        ordinary.addProperty("command_result", result);
        ordinary.addProperty("forge_command_events", trace.calls);
        ordinary.addProperty("canceled", trace.event.isCanceled());
        return ordinary;
    }

    /** Public for Forge's generated event handler; registered only for the duration of the command. */
    public static final class ReloadTrace {
        private final MinecraftServer server;
        private int calls;
        private CommandEvent event;

        private ReloadTrace(MinecraftServer server) { this.server = server; }

        @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
        public void onCommand(CommandEvent observed) {
            if (observed.getSender() == server && observed.getCommand() instanceof CommandReload && observed.getParameters().length == 0) {
                calls++;
                event = observed;
            }
        }
    }

    private static BlockPos findPad(WorldServer world, BlockPos q0, int count) {
        // Prefer Q0's own chunk, then its eight immediate neighbors. Keep every pad away from chunk edges.
        int chunkX = q0.getX() >> 4, chunkZ = q0.getZ() >> 4;
        for (int radius = 0; radius <= 1; radius++) {
            for (int dy = 6; dy <= 30; dy += 4) {
                for (int dx = -radius; dx <= radius; dx++) for (int dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) continue;
                    BlockPos pad = new BlockPos(16 * (chunkX + dx) + 4, q0.getY() + dy, 16 * (chunkZ + dz) + 9);
                    boolean clear = true;
                    for (int i = 0; i < count && clear; i++) clear = isClear(world, padPosition(pad, i));
                    if (clear) return pad;
                }
            }
        }
        throw new IllegalStateException("R67 breeder: no loaded, clear pad near Q0 " + q0);
    }

    private static BlockPos padPosition(BlockPos pad, int index) {
        return pad.add(2 * (index % COLUMNS), 0, 2 * (index / COLUMNS));
    }

    private static boolean isClear(WorldServer world, BlockPos pos) {
        BlockPos roof = pos.up();
        return world.isValid(pos) && world.isValid(roof) && world.getWorldBorder().contains(pos)
                && world.isBlockLoaded(pos, false) && world.getBlockState(pos).getBlock() == Blocks.AIR
                && world.getBlockState(roof).getBlock() == Blocks.AIR;
    }

    private static List<Trial> trials() {
        return Arrays.asList(
                trial("orchid", true, false, redFlower(5, 1)),
                new Trial("allium_gold", true, false, new ItemStack(Items.COAL), redFlower(5, 2), new ItemStack(Items.GOLD_NUGGET, 3)),
                trial("dandelion_reversed", true, true, new ItemStack(Blocks.YELLOW_FLOWER, 5)),
                trial("poppy_subtracted", false, false, redFlower(5, 0)),
                trial("daisy_subtracted", false, false, redFlower(5, 8)),
                trial("paper_outside_base", false, false, new ItemStack(Items.PAPER, 5)),
                trial("orchid_short", false, false, redFlower(2, 1)),
                new Trial("iron_ingot_parent", false, false, new ItemStack(Items.IRON_INGOT), redFlower(5, 1), shard()),
                new Trial("paper_parent", false, false, new ItemStack(Items.PAPER), redFlower(5, 1), shard()),
                new Trial("quartz_subtracted", false, false, new ItemStack(Items.COAL), redFlower(5, 1), new ItemStack(Items.QUARTZ, 3)),
                new Trial("stick_optional", false, false, new ItemStack(Items.COAL), redFlower(5, 1), new ItemStack(Items.STICK, 3)));
    }

    private static Trial trial(String id, boolean match, boolean reversed, ItemStack feed) {
        return new Trial(id, match, reversed, new ItemStack(Items.COAL), feed, shard());
    }

    private static ItemStack shard() { return new ItemStack(Items.PRISMARINE_SHARD, 3); }
    private static ItemStack redFlower(int count, int metadata) { return new ItemStack(Blocks.RED_FLOWER, count, metadata); }

    private static BreederDisplay checkDisplay(BreederRecipes.Snapshot snapshot, BreederRecipes.Recipe rule, JsonObject evidence) {
        BreederDisplay row = null;
        for (BreederDisplay candidate : snapshot.displays()) {
            if (!RECIPE.equals(candidate.recipe)) continue;
            require(row == null, "multiple production display rows for " + RECIPE);
            row = candidate;
        }
        require(row != null, "missing production display for " + RECIPE);
        JsonObject display = new JsonObject();
        display.addProperty("source", "BreederRecipes.active().displays()");
        display.addProperty("row_count", 1);
        JsonObject first = new JsonObject(), second = new JsonObject();
        first.add("parent", projection("parent1.parent", row.first.jar, new ItemStack(Items.COAL)));
        first.add("feed", projection("parent1.feedItems", row.first.feed, redFlower(FIRST_FEED, 1),
                redFlower(FIRST_FEED, 2), new ItemStack(Blocks.YELLOW_FLOWER, FIRST_FEED)));
        second.add("parent", projection("parent2.parent", row.second.jar, new ItemStack(Items.CLAY_BALL)));
        second.add("feed", projection("parent2.feedItems", row.second.feed, new ItemStack(Items.FLINT, SECOND_FEED)));
        display.add("parent1", first);
        display.add("parent2", second);
        display.add("optional", projection("optional", row.extra, new ItemStack(Items.PRISMARINE_SHARD), new ItemStack(Items.GOLD_NUGGET)));
        require(ItemStack.areItemStacksEqual(row.first.returnItem(), new ItemStack(Items.GLASS_BOTTLE, FIRST_FEED))
                && row.second.returnItem().isEmpty(), "display return items differ from fixture");
        JsonArray firstReturns = new JsonArray();
        firstReturns.add(stack(row.first.returnItem()));
        first.add("returns", firstReturns);
        second.add("returns", new JsonArray());
        require(ItemStack.areItemStacksEqual(row.child(), new ItemStack(Items.EMERALD)) && row.childBee == null
                && row.weight == 1 && row.totalWeight == 1 && row.chance == 1, "display child or roll differs from fixture");
        display.add("child", stack(row.child()));
        display.addProperty("weight", row.weight);
        display.addProperty("total_weight", row.totalWeight);
        display.addProperty("chance", row.chance);

        // Use the actual representative stacks from the production table, including their amounts.
        ItemStack a = row.first.jar.stacks().get(0), b = row.second.jar.stacks().get(0), f = row.second.feed.stacks().get(0);
        int combinations = 0;
        for (ItemStack feed : row.first.feed.stacks()) for (ItemStack extra : row.extra.stacks()) {
            require(rule.matches(a, feed, b, f, extra) && rule.matches(b, f, a, feed, extra),
                    "production representative does not match in both parent orders: " + feed + " / " + extra);
            combinations++;
        }
        display.addProperty("combinations_matching_in_both_orders", combinations);
        evidence.add("display", display);
        return row;
    }

    private static JsonObject projection(String name, ResolvedIngredient ingredient, ItemStack... expected) {
        List<ItemStack> samples = ingredient.stacks();
        require(ingredient.amount == expected[0].getCount() && ingredient.jarMatch == ResolvedIngredient.JarMatch.NONE
                && samples.size() == expected.length, "unexpected display shape/count for " + name + ": " + samples);
        for (ItemStack want : expected) {
            require(samples.stream().anyMatch(sample -> ItemStack.areItemStacksEqual(want, sample)),
                    "missing display stack for " + name + ": " + want + " in " + samples);
        }
        JsonObject result = new JsonObject();
        result.addProperty("amount", ingredient.amount);
        JsonArray stacks = new JsonArray();
        for (ItemStack item : samples) stacks.add(stack(item));
        result.add("stacks", stacks);
        return result;
    }

    private static boolean projectedMatch(ResolvedIngredient ingredient, ItemStack input) {
        return input.getCount() >= ingredient.amount && ingredient.stacks().stream().anyMatch(sample ->
                ItemStack.areItemsEqual(sample, input) && ItemStack.areItemStackTagsEqual(sample, input));
    }

    private static JsonObject position(BlockPos pos) {
        JsonObject result = new JsonObject();
        result.addProperty("x", pos.getX());
        result.addProperty("y", pos.getY());
        result.addProperty("z", pos.getZ());
        return result;
    }

    private static JsonObject stack(ItemStack live) {
        JsonObject result = new JsonObject();
        result.addProperty("id", live.getItem().getRegistryName().toString());
        result.addProperty("meta", live.getMetadata());
        result.addProperty("count", live.getCount());
        if (live.hasTagCompound()) result.addProperty("snbt", live.getTagCompound().toString());
        return result;
    }

    private static JsonArray timers(int row0, int row1) {
        JsonArray result = new JsonArray();
        result.add(row0);
        result.add(row1);
        return result;
    }

    private static final class Trial {
        final String id;
        final boolean shouldMatch, reversed;
        final ItemStack[] seeded = new ItemStack[TileBreeder.SLOTS];
        final ItemStack[] committed;
        final JsonObject evidence = new JsonObject();
        final JsonArray observations = new JsonArray();
        BlockPos pos;
        TileBreeder tile;

        Trial(String id, boolean shouldMatch, boolean reversed, ItemStack parent, ItemStack feed, ItemStack extra) {
            this.id = id;
            this.shouldMatch = shouldMatch;
            this.reversed = reversed;
            Arrays.fill(seeded, ItemStack.EMPTY);
            int a = reversed ? ROW + 2 : ROW, b = reversed ? ROW : ROW + 2;
            seeded[a] = parent;
            seeded[a + 1] = feed;
            seeded[b] = new ItemStack(Items.CLAY_BALL);
            seeded[b + 1] = new ItemStack(Items.FLINT, 3);
            seeded[ROW + 4] = extra;
            committed = seeded.clone();
            if (shouldMatch) {
                committed[a + 1] = remainder(seeded[a + 1], FIRST_FEED);
                committed[b + 1] = remainder(seeded[b + 1], SECOND_FEED);
                committed[ROW + 4] = remainder(extra, 1);
                committed[TileBreeder.OUTPUT_START] = new ItemStack(Items.EMERALD);
                committed[TileBreeder.OUTPUT_START + 1] = new ItemStack(Items.GLASS_BOTTLE, FIRST_FEED);
            }
            evidence.addProperty("id", id);
            evidence.addProperty("expected_match", shouldMatch);
            evidence.addProperty("reversed", reversed);
            evidence.add("observations", observations);
        }

        private static ItemStack remainder(ItemStack source, int used) {
            ItemStack result = source.copy();
            result.shrink(used);
            return result;
        }

        void checkMatching(BreederRecipes.Recipe rule, BreederDisplay display) {
            boolean matched = rule.matches(seeded[ROW], seeded[ROW + 1], seeded[ROW + 2], seeded[ROW + 3], seeded[ROW + 4]);
            int a = reversed ? ROW + 2 : ROW, b = reversed ? ROW : ROW + 2;
            boolean projected = projectedMatch(display.first.jar, seeded[a]) && projectedMatch(display.first.feed, seeded[a + 1])
                    && projectedMatch(display.second.jar, seeded[b]) && projectedMatch(display.second.feed, seeded[b + 1])
                    && projectedMatch(display.extra, seeded[ROW + 4]);
            require(matched == shouldMatch && projected == matched, id + " match disagreement: expected=" + shouldMatch
                    + ", production recipe=" + matched + ", sized display=" + projected);
            evidence.addProperty("recipe_matches", matched);
            evidence.addProperty("display_matches", projected);
        }

        void place(WorldServer world, EntityPlayerMP player, BlockPos at) {
            pos = at;
            IBlockState state = BreederContent.BREEDER.getDefaultState();
            require(isClear(world, pos) && BreederContent.BREEDER.canPlaceBlockAt(world, pos)
                    && world.setBlockState(pos, state, 3), id + " could not place breeder at " + pos);
            BreederContent.BREEDER.onBlockPlacedBy(world, pos, state, player, new ItemStack(BreederContent.BREEDER));
            require(world.getTileEntity(pos) instanceof TileBreeder, id + " has no native breeder tile at " + pos);
            tile = (TileBreeder) world.getTileEntity(pos);
            require(!tile.hasItems(), id + " new breeder is not empty at " + pos);
            for (int i = ROW; i < ROW + 5; i++) tile.items().setStackInSlot(i, seeded[i].copy());
            evidence.add("breeder_pos", position(pos));
            evidence.add("roof_pos", position(pos.up()));
        }

        void observe(WorldServer world, BreederRecipes.Recipe rule, long start, int offset, boolean checkpoint) {
            String where = id + " at " + pos + " tick +" + offset;
            require(world.isBlockLoaded(pos, false) && world.getBlockState(pos).getBlock() == BreederContent.BREEDER
                    && world.getBlockState(pos.up()).getBlock() == BeeHouseContent.ROOF
                    && world.getTileEntity(pos) == tile && !tile.isInvalid(), "lost native block pair/tile: " + where);
            int elapsed = tile.elapsed(0), end = tile.end(0), idleElapsed = tile.elapsed(1), idleEnd = tile.end(1);
            require(elapsed == (shouldMatch && offset < CYCLE ? offset : 0) && end == (shouldMatch && offset <= CYCLE ? CYCLE : 0)
                    && idleElapsed == 0 && idleEnd == 0, "wrong timers " + elapsed + "/" + end + ", " + idleElapsed + "/" + idleEnd + ": " + where);
            ItemStack[] expected = offset >= CYCLE ? committed : seeded;
            JsonObject slots = checkpoint ? new JsonObject() : null;
            JsonArray changed = offset == CYCLE ? new JsonArray() : null;
            for (int i = 0; i < TileBreeder.SLOTS; i++) {
                ItemStack actual = tile.items().getStackInSlot(i);
                if (!ItemStack.areItemStacksEqual(actual, expected[i])) {
                    throw new IllegalStateException("R67 breeder: " + where + " slot " + i + " expected " + expected[i] + " but saw " + actual);
                }
                if (slots != null && !actual.isEmpty()) slots.add(Integer.toString(i), stack(actual));
                if (changed != null && !ItemStack.areItemStacksEqual(actual, seeded[i])) changed.add(i);
            }
            if (changed != null) evidence.add("changed_slots", changed);
            if (slots != null) {
                JsonObject sample = new JsonObject();
                sample.addProperty("offset", offset);
                sample.addProperty("world_tick", start + offset);
                sample.add("elapsed", timers(elapsed, idleElapsed));
                sample.add("end", timers(end, idleEnd));
                sample.add("slots", slots);
                observations.add(sample);
            }
            if (offset == CYCLE + 1) {
                boolean matches = rule.matches(tile.items().getStackInSlot(ROW), tile.items().getStackInSlot(ROW + 1),
                        tile.items().getStackInSlot(ROW + 2), tile.items().getStackInSlot(ROW + 3), tile.items().getStackInSlot(ROW + 4));
                require(!matches, "settled row still matches: " + where);
                evidence.addProperty("recipe_matches_after", matches);
            }
        }
    }

    private static final class Run {
        final WorldServer world;
        final EntityPlayerMP player;
        final BreederRecipes.Snapshot snapshot;
        final BreederRecipes.Recipe rule;
        final List<Trial> trials;
        final JsonObject evidence;
        final long startTick;
        int lastOffset;
        JsonObject result;

        Run(WorldServer world, EntityPlayerMP player, BreederRecipes.Snapshot snapshot, BreederRecipes.Recipe rule,
            List<Trial> trials, JsonObject evidence) {
            this.world = world;
            this.player = player;
            this.snapshot = snapshot;
            this.rule = rule;
            this.trials = trials;
            this.evidence = evidence;
            this.startTick = world.getTotalWorldTime();
        }

        void observe(int offset) {
            boolean checkpoint = offset <= 1 || offset >= CYCLE - 1;
            for (Trial trial : trials) trial.observe(world, rule, startTick, offset, checkpoint);
            lastOffset = offset;
            if (offset == CYCLE + 1) {
                evidence.addProperty("status", "PASS");
                evidence.addProperty("start_world_tick", startTick);
                evidence.addProperty("end_world_tick", world.getTotalWorldTime());
                evidence.addProperty("checked_world_ticks", offset);
                evidence.addProperty("cycle_ticks", CYCLE);
                evidence.addProperty("slots_per_tile", TileBreeder.SLOTS);
                result = evidence;
            }
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("R67 breeder: " + message);
    }
}
