package local.rb112.r71;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.MachineDisplays;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.command.CommandResultStats;
import net.minecraft.command.ICommandSender;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import net.minecraftforge.items.CapabilityItemHandler;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Compare a live vanilla /blockdata merge with untouched and newly loaded native tiles. */
public final class R71SolidificationLane {
    private static final ResourceLocation RECIPE = new ResourceLocation("rbr71", "solidification/live_blockdata");
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees", "honey_fluid_source");
    private static final ResourceLocation OUTPUT = new ResourceLocation("farmers_future_delight", "honey_block");
    private static final int INITIAL_MB = 375, BATCH_MB = 250, COUNT = 2, TIME = 3, END = 120;

    private final WorldServer world;
    private final long start;
    private final Fluid honey;
    private final BlockPos livePos, untouchedPos, freshPos;
    private final TileSolidificationChamber live, untouched;
    private TileSolidificationChamber fresh;
    private final JsonArray samples = new JsonArray();
    private JsonObject merge;
    private int lastOffset;

    public static void writeFixtures(Path pack) throws Exception {
        JsonObject input = new JsonObject(), result = new JsonObject(), definition = new JsonObject();
        input.addProperty("ingredient", HONEY.toString());
        input.addProperty("amount", BATCH_MB);
        result.addProperty("id", "minecraft:honey_block");
        result.addProperty("count", COUNT);
        definition.addProperty("type", "resourcefulbees:solidification");
        definition.add("fluid", input);
        definition.add("result", result);
        definition.addProperty("time", TIME);
        Path file = pack.resolve("data/rbr71/recipe/solidification/live_blockdata.json");
        Files.createDirectories(file.getParent());
        Files.write(file, definition.toString().getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    public R71SolidificationLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        this.world = world;
        start = world.getTotalWorldTime();
        honey = HoneyContent.fromUpstream(HONEY);
        require(honey != null, "Missing ordinary honey");
        MachineDisplays.Solidification row = SolidificationRecipes.current().displays().stream()
                .filter(recipe -> RECIPE.equals(recipe.id)).findFirst()
                .orElseThrow(() -> new IllegalStateException("R71 solidification recipe was not published by /reload"));
        require(row.fluids.size() == 1 && row.fluids.contains(honey) && row.amount == BATCH_MB
                && isResult(row.result(), COUNT), "Wrong live-blockdata recipe");

        livePos = site.add(-2, 0, 0);
        untouchedPos = site.toImmutable();
        freshPos = site.add(2, 0, 0);
        for (BlockPos pos : new BlockPos[] {livePos, untouchedPos, freshPos}) {
            require(world.isBlockLoaded(pos) && world.isAirBlock(pos), "Not loaded air at " + pos);
        }
        live = place(livePos);
        untouched = place(untouchedPos);
        for (TileSolidificationChamber tile : new TileSolidificationChamber[] {live, untouched}) {
            require(handler(tile, EnumFacing.UP).fill(new FluidStack(honey, INITIAL_MB), true) == INITIAL_MB,
                    "Could not fill " + tile.getPos());
        }
        sample(0);
    }

    public void tick(int offset) throws Exception {
        require(offset == lastOffset + 1 && offset <= END, "Unexpected offset " + offset);
        require(world.getTotalWorldTime() == start + offset, "Offset is not a consecutive world tick: " + offset);
        if (offset == TIME) mergeAndLoadFresh();
        sample(offset);
        lastOffset = offset;
    }

    private void mergeAndLoadFresh() {
        NBTTagCompound saved = live.writeToNBT(new NBTTagCompound());
        MinecraftServer server = world.getMinecraftServer();
        int[] affectedBlocks = {0};
        ICommandSender sender = new ICommandSender() {
            @Override public String getName() { return "R71Solidification"; }
            @Override public boolean canUseCommand(int level, String command) { return level <= 2 && "blockdata".equals(command); }
            @Override public WorldServer getEntityWorld() { return world; }
            @Override public MinecraftServer getServer() { return server; }
            @Override public void setCommandStat(CommandResultStats.Type type, int amount) {
                if (type == CommandResultStats.Type.AFFECTED_BLOCKS) affectedBlocks[0] = amount;
            }
        };
        String command = "blockdata " + livePos.getX() + " " + livePos.getY() + " " + livePos.getZ() + " {r71_witness:1b}";
        int successful = server.getCommandManager().executeCommand(sender, command);
        require(successful == 1 && affectedBlocks[0] == 1, "Vanilla /blockdata did not merge");
        require(world.getTileEntity(livePos) == live && saved.equals(live.writeToNBT(new NBTTagCompound())),
                "The live merge replaced the tile or changed its persisted data");

        fresh = place(freshPos);
        saved.setInteger("x", freshPos.getX());
        saved.setInteger("y", freshPos.getY());
        saved.setInteger("z", freshPos.getZ());
        fresh.readFromNBT(saved);
        fresh.markDirty();
        require(saved.equals(fresh.writeToNBT(new NBTTagCompound())), "Fresh tile did not restore the saved state");

        merge = new JsonObject();
        merge.addProperty("offset", TIME);
        merge.addProperty("command", "/" + command);
        merge.addProperty("command_success_count", successful);
        merge.addProperty("affected_blocks", affectedBlocks[0]);
        merge.addProperty("same_tile", true);
        merge.addProperty("saved_nbt_unchanged", true);
        merge.addProperty("fresh_nbt_equal_at_its_position", true);
    }

    private TileSolidificationChamber place(BlockPos pos) {
        require(world.isBlockLoaded(pos) && world.isAirBlock(pos)
                && world.setBlockState(pos, SolidificationContent.CHAMBER.getDefaultState(), 2), "Could not place chamber at " + pos);
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileSolidificationChamber && !tile.isInvalid(), "Missing native tile at " + pos);
        return (TileSolidificationChamber) tile;
    }

    private void sample(int offset) {
        JsonObject point = new JsonObject();
        point.addProperty("offset", offset);
        point.addProperty("world_tick", world.getTotalWorldTime());
        point.add("live", observe(livePos, live, offset >= TIME + 1));
        point.add("untouched", observe(untouchedPos, untouched, offset >= TIME + 1));
        point.add("fresh", fresh == null ? JsonNull.INSTANCE : observe(freshPos, fresh, offset >= 2 * TIME + 1));
        if (offset <= 2 * TIME + 1 || offset == END) samples.add(point);
    }

    private JsonObject observe(BlockPos pos, TileSolidificationChamber tile, boolean finished) {
        require(world.isBlockLoaded(pos) && world.getBlockState(pos).getBlock() == SolidificationContent.CHAMBER
                && world.getTileEntity(pos) == tile && !tile.isInvalid(), "Chamber at " + pos + " changed");
        IFluidHandler fluidHandler = handler(tile, EnumFacing.NORTH);
        FluidStack probe = fluidHandler.drain(1, false);
        IFluidTankProperties[] tanks = fluidHandler.getTankProperties();
        require(tanks.length == 1 && tanks[0].getCapacity() == 64000, "Unexpected fluid tank at " + pos);
        FluidStack contents = tanks[0].getContents();
        int mb = finished ? INITIAL_MB - BATCH_MB : INITIAL_MB;
        require(probe != null && probe.getFluid() == honey && probe.amount == 1, "Cannot simulate extracting honey at " + pos);
        require(contents != null && contents.getFluid() == honey && contents.amount == mb,
                "Expected " + mb + " mB at " + pos + ", found " + (contents == null ? 0 : contents.amount));
        require(!tile.hasCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.DOWN)
                && tile.getCapability(CapabilityItemHandler.ITEM_HANDLER_CAPABILITY, EnumFacing.DOWN) == null,
                "Chamber exposed an item capability at " + pos);
        ItemStack stack = tile.output().getStackInSlot(0);
        require(isResult(stack, finished ? COUNT : 0), "Unexpected chamber output at " + pos + ": " + stack);
        JsonObject row = new JsonObject();
        row.addProperty("mb", contents.amount);
        row.addProperty("count", stack.getCount());
        row.addProperty("item", stack.isEmpty() ? "" : stack.getItem().getRegistryName().toString());
        return row;
    }

    private static IFluidHandler handler(TileSolidificationChamber tile, EnumFacing side) {
        IFluidHandler handler = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side);
        require(handler != null && tile.hasCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side),
                "Missing fluid capability " + side + " at " + tile.getPos());
        return handler;
    }

    private static boolean isResult(ItemStack stack, int count) {
        return count == 0 ? stack.isEmpty() : !stack.isEmpty() && stack.getCount() == count && stack.getMetadata() == 0
                && OUTPUT.equals(stack.getItem().getRegistryName());
    }

    public JsonObject evidence() throws Exception {
        require(lastOffset == END && merge != null && fresh != null, "Incomplete R71 solidification witness");
        JsonObject positions = new JsonObject(), capabilities = new JsonObject(), result = new JsonObject();
        positions.add("live", position(livePos));
        positions.add("untouched", position(untouchedPos));
        positions.add("fresh", position(freshPos));
        capabilities.addProperty("fill_face", "up");
        capabilities.addProperty("simulate_drain_face", "north");
        capabilities.addProperty("item_handler_down", false);
        result.addProperty("recipe", RECIPE.toString());
        result.addProperty("fluid", honey.getName());
        result.addProperty("batch_mb", BATCH_MB);
        result.addProperty("time", TIME);
        result.addProperty("start_world_tick", start);
        result.add("positions", positions);
        result.add("capabilities", capabilities);
        result.add("merge", merge);
        result.add("samples", samples);
        return result;
    }

    private static JsonArray position(BlockPos pos) {
        JsonArray result = new JsonArray();
        result.add(pos.getX());
        result.add(pos.getY());
        result.add(pos.getZ());
        return result;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
