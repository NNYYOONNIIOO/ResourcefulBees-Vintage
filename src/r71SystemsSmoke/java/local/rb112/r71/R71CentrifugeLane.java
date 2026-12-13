package local.rb112.r71;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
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
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fluids.capability.IFluidTankProperties;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Collections;
import java.util.List;

/** Checks the published R71 output on native hand-crank machines in the coordinator's world. */
public final class R71CentrifugeLane {
    private static final ResourceLocation FIXTURE = new ResourceLocation("r71", "centrifuge/named_charcoal");
    private static final ResourceLocation STYLED_PROBE = new ResourceLocation("r71", "centrifuge/styled_name_probe");
    private static final String COMPONENT = "minecraft:custom_name";
    private static final String NAME = "Kiln Charcoal";
    private static final int CRANK_STEPS = 8;
    private static final int OBSERVE_THROUGH = 120;
    private static final int MACHINE_SLOTS = 13;

    private final WorldServer world;
    private final EntityPlayerMP player;
    private final CentrifugeRecipes.Prepared published;
    private final Trial stick, paper;
    private final long setupTick;
    private final long[] attemptTicks = new long[CRANK_STEPS];
    private int ticksObserved;

    public static void writeFixtures(Path pack) throws Exception {
        require(!CentrifugeRecipes.current().ids().contains(FIXTURE), "fixture already published before reload");
        Path file = pack.resolve(path(FIXTURE));
        Files.createDirectories(file.getParent());
        Files.write(file, (recipe("\"" + NAME + "\"") + "\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private static String path(ResourceLocation id) {
        return "data/" + id.getResourceDomain() + "/recipe/" + id.getResourcePath() + ".json";
    }

    private static String recipe(String nameJson) {
        return "{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"minecraft:stick\",\"rotations\":1,"
                + "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":\"minecraft:charcoal\",\"count\":2,"
                + "\"components\":{\"" + COMPONENT + "\":" + nameJson + "}}}]}]}";
    }

    public R71CentrifugeLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        this.world = world;
        this.player = player;
        checkOwner();
        setupTick = world.getTotalWorldTime();
        published = CentrifugeRecipes.current();
        declaration();
        checkStyledNameRejected();

        BlockPos base = site.toImmutable();
        BlockPos rejection = base.east(2);
        for (BlockPos pos : new BlockPos[] {base, rejection}) {
            require(pos.getY() >= 0 && pos.getY() + 1 < world.getActualHeight(), "machine outside build height: " + pos);
            require(world.isBlockLoaded(pos) && world.isAirBlock(pos) && world.isAirBlock(pos.up()),
                    "expected loaded air for machine and crank at " + pos);
        }
        stick = new Trial("stick", base, new ItemStack(Items.STICK), namedCharcoal());
        paper = new Trial("paper_rejected", rejection, new ItemStack(Items.PAPER), ItemStack.EMPTY);
    }

    public void tick(int offset) throws Exception {
        checkOwner();
        long now = world.getTotalWorldTime();
        require(offset == ticksObserved + 1 && offset <= OBSERVE_THROUGH && now == setupTick + offset,
                "expected consecutive world END ticks, got offset " + offset + " at world tick " + now);
        require(CentrifugeRecipes.current() == published, "centrifuge snapshot changed during the lane");
        if (offset <= CRANK_STEPS) {
            EnumHand hand = player.getHeldItem(EnumHand.OFF_HAND).isEmpty() ? EnumHand.OFF_HAND : EnumHand.MAIN_HAND;
            require(player.getHeldItem(hand).isEmpty(), "the coordinator player needs an empty hand for the crank");
            stick.activate(hand, offset);
            paper.activate(hand, offset);
            attemptTicks[offset - 1] = now;
        } else {
            stick.check(CRANK_STEPS);
            paper.check(CRANK_STEPS);
        }
        ticksObserved = offset;
    }

    public JsonObject evidence() throws Exception {
        checkOwner();
        require(ticksObserved == OBSERVE_THROUGH, "expected all 120 post-setup world ticks, saw " + ticksObserved);
        JsonObject result = new JsonObject();
        result.addProperty("schema", "r71-centrifuge-lane/v1");
        result.addProperty("setup_world_tick", setupTick);
        result.addProperty("evidence_world_tick", world.getTotalWorldTime());
        result.addProperty("ticks_observed", ticksObserved);
        JsonArray ticks = new JsonArray();
        for (long tick : attemptTicks) ticks.add(tick);
        result.add("attempt_world_ticks", ticks);
        result.add("recipe_declaration", declaration());
        JsonObject cases = new JsonObject();
        cases.add(stick.name, stick.receipt());
        cases.add(paper.name, paper.receipt());
        result.add("cases", cases);
        JsonObject rejection = new JsonObject();
        rejection.addProperty("mode", "prepare_only");
        rejection.addProperty("component", COMPONENT);
        rejection.addProperty("form", "styled_object");
        rejection.addProperty("rejected", true); // Construction has to witness the intended decode failure.
        rejection.addProperty("published", published.ids().contains(STYLED_PROBE));
        result.add("unsupported_component", rejection);
        result.addProperty("status", "PASS");
        return result;
    }

    private void checkOwner() {
        MinecraftServer server = world.getMinecraftServer();
        require(server != null && server.isCallingFromMinecraftThread() && !world.isRemote
                && player.getServerWorld() == world && server.getPlayerList().getPlayerByUUID(player.getUniqueID()) == player,
                "expected the world and its logged-in player on the server thread");
    }

    private JsonObject declaration() {
        require(CentrifugeRecipes.current() == published && published.ids().contains(FIXTURE), "missing live fixture after reload");
        require(!published.ids().contains(STYLED_PROBE), "unexpected live styled-name probe");
        ItemStack input = new ItemStack(Items.STICK);
        require(CentrifugeRecipes.forManualInput(input) != null && CentrifugeRecipes.forManualInput(new ItemStack(Items.PAPER)) == null,
                "expected a published manual match for stick only");
        CentrifugeDisplay display = null;
        for (CentrifugeDisplay row : published.displayRecipes()) {
            if (!row.id().equals(FIXTURE)) continue;
            require(display == null, "duplicate fixture display row");
            display = row;
        }
        require(display != null, "missing fixture display row");
        List<ItemStack> inputs = display.inputs();
        require(inputs.size() == 1 && ItemStack.areItemStacksEqual(input, inputs.get(0)), "wrong display ingredient");
        require(display.itemPools().size() == 1 && display.fluidPools().isEmpty(), "wrong display pools");
        CentrifugeDisplay.Pool<ItemStack> pool = display.itemPools().get(0);
        List<ItemStack> outputs = pool.stacks();
        require(outputs.size() == 1 && ItemStack.areItemStacksEqual(namedCharcoal(), outputs.get(0)), "wrong display output or NBT");
        require(pool.chance() == 1 && pool.weights().size() == 1 && pool.weights().get(0) == 1, "wrong default pool odds");

        JsonObject result = new JsonObject();
        result.addProperty("id", display.id().toString());
        result.addProperty("server_bound", published.ids().contains(FIXTURE));
        result.addProperty("server_display_row", true);
        JsonArray shownInputs = new JsonArray();
        shownInputs.add(stack(inputs.get(0)));
        result.add("display_inputs", shownInputs);
        result.addProperty("item_pool_chance", pool.chance());
        result.addProperty("item_output_weight", pool.weights().get(0));
        result.add("display_output", stack(outputs.get(0)));
        return result;
    }

    private void checkStyledNameRejected() throws IOException {
        JsonObject bad = new JsonParser().parse(recipe("{\"text\":\"" + NAME + "\",\"color\":\"gold\"}")).getAsJsonObject();
        try {
            // Keep invalid data out of the pack: probing prepare does not alter the live publication.
            CentrifugeRecipes.prepare(Collections.singletonMap(STYLED_PROBE, bad));
        } catch (IOException rejected) {
            String message = rejected.getMessage();
            require(message != null && message.contains(path(STYLED_PROBE))
                    && message.contains("literal JSON string") && message.contains(COMPONENT),
                    "styled name did not fail at the output codec: " + rejected);
            require(CentrifugeRecipes.current() == published, "rejected prepare changed live recipes");
            return;
        }
        throw new IllegalStateException("r71 centrifuge: styled output name unexpectedly prepared");
    }

    private static ItemStack namedCharcoal() {
        return new ItemStack(Items.COAL, 2, 1).setStackDisplayName(NAME);
    }

    private static JsonObject stack(ItemStack stack) {
        JsonObject result = new JsonObject();
        result.addProperty("count", stack.getCount());
        if (!stack.isEmpty()) {
            result.addProperty("id", stack.getItem().getRegistryName().toString());
            result.addProperty("metadata", stack.getMetadata());
            NBTTagCompound display = stack.getSubCompound("display");
            if (display != null && display.hasKey("Name", Constants.NBT.TAG_STRING)) {
                result.addProperty("display_name", display.getString("Name"));
            }
        }
        return result;
    }

    private final class Trial {
        final String name;
        final BlockPos pos;
        final TileCentrifuge tile;
        final ContainerCentrifuge slots;
        final ItemStack input, expectedOutput, inputBefore;
        final int[] crankPositions = new int[CRANK_STEPS];
        int attempted, accepted;

        Trial(String name, BlockPos pos, ItemStack input, ItemStack expectedOutput) {
            this.name = name;
            this.pos = pos;
            this.input = input;
            this.expectedOutput = expectedOutput;
            require(world.setBlockState(pos, CentrifugeContent.CENTRIFUGE.getDefaultState())
                    && world.setBlockState(pos.up(), CentrifugeContent.CRANK.getDefaultState()), name + ": failed to place machine and crank");
            require(world.getTileEntity(pos) instanceof TileCentrifuge && world.getTileEntity(pos.up()) instanceof TileCentrifugeCrank,
                    name + ": missing native tiles");
            tile = (TileCentrifuge) world.getTileEntity(pos);
            slots = new ContainerCentrifuge(player.inventory, tile); // Never opened; touch machine slots only.
            Slot slot = slots.getSlot(0);
            require(slot.getStack().isEmpty() && slot.isItemValid(input), name + ": native input slot not ready");
            slot.putStack(input.copy());
            inputBefore = slot.getStack().copy();
            check(0);
        }

        void activate(EnumHand hand, int step) {
            check(step - 1);
            BlockPos crank = pos.up();
            IBlockState state = world.getBlockState(crank);
            boolean used = state.getBlock().onBlockActivated(world, crank, state, player, hand, EnumFacing.UP, .5f, .5f, .5f);
            boolean matches = !expectedOutput.isEmpty();
            require(used == matches, name + ": wrong crank acceptance at step " + step);
            attempted++;
            if (used) accepted++;
            crankPositions[step - 1] = check(step);
        }

        int check(int step) {
            String where = name + " at step " + step;
            require(world.isBlockLoaded(pos), where + ": rack unloaded");
            IBlockState state = world.getBlockState(pos);
            require(state.getBlock() == CentrifugeContent.CENTRIFUGE && world.getTileEntity(pos) == tile && !tile.isInvalid()
                    && world.getBlockState(pos.up()).getBlock() == CentrifugeContent.CRANK
                    && world.getTileEntity(pos.up()) instanceof TileCentrifugeCrank, where + ": lost native machine or crank");
            boolean matches = !expectedOutput.isEmpty();
            boolean finished = matches && step == CRANK_STEPS;
            int rotation = state.getValue(BlockCentrifuge.ROTATION);
            require(rotation == (matches ? 1 + step % CRANK_STEPS : 1), where + ": wrong crank position " + rotation);
            if (!finished) require(state.getValue(BlockCentrifuge.USABLE) == matches, where + ": wrong usable flag");
            require(ItemStack.areItemStacksEqual(finished ? ItemStack.EMPTY : input, slots.getSlot(0).getStack()),
                    where + ": wrong input remaining");
            for (int i = 1; i < MACHINE_SLOTS; i++) {
                ItemStack expected = finished && i == 1 ? expectedOutput : ItemStack.EMPTY;
                require(ItemStack.areItemStacksEqual(expected, slots.getSlot(i).getStack()), where + ": wrong output or NBT in slot " + i);
            }
            IFluidTankProperties[] tanks = tile.tanks().getTankProperties();
            require(tanks.length == ContainerCentrifuge.TANK_COUNT, where + ": wrong tank count");
            for (IFluidTankProperties tank : tanks) require(tank.getContents() == null, where + ": unexpected fluid");
            return rotation;
        }

        JsonObject receipt() {
            check(CRANK_STEPS);
            require(attempted == CRANK_STEPS && accepted == (expectedOutput.isEmpty() ? 0 : CRANK_STEPS), name + ": incomplete activations");
            JsonObject result = new JsonObject();
            JsonArray coords = new JsonArray();
            coords.add(pos.getX());
            coords.add(pos.getY());
            coords.add(pos.getZ());
            result.add("base_pos", coords);
            result.addProperty("activations_attempted", attempted);
            result.addProperty("activations_accepted", accepted);
            JsonArray positions = new JsonArray();
            for (int rotation : crankPositions) positions.add(rotation);
            result.add("crank_positions_after_steps", positions);
            ItemStack remaining = slots.getSlot(0).getStack();
            result.addProperty("input_consumed", inputBefore.getCount() - remaining.getCount());
            result.add("input_before", stack(inputBefore));
            result.add("input_after", stack(remaining));
            result.add("output", stack(slots.getSlot(1).getStack()));
            return result;
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("r71 centrifuge: " + message);
    }
}
