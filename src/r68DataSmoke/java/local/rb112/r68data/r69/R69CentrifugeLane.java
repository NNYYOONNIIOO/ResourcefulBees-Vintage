package local.rb112.r68data.r69;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.centrifuge.BlockCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifugeCrank;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.capability.IFluidTankProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Native centrifuge checks driven by the R68 integrated server probe. */
public final class R69CentrifugeLane {
    private static final ResourceLocation VISIBLE = new ResourceLocation("r69", "centrifuge/custom_item_display");
    private static final ResourceLocation HIDDEN = new ResourceLocation("r69", "centrifuge/hidden_item_display");
    private static final int STEPS = 8; // One rotation, explicitly selected in both fixtures.
    private static final int MACHINE_SLOTS = 13;

    private final WorldServer world;
    private final EntityPlayerMP player;
    private final Trial[] trials;
    private final long setupTick;
    private final long[] attemptTicks = new long[STEPS];
    private long lastTick;
    private int steps;

    public static void writeFixtures(Path pack) throws Exception {
        CentrifugeRecipes.Prepared prior = CentrifugeRecipes.current();
        require(!prior.ids().contains(VISIBLE) && !prior.ids().contains(HIDDEN), "fixtures already published before reload");
        writeRecipe(pack, VISIBLE, "{\"neoforge:ingredient_type\":\"neoforge:difference\","
                + "\"base\":[\"minecraft:stick\",\"minecraft:coal\",\"minecraft:charcoal\"],\"subtracted\":\"minecraft:coal\"}",
                "minecraft:charcoal", "minecraft:brick");
        writeRecipe(pack, HIDDEN, "\"minecraft:clay_ball\"", "minecraft:coal", "minecraft:paper");
    }

    private static void writeRecipe(Path pack, ResourceLocation id, String base, String display, String output) throws IOException {
        Path file = pack.resolve("data/" + id.getResourceDomain() + "/recipe/" + id.getResourcePath() + ".json");
        Files.createDirectories(file.getParent());
        String json = "{\"type\":\"resourcefulbees:centrifuge\",\"rotations\":1,"
                + "\"ingredient\":{\"neoforge:ingredient_type\":\"neoforge:custom_display\",\"base\":" + base + ","
                + "\"display\":{\"type\":\"minecraft:item\",\"item\":\"" + display + "\"}},"
                + "\"itemOutputs\":[{\"pool\":[{\"item\":\"" + output + "\"}]}]}\n";
        Files.write(file, json.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    public R69CentrifugeLane(WorldServer world, EntityPlayerMP player, BlockPos base) throws Exception {
        this.world = world;
        this.player = player;
        checkOwner();
        setupTick = lastTick = world.getTotalWorldTime();
        declarations(); // Read the publication from main's first /reload, not a lane-local prepare.

        require(base.getY() >= 0 && base.getY() < world.getActualHeight() - 1, "rack outside build height: " + base);
        BlockPos start = new BlockPos(base.getX(), base.getY(), base.getZ());
        BlockPos[] rack = {start, start.add(2, 0, 0), start.add(0, 0, 2), start.add(2, 0, 2)};
        for (BlockPos pos : rack) {
            require(world.isBlockLoaded(pos) && world.isAirBlock(pos) && world.isAirBlock(pos.up()),
                    "reserve a loaded, empty machine and crank position at " + pos);
        }
        trials = new Trial[] {
            new Trial("stick", VISIBLE, rack[0], new ItemStack(Items.STICK), new ItemStack(Items.BRICK)),
            new Trial("charcoal", VISIBLE, rack[1], charcoal(), new ItemStack(Items.BRICK)),
            new Trial("coal", VISIBLE, rack[2], new ItemStack(Items.COAL), ItemStack.EMPTY),
            new Trial("hidden_clay_ball", HIDDEN, rack[3], new ItemStack(Items.CLAY_BALL), new ItemStack(Items.PAPER))
        };
    }

    public void tick(int offset) throws Exception {
        checkOwner();
        require(offset >= 0, "negative driver offset");
        if (offset == 0 || steps == STEPS) return;
        long now = world.getTotalWorldTime();
        require(now >= lastTick, "world clock moved backwards");
        if (now == lastTick) return;

        // The real crank checks the supplied hand. Do not empty a hand or alter the player.
        EnumHand hand = player.getHeldItem(EnumHand.OFF_HAND).isEmpty() ? EnumHand.OFF_HAND : EnumHand.MAIN_HAND;
        require(player.getHeldItem(hand).isEmpty(), "the probe player needs an empty hand for crank activation");
        for (Trial trial : trials) trial.crank(hand, steps + 1);
        attemptTicks[steps++] = now;
        lastTick = now;
    }

    public JsonObject evidence() throws Exception {
        checkOwner();
        require(steps == STEPS, "expected eight distinct native activation ticks, got " + steps);
        JsonObject result = new JsonObject();
        result.addProperty("schema", "r69-centrifuge-lane/v1");
        result.addProperty("setup_world_tick", setupTick);
        result.addProperty("evidence_world_tick", world.getTotalWorldTime());
        JsonArray ticks = new JsonArray();
        for (long tick : attemptTicks) ticks.add(tick);
        result.add("attempt_world_ticks", ticks);
        // R68 reloads again to change the wax tag. Both fixture IDs and declarations must still hold.
        result.add("recipe_declarations", declarations());
        JsonObject cases = new JsonObject();
        for (Trial trial : trials) cases.add(trial.name, trial.evidence());
        result.add("cases", cases);
        result.addProperty("status", "PASS");
        return result;
    }

    private void checkOwner() {
        MinecraftServer server = world.getMinecraftServer();
        require(server != null && server.isCallingFromMinecraftThread() && !world.isRemote
                && world.provider.getDimension() == 0 && player.getServerWorld() == world
                && server.getPlayerList().getPlayerByUUID(player.getUniqueID()) == player,
                "expected the R68 overworld and its logged-in player on the server thread");
    }

    private static JsonObject declarations() {
        CentrifugeRecipes.Prepared active = CentrifugeRecipes.current();
        require(active.ids().contains(VISIBLE) && active.ids().contains(HIDDEN), "both fixture IDs must be published");
        CentrifugeRecipes.Bound visibleMatch = CentrifugeRecipes.forManualInput(new ItemStack(Items.STICK));
        CentrifugeRecipes.Bound hiddenMatch = CentrifugeRecipes.forManualInput(new ItemStack(Items.CLAY_BALL));
        require(visibleMatch != null && CentrifugeRecipes.forManualInput(charcoal()) == visibleMatch
                && CentrifugeRecipes.forManualInput(new ItemStack(Items.COAL)) == null
                && hiddenMatch != null && hiddenMatch != visibleMatch, "wrong published manual matches");

        CentrifugeDisplay visible = null;
        for (CentrifugeDisplay row : active.displayRecipes()) {
            require(!HIDDEN.equals(row.id()), "nonmatching coal display must not make a row");
            if (VISIBLE.equals(row.id())) {
                require(visible == null, "duplicate visible display row");
                visible = row;
            }
        }
        require(visible != null, "missing the visible display row");
        List<ItemStack> inputs = visible.inputs();
        require(inputs.size() == 1 && ItemStack.areItemStacksEqual(charcoal(), inputs.get(0)),
                "expected exactly one display input: untagged coal metadata 1, count 1");
        require(visible.itemPools().size() == 1 && visible.fluidPools().isEmpty(), "unexpected visible display pools");
        List<ItemStack> results = visible.itemPools().get(0).stacks();
        require(results.size() == 1 && ItemStack.areItemStacksEqual(new ItemStack(Items.BRICK), results.get(0)),
                "wrong visible display output");

        JsonObject evidence = new JsonObject();
        evidence.add(VISIBLE.toString(), declaration(active, VISIBLE, visible));
        evidence.add(HIDDEN.toString(), declaration(active, HIDDEN, null));
        return evidence;
    }

    private static JsonObject declaration(CentrifugeRecipes.Prepared active, ResourceLocation id, CentrifugeDisplay row) {
        JsonObject result = new JsonObject();
        result.addProperty("server_bound", active.ids().contains(id));
        result.addProperty("server_display_row", row != null);
        JsonArray inputs = new JsonArray();
        if (row != null) for (ItemStack input : row.inputs()) inputs.add(stack(input));
        result.add("display_inputs", inputs);
        return result;
    }

    private static ItemStack charcoal() { return new ItemStack(Items.COAL, 1, 1); }

    private static JsonObject stack(ItemStack stack) {
        JsonObject result = new JsonObject();
        result.addProperty("count", stack.getCount());
        if (!stack.isEmpty()) {
            result.addProperty("id", stack.getItem().getRegistryName().toString());
            result.addProperty("metadata", stack.getMetadata());
        }
        return result;
    }

    private final class Trial {
        private final String name;
        private final ResourceLocation recipe;
        private final BlockPos pos;
        private final ItemStack input, expectedOutput, inputBefore;
        private final TileCentrifuge tile;
        private final ContainerCentrifuge slots;
        private final int[] crankPositions = new int[STEPS];
        private int accepted;

        private Trial(String name, ResourceLocation recipe, BlockPos pos, ItemStack input, ItemStack expectedOutput) {
            this.name = name;
            this.recipe = recipe;
            this.pos = pos;
            this.input = input;
            this.expectedOutput = expectedOutput;
            require(world.setBlockState(pos, CentrifugeContent.CENTRIFUGE.getDefaultState())
                    && world.setBlockState(pos.up(), CentrifugeContent.CRANK.getDefaultState()), name + ": could not place base and crank");
            require(world.getTileEntity(pos) instanceof TileCentrifuge && world.getTileEntity(pos.up()) instanceof TileCentrifugeCrank,
                    name + ": missing native tiles");
            tile = (TileCentrifuge) world.getTileEntity(pos);
            slots = new ContainerCentrifuge(player.inventory, tile); // Never opened on the player.
            Slot slot = slots.getSlot(0);
            require(slot.getStack().isEmpty() && slot.isItemValid(input), name + ": native input slot not ready");
            slot.putStack(input.copy());
            check(0);
            inputBefore = slot.getStack().copy();
        }

        private void crank(EnumHand hand, int step) {
            check(step - 1);
            BlockPos top = pos.up();
            IBlockState state = world.getBlockState(top);
            boolean used = state.getBlock().onBlockActivated(world, top, state, player, hand, EnumFacing.UP, .5f, .5f, .5f);
            require(used == matches(), name + ": wrong crank acceptance at step " + step);
            if (used) accepted++;
            crankPositions[step - 1] = check(step);
        }

        private boolean matches() { return !expectedOutput.isEmpty(); }

        private int check(int step) {
            String where = name + " at step " + step;
            require(world.isBlockLoaded(pos), where + ": rack unloaded");
            IBlockState state = world.getBlockState(pos);
            require(state.getBlock() == CentrifugeContent.CENTRIFUGE && world.getTileEntity(pos) == tile && !tile.isInvalid()
                    && world.getBlockState(pos.up()).getBlock() == CentrifugeContent.CRANK
                    && world.getTileEntity(pos.up()) instanceof TileCentrifugeCrank, where + ": lost native machine or crank");
            int rotation = state.getValue(BlockCentrifuge.ROTATION);
            boolean finished = matches() && step == STEPS;
            require(rotation == (matches() ? 1 + step % STEPS : 1), where + ": wrong crank position " + rotation);
            if (!finished) require(state.getValue(BlockCentrifuge.USABLE) == matches(), where + ": wrong usable flag");
            require(ItemStack.areItemStacksEqual(slots.getSlot(0).getStack(), finished ? ItemStack.EMPTY : input),
                    where + ": wrong input remaining");
            for (int slot = 1; slot < MACHINE_SLOTS; slot++) {
                require(ItemStack.areItemStacksEqual(slots.getSlot(slot).getStack(), finished && slot == 1 ? expectedOutput : ItemStack.EMPTY),
                        where + ": wrong output in slot " + slot);
            }
            for (IFluidTankProperties tank : tile.tanks().getTankProperties()) {
                require(tank.getContents() == null, where + ": unexpected fluid output");
            }
            return rotation;
        }

        private JsonObject evidence() {
            check(STEPS);
            require(accepted == (matches() ? STEPS : 0), name + ": wrong activation total");
            ItemStack remaining = slots.getSlot(0).getStack();
            JsonObject result = new JsonObject();
            result.addProperty("fixture_recipe", recipe.toString());
            result.addProperty("activations_attempted", crankPositions.length);
            result.addProperty("activations_accepted", accepted);
            result.addProperty("input_consumed", inputBefore.getCount() - remaining.getCount());
            result.add("input_before", stack(inputBefore));
            result.add("input_after", stack(remaining));
            result.add("output", stack(slots.getSlot(1).getStack()));
            JsonArray coords = new JsonArray();
            coords.add(pos.getX()); coords.add(pos.getY()); coords.add(pos.getZ());
            result.add("base_pos", coords);
            JsonArray positions = new JsonArray();
            for (int position : crankPositions) positions.add(position);
            result.add("crank_positions_after_steps", positions);
            return result;
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("r69 centrifuge: " + message);
    }
}
