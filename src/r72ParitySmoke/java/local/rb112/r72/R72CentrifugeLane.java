package local.rb112.r72;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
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
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.IFluidTankProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/** Native crank witness with an independent paper rejection control and a reloaded JEI display row. */
public final class R72CentrifugeLane {
    static final ResourceLocation CRANK_RECIPE = new ResourceLocation("r72_centrifuge", "cranked");
    static final ResourceLocation JEI_RECIPE = new ResourceLocation("r72_centrifuge", "named_alternatives");
    static final String NAME = "R72 Kiln Charcoal";
    static final int LARGE_MB = 134217728;
    private static final int STEPS = 8, OBSERVE_TICKS = 400, MACHINE_SLOTS = 13;
    private static final String NAMED_CHARCOAL = "{\"id\":\"minecraft:charcoal\",\"count\":2,"
            + "\"components\":{\"minecraft:custom_name\":\"" + NAME + "\"}}";

    public static void writeFixtures(Path pack) throws IOException {
        write(pack, CRANK_RECIPE, "{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"minecraft:stick\","
                + "\"rotations\":1,\"itemOutputs\":[{\"pool\":[{\"item\":" + NAMED_CHARCOAL + "}]}],"
                + "\"fluidOutputs\":[{\"pool\":[{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":250}}]}]}");
        write(pack, JEI_RECIPE, "{\"type\":\"resourcefulbees:centrifuge\","
                + "\"ingredient\":[\"minecraft:poisonous_potato\",\"minecraft:potato\"],\"inputAmount\":2,\"rotations\":2,"
                + "\"itemOutputs\":[{\"chance\":0.5,\"pool\":[{\"item\":" + NAMED_CHARCOAL + ",\"weight\":1},"
                + "{\"item\":{\"id\":\"minecraft:gold_nugget\",\"count\":3},\"weight\":3}]},"
                + "{\"pool\":[{\"item\":\"minecraft:brick\"}]}],"
                + "\"fluidOutputs\":[{\"chance\":0.25,\"pool\":[{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":250},\"weight\":3},"
                + "{\"fluid\":{\"id\":\"minecraft:lava\",\"amount\":750},\"weight\":1}]},"
                + "{\"chance\":0.4,\"pool\":[{\"fluid\":{\"id\":\"minecraft:lava\",\"amount\":" + LARGE_MB + "}}]}]}");
    }

    private static void write(Path pack, ResourceLocation id, String json) throws IOException {
        require(!CentrifugeRecipes.current().ids().contains(id), "fixture was already published: " + id);
        Path file = pack.resolve("data/" + id.getResourceDomain() + "/recipe/" + id.getResourcePath() + ".json");
        Files.createDirectories(file.getParent());
        Files.write(file, (json + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private final WorldServer world;
    private final EntityPlayerMP player;
    private final BlockPos site;
    private final Machine cranked;
    private final Machine paper;
    private final CentrifugeRecipes.Prepared published;
    private final JsonObject publishedJei;
    private final long setup;
    private final JsonObject before;
    private final JsonObject paperBefore;
    private final JsonArray worldTicks = new JsonArray();
    private final JsonArray crankStages = new JsonArray();
    private final JsonArray paperAttempts = new JsonArray();
    private int ticks;

    public R72CentrifugeLane(WorldServer world, EntityPlayerMP player, BlockPos site) {
        this.world = world;
        this.player = player;
        this.site = site.toImmutable();
        require(world.getMinecraftServer().isCallingFromMinecraftThread() && player.getServerWorld() == world,
                "expected the logged-in player on the integrated server thread");
        setup = world.getTotalWorldTime();
        published = CentrifugeRecipes.current();
        CentrifugeRecipes.Bound manual = CentrifugeRecipes.forManualInput(new ItemStack(Items.STICK));
        require(published.ids().contains(JEI_RECIPE) && published.ids().contains(CRANK_RECIPE) && manual != null,
                "private recipes did not load via /reload or the single-input crank recipe did not bind");
        require(CentrifugeRecipes.forManualInput(new ItemStack(Items.PAPER)) == null,
                "paper unexpectedly matched a native manual centrifuge recipe");
        CentrifugeDisplay display = display(published, JEI_RECIPE);
        require(display.inputs().size() == 2 && display.itemPools().size() == 2 && display.fluidPools().size() == 2,
                "reloaded JEI recipe lost its two input candidates or output pools");
        publishedJei = describe(display);
        publishedJei.addProperty("ingredient_options", display.inputs().size());
        publishedJei.addProperty("item_outputs", display.itemPools().size());
        publishedJei.addProperty("fluid_outputs", display.fluidPools().size());
        publishedJei.addProperty("chance_groups", display.itemPools().size() + display.fluidPools().size());
        publishedJei.addProperty("named_output", NAME);

        cranked = place(this.site, new ItemStack(Items.STICK));
        paper = place(this.site.east(2), new ItemStack(Items.PAPER, 2));
        before = snapshot(cranked);
        paperBefore = snapshot(paper);
        require(before.get("rotation").getAsInt() == 1 && before.get("usable").getAsBoolean()
                        && before.getAsJsonObject("input").get("count").getAsInt() == 1,
                "unexpected valid-stick initial state");
        require(paperBefore.get("rotation").getAsInt() == 1 && !paperBefore.get("usable").getAsBoolean()
                        && paperBefore.getAsJsonObject("input").get("count").getAsInt() == 2,
                "unexpected invalid-paper control initial state");
    }

    public void tick(int offset) {
        require(world.getTotalWorldTime() == setup + offset && offset == ++ticks,
                "non-consecutive world tick");
        require(CentrifugeRecipes.current() == published, "recipe snapshot changed");
        if (offset > STEPS) return;
        EnumHand hand = player.getHeldItemOffhand().isEmpty() ? EnumHand.OFF_HAND : EnumHand.MAIN_HAND;
        require(player.getHeldItem(hand).isEmpty(), "need an empty hand to crank");
        worldTicks.add(world.getTotalWorldTime());
        crankStages.add(activate(cranked, hand, offset, true));
        paperAttempts.add(activate(paper, hand, offset, false));
    }

    public JsonObject evidence() {
        require(ticks == OBSERVE_TICKS && crankStages.size() == STEPS && paperAttempts.size() == STEPS,
                "native lane did not observe all 400 ticks, eight valid cranks, and eight paper controls");
        require(world.getTotalWorldTime() == setup + OBSERVE_TICKS, "wrong native evidence tick");
        require(CentrifugeRecipes.current() == published, "recipe snapshot changed before evidence capture");

        JsonObject settled = snapshot(cranked);
        assertMachineOutput(settled);
        JsonObject paperSettled = snapshot(paper);
        assertPaperUnchanged(paperSettled);

        JsonObject row = new JsonObject();
        row.addProperty("schema", "r72-centrifuge-lane/v1");
        row.addProperty("recipe_id", CRANK_RECIPE.toString());
        row.addProperty("start_world_tick", setup);
        row.addProperty("end_world_tick", world.getTotalWorldTime());
        row.addProperty("ticks_observed", ticks);
        row.add("world_ticks", worldTicks);
        row.add("position", position(site));
        row.add("before", before);
        row.addProperty("turns", crankStages.size());
        row.add("crank_stages", crankStages);
        row.add("settled", settled);
        row.add("machine_after", machineSummary(settled));

        JsonObject paperControl = new JsonObject();
        paperControl.addProperty("turns", paperAttempts.size());
        paperControl.addProperty("input", 2);
        paperControl.addProperty("charcoal", 0);
        paperControl.addProperty("water_mb", 0);
        paperControl.addProperty("accepted", 0);
        paperControl.add("before", paperBefore);
        paperControl.add("attempts", paperAttempts);
        paperControl.add("settled", paperSettled);
        row.add("paper_control", paperControl);
        row.add("published_jei", publishedJei);
        return row;
    }

    private JsonObject activate(Machine machine, EnumHand hand, int step, boolean expected) {
        JsonObject beforeStep = snapshot(machine);
        BlockPos crank = machine.pos.up();
        IBlockState state = world.getBlockState(crank);
        require(state.getBlock() == CentrifugeContent.CRANK && world.getTileEntity(crank) instanceof TileCentrifugeCrank,
                "native crank was removed at step " + step + " for " + machine.name);
        boolean accepted = state.getBlock().onBlockActivated(world, crank, state, player, hand,
                EnumFacing.UP, .5F, .5F, .5F);
        require(accepted == expected, "wrong crank acceptance at step " + step + " for " + machine.name);
        JsonObject afterStep = snapshot(machine);
        if (expected) {
            int rotation = step % STEPS + 1;
            require(afterStep.get("rotation").getAsInt() == rotation,
                    "wrong valid crank rotation at step " + step);
        } else {
            require(afterStep.get("rotation").getAsInt() == 1 && !afterStep.get("usable").getAsBoolean()
                            && afterStep.getAsJsonObject("input").get("count").getAsInt() == 2,
                    "paper control changed state at step " + step);
        }
        JsonObject attempt = new JsonObject();
        attempt.addProperty("step", step);
        attempt.addProperty("world_tick", world.getTotalWorldTime());
        attempt.addProperty("accepted", accepted);
        attempt.add("before", beforeStep);
        attempt.add("after", afterStep);
        return attempt;
    }

    private Machine place(BlockPos pos, ItemStack input) {
        require(world.isBlockLoaded(pos) && world.isAirBlock(pos) && world.isAirBlock(pos.up()),
                "fixture site is not loaded air for " + pos);
        require(world.setBlockState(pos, CentrifugeContent.CENTRIFUGE.getDefaultState())
                        && world.setBlockState(pos.up(), CentrifugeContent.CRANK.getDefaultState()),
                "machine placement failed for " + pos);
        require(world.getTileEntity(pos) instanceof TileCentrifuge
                        && world.getTileEntity(pos.up()) instanceof TileCentrifugeCrank,
                "native machine or crank tile is missing at " + pos);
        Machine machine = new Machine(input.getItem().getRegistryName().toString(), pos.toImmutable(),
                (TileCentrifuge) world.getTileEntity(pos), new ContainerCentrifuge(player.inventory,
                (TileCentrifuge) world.getTileEntity(pos)));
        require(machine.container.getSlot(0).isItemValid(input), "native input slot refused " + machine.name);
        machine.container.getSlot(0).putStack(input.copy());
        return machine;
    }

    private JsonObject snapshot(Machine machine) {
        IBlockState state = world.getBlockState(machine.pos);
        require(state.getBlock() == CentrifugeContent.CENTRIFUGE
                        && world.getTileEntity(machine.pos) == machine.tile && !machine.tile.isInvalid()
                        && world.getBlockState(machine.pos.up()).getBlock() == CentrifugeContent.CRANK
                        && world.getTileEntity(machine.pos.up()) instanceof TileCentrifugeCrank,
                "lost native machine or crank for " + machine.name);
        JsonObject row = new JsonObject();
        row.addProperty("world_tick", world.getTotalWorldTime());
        row.addProperty("rotation", state.getValue(BlockCentrifuge.ROTATION));
        row.addProperty("usable", state.getValue(BlockCentrifuge.USABLE));
        row.add("input", item(machine.container.getSlot(0).getStack()));
        JsonArray items = new JsonArray();
        for (int i = 1; i < MACHINE_SLOTS; i++) items.add(item(machine.container.getSlot(i).getStack()));
        row.add("outputs", items);
        JsonArray tanks = new JsonArray();
        for (IFluidTankProperties tank : machine.tile.tanks().getTankProperties()) {
            FluidStack stack = tank.getContents();
            tanks.add(stack == null ? JsonNull.INSTANCE : fluid(stack));
        }
        row.add("tanks", tanks);
        return row;
    }

    private static JsonObject machineSummary(JsonObject settled) {
        JsonObject summary = new JsonObject();
        summary.addProperty("input", settled.getAsJsonObject("input").get("count").getAsInt());
        summary.addProperty("charcoal", settled.getAsJsonArray("outputs").get(0).getAsJsonObject().get("count").getAsInt());
        JsonObject water = settled.getAsJsonArray("tanks").get(0).isJsonNull()
                ? null : settled.getAsJsonArray("tanks").get(0).getAsJsonObject();
        summary.addProperty("water_mb", water == null ? 0 : water.get("amount_mb").getAsInt());
        return summary;
    }

    private static void assertMachineOutput(JsonObject settled) {
        JsonArray outputs = settled.getAsJsonArray("outputs");
        JsonArray tanks = settled.getAsJsonArray("tanks");
        require(settled.getAsJsonObject("input").get("count").getAsInt() == 0 && outputs.size() == MACHINE_SLOTS - 1
                        && outputs.get(0).getAsJsonObject().get("count").getAsInt() == 2
                        && "minecraft:coal".equals(outputs.get(0).getAsJsonObject().get("id").getAsString())
                        && outputs.get(0).getAsJsonObject().get("metadata").getAsInt() == 1
                        && NAME.equals(outputs.get(0).getAsJsonObject().get("custom_name").getAsString())
                        && tanks.size() == 6 && "water".equals(tanks.get(0).getAsJsonObject().get("id").getAsString())
                        && tanks.get(0).getAsJsonObject().get("amount_mb").getAsInt() == 250,
                "unexpected cranked output");
        for (int i = 1; i < outputs.size(); i++) require(outputs.get(i).getAsJsonObject().get("count").getAsInt() == 0,
                "unexpected extra item output in slot " + (i + 1));
        for (int i = 1; i < tanks.size(); i++) require(tanks.get(i).isJsonNull(), "unexpected extra fluid in tank " + i);
    }

    private void assertPaperUnchanged(JsonObject settled) {
        JsonArray outputs = settled.getAsJsonArray("outputs");
        JsonArray tanks = settled.getAsJsonArray("tanks");
        require(settled.getAsJsonObject("input").get("count").getAsInt() == 2
                        && "minecraft:paper".equals(settled.getAsJsonObject("input").get("id").getAsString())
                        && settled.get("rotation").getAsInt() == 1 && !settled.get("usable").getAsBoolean()
                        && outputs.size() == MACHINE_SLOTS - 1 && tanks.size() == 6,
                "paper negative control changed its input or machine state");
        for (JsonObject attempt : toObjects(paperAttempts)) {
            require(!attempt.get("accepted").getAsBoolean()
                            && attempt.getAsJsonObject("after").getAsJsonObject("input").get("count").getAsInt() == 2,
                    "paper negative control accepted an activation or consumed input");
        }
        for (int i = 0; i < outputs.size(); i++) require(outputs.get(i).getAsJsonObject().get("count").getAsInt() == 0,
                "paper negative control produced item output in slot " + (i + 1));
        for (int i = 0; i < tanks.size(); i++) require(tanks.get(i).isJsonNull(),
                "paper negative control produced fluid in tank " + i);
    }

    private static List<JsonObject> toObjects(JsonArray values) {
        java.util.ArrayList<JsonObject> rows = new java.util.ArrayList<>();
        for (int i = 0; i < values.size(); i++) rows.add(values.get(i).getAsJsonObject());
        return rows;
    }

    private static CentrifugeDisplay display(CentrifugeRecipes.Prepared recipes, ResourceLocation id) {
        CentrifugeDisplay found = null;
        for (CentrifugeDisplay row : recipes.displayRecipes()) {
            if (!id.equals(row.id())) continue;
            require(found == null, "duplicate published display recipe " + id);
            found = row;
        }
        require(found != null, "missing published display recipe " + id);
        return found;
    }

    private static JsonObject describe(CentrifugeDisplay display) {
        JsonObject row = new JsonObject();
        row.addProperty("id", display.id().toString());
        JsonArray inputs = new JsonArray();
        for (ItemStack stack : display.inputs()) inputs.add(item(stack));
        row.add("inputs", inputs);
        row.add("item_pools", itemPools(display.itemPools()));
        row.add("fluid_pools", fluidPools(display.fluidPools()));
        return row;
    }

    private static JsonArray itemPools(List<CentrifugeDisplay.Pool<ItemStack>> pools) {
        JsonArray rows = new JsonArray();
        for (CentrifugeDisplay.Pool<ItemStack> pool : pools) {
            JsonObject row = new JsonObject();
            row.addProperty("chance", pool.chance());
            row.add("weights", numbers(pool.weights()));
            JsonArray outputs = new JsonArray();
            for (ItemStack stack : pool.stacks()) outputs.add(item(stack));
            row.add("outputs", outputs);
            rows.add(row);
        }
        return rows;
    }

    private static JsonArray fluidPools(List<CentrifugeDisplay.Pool<FluidStack>> pools) {
        JsonArray rows = new JsonArray();
        for (CentrifugeDisplay.Pool<FluidStack> pool : pools) {
            JsonObject row = new JsonObject();
            row.addProperty("chance", pool.chance());
            row.add("weights", numbers(pool.weights()));
            JsonArray outputs = new JsonArray();
            for (FluidStack stack : pool.stacks()) outputs.add(fluid(stack));
            row.add("outputs", outputs);
            rows.add(row);
        }
        return rows;
    }

    private static JsonArray numbers(List<Double> values) {
        JsonArray result = new JsonArray();
        for (double value : values) result.add(value);
        return result;
    }

    private static JsonObject item(ItemStack stack) {
        JsonObject row = new JsonObject();
        row.addProperty("count", stack.getCount());
        if (!stack.isEmpty()) {
            row.addProperty("id", stack.getItem().getRegistryName().toString());
            row.addProperty("metadata", stack.getMetadata());
            row.addProperty("display_name", stack.getDisplayName());
            if (stack.hasDisplayName()) row.addProperty("custom_name", stack.getDisplayName());
        }
        return row;
    }

    private static JsonObject fluid(FluidStack stack) {
        JsonObject row = new JsonObject();
        row.addProperty("id", stack.getFluid().getName());
        row.addProperty("amount_mb", stack.amount);
        row.addProperty("localized_name", stack.getLocalizedName());
        return row;
    }

    private static JsonArray position(BlockPos pos) {
        JsonArray result = new JsonArray();
        result.add(pos.getX());
        result.add(pos.getY());
        result.add(pos.getZ());
        return result;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("R72 centrifuge: " + message);
    }

    private static final class Machine {
        final String name;
        final BlockPos pos;
        final TileCentrifuge tile;
        final ContainerCentrifuge container;

        Machine(String name, BlockPos pos, TileCentrifuge tile, ContainerCentrifuge container) {
            this.name = name;
            this.pos = pos;
            this.tile = tile;
            this.container = container;
        }
    }
}