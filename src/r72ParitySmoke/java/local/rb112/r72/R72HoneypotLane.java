package local.rb112.r72;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyPot;
import com.teamresourceful.resourcefulbees.honey.ContainerHoneyPot;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.network.PortGui;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import xy177.farmersfuturedelight.common.registry.FFDItems;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;


/** Native Forge lane for tag driven Honey Pot intake and its player facing boundaries. */
public final class R72HoneypotLane {
    private static final String TAG_POLICY = "c:honey";
    private static final int SIDE_SAMPLE_MB = 250;
    private final WorldServer world;
    private final BlockPos pos;
    private final BlockHoneyPot block = HoneyPotContent.POT;
    private final HoneyPotFakePlayer actor;
    private final Fluid honey;
    private final Item honeyBucket;
    private final Item honeyBottle;
    private final JsonObject proof = new JsonObject();
    private TileHoneyPot pot;
    private int lastOffset;
    private int proofOffset;
    private boolean complete;

    public static void writeFixtures(Path pack) throws Exception {
        Path file = pack.resolve("data/c/tags/fluid/honey.json");
        require(Files.notExists(file), "The R72 honey tag fixture already exists");
        Files.createDirectories(file.getParent());
        Files.write(file, ("{\"values\":[\"minecraft:water\"]}\n").getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    public R72HoneypotLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        require(world != null && !world.isRemote && world.isCallingFromMinecraftThread()
                && player != null && player.world == world, "Expected the coordinator's live server world and player");
        this.world = world;
        pos = site.toImmutable();
        require(world.isBlockLoaded(pos) && world.isBlockLoaded(pos.down()) && world.isBlockLoaded(pos.up())
                && world.getBlockState(pos.down()).getBlock() == Blocks.STONE && world.isAirBlock(pos) && world.isAirBlock(pos.up()),
                "Honey Pot site must be clear over the supplied stone floor: " + pos);
        require(HoneyContent.variants() != null && !HoneyContent.variants().isEmpty(), "Honey registry is empty");
        honey = HoneyContent.variants().get(0).fluid();
        honeyBucket = HoneyContent.variants().get(0).bucket();
        honeyBottle = FFDItems.effectiveStack(FFDItems.HONEY_BOTTLE).getItem();
        require(honey != null && honeyBucket != null && honeyBottle != Items.AIR, "Stock honey containers are missing");
        require(HoneyContent.fromUpstream(new ResourceLocation("resourcefulbees", "honey_fluid_source")) == honey,
                "Stock honey fluid did not resolve to the registered pot fluid");
        require(com.teamresourceful.resourcefulbees.data.MachineRecipeRuntime.serverHoneyIntake().contains(FluidRegistry.WATER.getName()),
                "The reloaded c:honey fixture did not publish minecraft:water");
        actor = new HoneyPotFakePlayer(world, new GameProfile(new UUID(0L, 72001L), "[R72HoneyPot]"));
        actor.capabilities.isCreativeMode = false;
        actor.setPosition(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 2.5D);
        require(world.setBlockState(pos, block.getDefaultState(), 3), "Could not place the native Honey Pot");
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileHoneyPot, "Placed block has no TileHoneyPot");
        pot = (TileHoneyPot) tile;
        require(pot.tank().getCapacity() == TileHoneyPot.CAPACITY && pot.tank().getFluidAmount() == 0,
                "New Honey Pot has the wrong capacity or contents");
        proof.addProperty("schema", "r72-honeypot-lane/v1");
        proof.addProperty("policy_tag", TAG_POLICY);
        proof.addProperty("capacity_mb", TileHoneyPot.CAPACITY);
        proof.addProperty("external_fluid", "minecraft:water");
        proof.addProperty("external_fluid_name", FluidRegistry.WATER.getName());
        proof.addProperty("actor", "isolated_fake_player");
        proof.addProperty("start_world_tick", world.getTotalWorldTime());
        proof.addProperty("placed_block", block.getRegistryName().toString());
        proof.addProperty("stock_honey_bucket", honeyBucket.getRegistryName().toString());
        proof.addProperty("stock_honey_bottle", honeyBottle.getRegistryName().toString());
    }

    public void tick(int offset) throws Exception {
        require(offset == lastOffset + 1 && offset <= 400, "Expected consecutive native offsets through tick 400, got " + offset);
        lastOffset = offset;
        if (complete) return;
        switch (offset) {
            case 1:
                sidedTagPolicy();
                break;
            case 2:
                worldContainersAndBottleStacks();
                break;
            case 3:
                lidMenuComparatorAndState();
                break;
            case 4:
                saveDropAndPlacement();
                proofOffset = offset;
                proof.addProperty("proof_offset", proofOffset);
                proof.addProperty("proof_world_tick", world.getTotalWorldTime());
                complete = true;
                break;
            default:
                require(false, "Honey Pot lane did not reach its evidence capture stage");
        }
    }

    public JsonObject evidence() {
        require(complete && proofOffset > 0, "Honey Pot lane has no completed native evidence");
        return proof;
    }

    private void sidedTagPolicy() {
        JsonArray positiveSides = new JsonArray();
        JsonArray negativeSides = new JsonArray();
        FluidStack tagged = new FluidStack(FluidRegistry.WATER, SIDE_SAMPLE_MB);
        FluidStack rejected = new FluidStack(FluidRegistry.LAVA, SIDE_SAMPLE_MB);
        int before = pot.tank().getFluidAmount();
        require(before == 0, "The untagged-fluid negative case needs an empty Honey Pot");

        // Probe every sided capability while the tank is empty, so a single-fluid mismatch cannot
        // masquerade as rejection by the reloadable c:honey policy.
        for (EnumFacing side : EnumFacing.values()) {
            IFluidHandler handler = handler(side);
            require(handler != null, "Missing fluid capability on " + side);
            int simulated = handler.fill(rejected, false);
            int accepted = handler.fill(rejected, true);
            int after = pot.tank().getFluidAmount();
            require(simulated == 0 && accepted == 0 && after == before,
                    "Untagged lava was accepted by " + side + ": " + simulated + "/" + accepted + ", tank=" + after);
            JsonObject minus = new JsonObject();
            minus.addProperty("side", side.getName());
            minus.addProperty("lava_simulated_mb", simulated);
            minus.addProperty("lava_accepted_mb", accepted);
            minus.addProperty("tank_before_mb", before);
            minus.addProperty("tank_after_mb", after);
            negativeSides.add(minus);
        }
        IFluidHandler unsided = handler(null);
        require(unsided != null, "Missing unsided fluid capability");
        int unsidedLavaSimulation = unsided.fill(rejected, false);
        int unsidedLavaAccepted = unsided.fill(rejected, true);
        int afterUnsidedLava = pot.tank().getFluidAmount();
        require(unsidedLavaSimulation == 0 && unsidedLavaAccepted == 0 && afterUnsidedLava == before,
                "Untagged lava was accepted by the unsided capability");
        JsonObject unsidedNegative = new JsonObject();
        unsidedNegative.addProperty("side", "unsided");
        unsidedNegative.addProperty("lava_simulated_mb", unsidedLavaSimulation);
        unsidedNegative.addProperty("lava_accepted_mb", unsidedLavaAccepted);
        unsidedNegative.addProperty("tank_before_mb", before);
        unsidedNegative.addProperty("tank_after_mb", afterUnsidedLava);
        negativeSides.add(unsidedNegative);

        int expected = before;
        for (EnumFacing side : EnumFacing.values()) {
            IFluidHandler handler = handler(side);
            int tankBefore = pot.tank().getFluidAmount();
            int simulated = handler.fill(tagged, false);
            int accepted = handler.fill(tagged, true);
            int tankAfter = pot.tank().getFluidAmount();
            require(simulated == SIDE_SAMPLE_MB && accepted == SIDE_SAMPLE_MB && tankAfter == tankBefore + accepted,
                    "Wrong tagged-fluid intake on " + side + ": " + simulated + "/" + accepted + ", tank=" + tankBefore + "->" + tankAfter);
            JsonObject plus = new JsonObject();
            plus.addProperty("side", side.getName());
            plus.addProperty("water_simulated_mb", simulated);
            plus.addProperty("water_accepted_mb", accepted);
            plus.addProperty("tank_before_mb", tankBefore);
            plus.addProperty("tank_after_mb", tankAfter);
            positiveSides.add(plus);
            expected += accepted;
        }
        int unsidedTankBefore = pot.tank().getFluidAmount();
        int unsidedWaterSimulation = unsided.fill(tagged, false);
        int unsidedWaterAccepted = unsided.fill(tagged, true);
        int unsidedTankAfter = pot.tank().getFluidAmount();
        require(unsidedWaterSimulation == SIDE_SAMPLE_MB && unsidedWaterAccepted == SIDE_SAMPLE_MB
                && unsidedTankAfter == unsidedTankBefore + unsidedWaterAccepted,
                "Wrong unsided tagged-fluid intake: " + unsidedWaterSimulation + "/" + unsidedWaterAccepted);
        JsonObject unsidedPositive = new JsonObject();
        unsidedPositive.addProperty("side", "unsided");
        unsidedPositive.addProperty("water_simulated_mb", unsidedWaterSimulation);
        unsidedPositive.addProperty("water_accepted_mb", unsidedWaterAccepted);
        unsidedPositive.addProperty("tank_before_mb", unsidedTankBefore);
        unsidedPositive.addProperty("tank_after_mb", unsidedTankAfter);
        positiveSides.add(unsidedPositive);
        expected += unsidedWaterAccepted;

        require(pot.tank().getFluidAmount() == expected && expected == (EnumFacing.values().length + 1) * SIDE_SAMPLE_MB
                && pot.tank().getFluid().getFluid() == FluidRegistry.WATER,
                "Tagged fluid did not accumulate through all sides: " + pot.tank().getFluidAmount());
        FluidStack drained = unsided.drain(expected, true);
        require(drained != null && drained.getFluid() == FluidRegistry.WATER && drained.amount == expected
                && pot.tank().getFluidAmount() == before, "Could not clear the per-side water fixture");

        NBTTagList synced = pot.getUpdateTag().getTagList("machineHoneyIntake", Constants.NBT.TAG_STRING);
        boolean clientPolicy = contains(synced, FluidRegistry.WATER.getName());
        require(clientPolicy && !contains(synced, FluidRegistry.LAVA.getName()),
                "The block update tag does not carry the reloaded positive/negative fluid policy");
        JsonObject row = new JsonObject();
        row.addProperty("fluid", "minecraft:water");
        row.addProperty("tag_member", true);
        row.addProperty("simulated_mb_per_side", SIDE_SAMPLE_MB);
        row.addProperty("committed_mb_per_side", SIDE_SAMPLE_MB);
        row.addProperty("tank_before_mb", before);
        row.addProperty("total_committed_mb", expected);
        row.addProperty("tank_after_drain_mb", pot.tank().getFluidAmount());
        row.add("sides", positiveSides);
        proof.add("tagged_positive", row);
        JsonObject no = new JsonObject();
        no.addProperty("fluid", "minecraft:lava");
        no.addProperty("tag_member", false);
        no.addProperty("tank_before_mb", before);
        no.addProperty("tank_after_mb", pot.tank().getFluidAmount());
        no.add("sides", negativeSides);
        proof.add("untagged_negative", no);
        proof.addProperty("update_tag_sync_contains_water", clientPolicy);
        proof.addProperty("update_tag_sync_excludes_lava", !contains(synced, FluidRegistry.LAVA.getName()));
    }

    private void worldContainersAndBottleStacks() {
        setHand(new ItemStack(Items.WATER_BUCKET));
        require(click() && held().getItem() == Items.BUCKET && amount() == 1000
                && fluid() == FluidRegistry.WATER, "Tagged water bucket did not fill the pot and return an empty bucket");
        setHand(new ItemStack(Items.BUCKET));
        int waterBeforeDrain = amount();
        boolean waterBucketDrained = click();
        int waterAfterDrain = amount();
        int waterDrained = waterBeforeDrain - waterAfterDrain;
        require(waterBucketDrained && held().getItem() == Items.WATER_BUCKET && waterAfterDrain == 0
                && waterDrained == 1000, "Tagged water could not be returned to its matching bucket");

        setHand(new ItemStack(honeyBucket));
        boolean honeyBucketFilled = click();
        require(honeyBucketFilled && held().getItem() == Items.BUCKET && amount() == 1000 && fluid() == honey,
                "Registered honey bucket did not fill the pot");
        setHand(new ItemStack(Items.GLASS_BOTTLE, 3));
        for (int used = 1; used <= 3; used++) {
            require(click() && amount() == 1000 - used * 250 && fluid() == honey,
                    "Stacked glass bottle extraction failed at bottle " + used);
        }
        int filledAfter = count(honeyBottle);
        require(filledAfter == 3 && held().getItem() == honeyBottle && held().getCount() == 1 && amount() == 250,
                "Three glass bottles did not become exactly three stock honey bottles: " + filledAfter);
        setHand(new ItemStack(honeyBottle, 3));
        for (int used = 1; used <= 3; used++) {
            require(click() && amount() == 250 + used * 250 && fluid() == honey,
                    "Stacked stock honey bottle insertion failed at bottle " + used);
        }
        int emptyAfter = count(Items.GLASS_BOTTLE);
        require(emptyAfter == 3 && held().getItem() == Items.GLASS_BOTTLE && held().getCount() == 1
                && amount() == 1000, "Three stock honey bottles did not return three empty bottles: " + emptyAfter);
        JsonObject row = new JsonObject();
        row.addProperty("water_bucket_input_item", Items.WATER_BUCKET.getRegistryName().toString());
        row.addProperty("water_bucket_fill_item", Items.BUCKET.getRegistryName().toString());
        row.addProperty("water_bucket_fill_amount_mb", 1000);
        row.addProperty("water_bucket_drain_item", Items.WATER_BUCKET.getRegistryName().toString());
        row.addProperty("water_bucket_drained_mb", waterDrained);
        row.addProperty("water_bucket_remaining_mb", waterAfterDrain);
        row.addProperty("honey_bucket_input_item", honeyBucket.getRegistryName().toString());
        row.addProperty("honey_bucket_fill_item", Items.BUCKET.getRegistryName().toString());
        row.addProperty("honey_bucket_fill_amount_mb", 1000);
        row.addProperty("bottle_input_item", Items.GLASS_BOTTLE.getRegistryName().toString());
        row.addProperty("bottle_input_count", 3);
        row.addProperty("bottle_filled_item", honeyBottle.getRegistryName().toString());
        row.addProperty("bottles_filled", filledAfter);
        row.addProperty("honey_remaining_after_fill_mb", 250);
        row.addProperty("bottles_emptied", 3);
        row.addProperty("empty_bottle_return_item", Items.GLASS_BOTTLE.getRegistryName().toString());
        row.addProperty("empty_bottles_returned", emptyAfter);
        row.addProperty("honey_after_empty_mb", amount());
        row.addProperty("fluid", HoneyContent.variants().get(0).id("_fluid_source").toString());
        proof.add("container_stacks", row);
    }

    private void lidMenuComparatorAndState() {
        TileHoneyPot original = pot;
        setHand(new ItemStack(HoneyPotContent.DIPPER));
        require(click() && world.getBlockState(pos).getValue(BlockHoneyPot.LID) == BlockHoneyPot.Lid.OPEN
                && world.getTileEntity(pos) == original && amount() == 1000, "Opening the lid changed stored honey or replaced its tile");
        IBlockState open = world.getBlockState(pos);
        require(block.getStateFromMeta(block.getMetaFromState(open)) == open, "Open lid did not round trip through metadata");
        require(click() && world.getBlockState(pos).getValue(BlockHoneyPot.LID) == BlockHoneyPot.Lid.CLOSED
                && world.getTileEntity(pos) == original && amount() == 1000, "Closing the lid changed stored honey or replaced its tile");
        IBlockState closed = world.getBlockState(pos);
        require(block.getStateFromMeta(block.getMetaFromState(closed)) == closed, "Closed lid did not round trip through metadata");
        require(!block.hasComparatorInputOverride(closed) && block.getComparatorInputOverride(closed, world, pos) == 0,
                "Honey Pot unexpectedly exposes comparator output");
        actor.setSneaking(false);
        setHand(ItemStack.EMPTY);
        actor.openedGui = null;
        require(click() && actor.openedGui instanceof ContainerHoneyPot && actor.openContainer == actor.openedGui,
                "Empty-hand world activation did not dispatch and record the Honey Pot server container");
        ContainerHoneyPot menu = (ContainerHoneyPot) actor.openedGui;
        require(menu.tile() == pot && menu.inventorySlots.size() == 36 && menu.canInteractWith(actor),
                "Honey Pot server GUI did not expose the 36 player inventory slots");
        JsonObject row = new JsonObject();
        row.addProperty("opened_lid_meta", block.getMetaFromState(open));
        row.addProperty("closed_lid_meta", block.getMetaFromState(closed));
        row.addProperty("fluid_preserved_mb", amount());
        row.addProperty("tile_preserved", world.getTileEntity(pos) == original);
        row.addProperty("comparator_override", block.hasComparatorInputOverride(closed));
        row.addProperty("comparator_signal", block.getComparatorInputOverride(closed, world, pos));
        row.addProperty("menu_id", PortGui.HONEY_POT);
        row.addProperty("menu_container_class", menu.getClass().getName());
        row.addProperty("menu_slots", menu.inventorySlots.size());
        row.addProperty("menu_valid", menu.canInteractWith(actor));
        proof.add("lid_menu_comparator", row);
    }

    private void saveDropAndPlacement() {
        NBTTagCompound saved = pot.writeToNBT(new NBTTagCompound());
        TileEntity restored = TileEntity.create(world, saved);
        require(restored instanceof TileHoneyPot && ((TileHoneyPot) restored).tank().getFluidAmount() == 1000
                && ((TileHoneyPot) restored).tank().getFluid().getFluid() == honey,
                "Honey Pot tile NBT did not preserve the contained honey");
        NonNullList<ItemStack> drops = NonNullList.create();
        IBlockState state = world.getBlockState(pos);
        block.getDrops(drops, world, pos, state, 0);
        require(drops.size() == 1 && drops.get(0).getItem() == Item.getItemFromBlock(block)
                && drops.get(0).hasTagCompound(), "Honey Pot did not drop one component-bearing item");
        ItemStack drop = drops.get(0).copy();
        NBTTagCompound presentation = drop.getTagCompound().getCompoundTag("single_tank_data");
        FluidStack snapshot = FluidStack.loadFluidStackFromNBT(presentation);
        require(snapshot != null && snapshot.getFluid() == honey && snapshot.amount == 1000
                && presentation.getInteger("capacity") == TileHoneyPot.CAPACITY,
                "Honey Pot drop lost its tank presentation snapshot");
        require(world.setBlockToAir(pos), "Could not remove the Honey Pot before its drop was placed");
        actor.setHeldItem(EnumHand.MAIN_HAND, drop);
        ItemBlock item = (ItemBlock) drop.getItem();
        EnumActionResult placed = item.onItemUse(actor, world, pos.down(), EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F);
        TileEntity placedTile = world.getTileEntity(pos);
        require(placed == EnumActionResult.SUCCESS && placedTile instanceof TileHoneyPot
                && ((TileHoneyPot) placedTile).tank().getFluidAmount() == 0,
                "Display-only tank data incorrectly refilled the newly placed Honey Pot");
        pot = (TileHoneyPot) placedTile;
        require(!block.hasComparatorInputOverride(world.getBlockState(pos))
                && block.getComparatorInputOverride(world.getBlockState(pos), world, pos) == 0,
                "Empty Honey Pot exposes comparator output");
        JsonObject row = new JsonObject();
        row.addProperty("saved_fluid_amount_mb", ((TileHoneyPot) restored).tank().getFluidAmount());
        // ItemBlock.onItemUse consumes drop; the resolved item still identifies the observed drop.
        row.addProperty("drop_item", item.getRegistryName().toString());
        row.addProperty("drop_fluid_amount_mb", snapshot.amount);
        row.addProperty("drop_fluid", HoneyContent.variants().get(0).id("_fluid_source").toString());
        row.addProperty("drop_capacity_mb", presentation.getInteger("capacity"));
        row.addProperty("placement_result", placed.name());
        row.addProperty("placed_live_fluid_amount_mb", pot.tank().getFluidAmount());
        row.addProperty("empty_comparator_signal", block.getComparatorInputOverride(world.getBlockState(pos), world, pos));
        proof.add("drop_state", row);
    }

    private static final class HoneyPotFakePlayer extends FakePlayer {
        private Container openedGui;

        private HoneyPotFakePlayer(WorldServer world, GameProfile profile) {
            super(world, profile);
        }

        @Override
        public void openGui(Object mod, int guiId, World world, int x, int y, int z) {
            Object result = new PortGui().getServerGuiElement(guiId, this, world, x, y, z);
            openedGui = result instanceof Container ? (Container) result : null;
            if (openedGui != null) openContainer = openedGui;
        }
    }

    private IFluidHandler handler(EnumFacing side) {
        return pot.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, side);
    }

    private boolean click() {
        return block.onBlockActivated(world, pos, world.getBlockState(pos), actor, EnumHand.MAIN_HAND,
                EnumFacing.UP, 0.5F, 0.75F, 0.5F);
    }

    private void setHand(ItemStack stack) { actor.setHeldItem(EnumHand.MAIN_HAND, stack); }
    private ItemStack held() { return actor.getHeldItemMainhand(); }
    private int amount() { return pot.tank().getFluidAmount(); }
    private Fluid fluid() { return pot.tank().getFluid() == null ? null : pot.tank().getFluid().getFluid(); }

    private int count(Item item) {
        int result = 0;
        for (ItemStack stack : actor.inventory.mainInventory) if (!stack.isEmpty() && stack.getItem() == item) result += stack.getCount();
        return result;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static boolean contains(NBTTagList list, String value) {
        for (int i = 0; i < list.tagCount(); i++) if (value.equals(list.getStringTagAt(i))) return true;
        return false;
    }
}
