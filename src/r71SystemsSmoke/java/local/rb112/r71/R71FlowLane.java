package local.rb112.r71;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.flowhive.BlockFlowHive;
import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.nio.file.Path;
import java.util.UUID;

/** A placed server tile and direct activation with an unspawned probe player, not a client click. */
public final class R71FlowLane {
    private static final int END = 120;
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees", "honey_fluid_source");
    private static final ResourceLocation HONEY_BUCKET = new ResourceLocation("resourcefulbees", "honey_bucket");

    private final WorldServer world;
    private final BlockPos pos;
    private final BlockFlowHive block = FlowHiveContent.FLOW_HIVE;
    private final TileFlowHive hive;
    private final Fluid honey;
    private final Item honeyBucket;
    private final EntityPlayer actor;
    private final EnumFacing facing;
    private final JsonObject proof = new JsonObject();
    private int lastOffset;
    private boolean complete;

    public static void writeFixtures(Path pack) throws Exception {
        // The placed tile is seeded with registered stock honey; no pack override or extra reload.
    }

    public R71FlowLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        this.world = world;
        pos = site.toImmutable();
        require(player.world == world && !world.isRemote, "Expected the shared server world");
        require(world.isBlockLoaded(pos) && world.isBlockLoaded(pos.up()) && world.isBlockLoaded(pos.down())
                && world.isAirBlock(pos) && world.isAirBlock(pos.up()) && world.getBlockState(pos.down()).isFullBlock(),
                "Flow Hive site is not loaded, flat and clear: " + pos);
        honey = HoneyContent.fromUpstream(HONEY);
        honeyBucket = ForgeRegistries.ITEMS.getValue(HONEY_BUCKET);
        require(honey != null && honeyBucket != null && honeyBucket != Items.AIR, "Stock honey or its bucket is missing");
        actor = new EntityPlayer(world, new GameProfile(new UUID(0L, 71L), "R71FlowProbe")) {
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return capabilities.isCreativeMode; }
        };
        actor.setPosition(pos.getX() + .5, pos.getY(), pos.getZ() + 2.5);
        actor.rotationYaw = 180F;
        facing = actor.getHorizontalFacing().getOpposite();
        actor.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(block));
        JsonObject placement = placeWithRoofControl();
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileFlowHive, "Placed block has no TileFlowHive");
        hive = (TileFlowHive) tile;
        liveState();
        require(amount() == 0, "New hive was not empty");
        require(hive.tank() instanceof FluidTank && ((FluidTank) hive.tank()).fillInternal(new FluidStack(honey, 2250), true) == 2250
                && amount() == 2250, "Could not seed the real tile's internal tank");

        actor.capabilities.isCreativeMode = true;
        actor.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Items.STICK));
        actor.setHeldItem(EnumHand.OFF_HAND, new ItemStack(Items.BUCKET, 2));
        require(filledBucketCount() == 0, "Probe inventory already contained a full bucket");
        proof.addProperty("interaction_boundary", "placed_tile_direct_server_activation");
        proof.addProperty("actor", "unspawned_probe_player");
        proof.addProperty("tank_setup", "internal_fill");
        proof.addProperty("fluid", honey.getName());
        proof.addProperty("filled_bucket", HONEY_BUCKET.toString());
        proof.add("placement", placement);
    }

    private JsonObject placeWithRoofControl() {
        BlockPos roof = pos.up();
        require(world.setBlockState(roof, Blocks.STONE.getDefaultState(), 3), "Could not obstruct the roof position");
        EnumActionResult blocked;
        try {
            blocked = place();
            require(blocked == EnumActionResult.FAIL && world.isAirBlock(pos) && world.getTileEntity(pos) == null
                    && world.getBlockState(roof).getBlock() == Blocks.STONE && actor.getHeldItemMainhand().getCount() == 1,
                    "Blocked placement consumed the item or changed the world: " + blocked);
        } finally {
            world.setBlockToAir(roof);
        }
        require(world.isAirBlock(roof), "Roof position did not clear");
        EnumActionResult placed = place();
        IBlockState top = world.getBlockState(roof);
        require(placed == EnumActionResult.SUCCESS && actor.getHeldItemMainhand().isEmpty()
                && world.getBlockState(pos).getBlock() == block && top.getBlock() == BeeHouseContent.ROOF
                && top.getValue(BeeHousePart.FACING) == facing, "Clear placement did not consume the block and link its roof");
        JsonObject result = new JsonObject();
        result.addProperty("blocked", blocked.name());
        result.addProperty("clear", placed.name());
        result.addProperty("roof", top.getBlock().getRegistryName().toString());
        result.addProperty("facing", facing.getName());
        return result;
    }

    private EnumActionResult place() {
        Item item = actor.getHeldItemMainhand().getItem();
        require(item instanceof ItemBlock && ((ItemBlock) item).getBlock() == block, "Missing held Flow Hive block item");
        return item.onItemUse(actor, world, pos.down(), EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F);
    }

    public void tick(int offset) throws Exception {
        require(offset == lastOffset + 1 && offset <= END, "Expected consecutive native offsets, got " + offset);
        lastOffset = offset;
        switch (offset) {
            case 1:
                proof.add("creative_first", transfer(offset, 2250, 1250, true, Items.BUCKET, 2, 0));
                break;
            case 2:
                proof.add("creative_repeat", transfer(offset, 1250, 250, true, Items.BUCKET, 2, 1));
                break;
            case 3:
                proof.add("creative_short", transfer(offset, 250, 250, false, Items.BUCKET, 2, 1));
                break;
            case 4:
                actor.setHeldItem(EnumHand.OFF_HAND, new ItemStack(honeyBucket));
                proof.add("reject_filled_bucket", transfer(offset, 250, 250, false, honeyBucket, 1, 1));
                break;
            case END:
                liveState();
                require(amount() == 250, "Tank changed after both rejected transfers");
                proof.add("automation", automation(offset));
                complete = true;
                break;
            default:
                break;
        }
    }

    private JsonObject transfer(int offset, int expectedBefore, int expectedAfter, boolean expectedHandled,
                                Item heldItem, int heldCount, int expectedExisting) {
        IBlockState state = liveState();
        int before = amount();
        int existing = filledBucketCount();
        ItemStack held = actor.getHeldItemOffhand().copy();
        require(before == expectedBefore && existing == expectedExisting && held.getItem() == heldItem
                && held.getCount() == heldCount && actor.isCreative(), "Unexpected transfer setup at +" + offset);
        boolean handled = block.onBlockActivated(world, pos, state, actor, EnumHand.OFF_HAND, facing, .5F, .5F, .5F);
        int after = amount(), filled = filledBucketCount();
        require(handled == expectedHandled && after == expectedAfter && filled == 1
                && ItemStack.areItemStacksEqual(held, actor.getHeldItemOffhand())
                && ItemStack.areItemStacksEqual(new ItemStack(Items.STICK), actor.getHeldItemMainhand()),
                "Wrong transfer at +" + offset + ": handled=" + handled + ", tank=" + before + "->" + after + ", full buckets=" + filled);
        JsonObject row = new JsonObject();
        row.addProperty("offset", offset);
        row.addProperty("handled", handled);
        row.addProperty("before_mb", before);
        row.addProperty("after_mb", after);
        row.addProperty("held_item", actor.getHeldItemOffhand().getItem().getRegistryName().toString());
        row.addProperty("held_count", actor.getHeldItemOffhand().getCount());
        row.addProperty("main_filled_buckets_before", existing);
        row.addProperty("main_filled_buckets_after", filled);
        return row;
    }

    private int filledBucketCount() {
        int count = 0;
        for (ItemStack stack : actor.inventory.mainInventory) {
            if (stack.isEmpty() || stack.getItem() != honeyBucket) continue;
            FluidStack content = FluidUtil.getFluidContained(stack);
            require(content != null && content.getFluid() == honey && content.amount == Fluid.BUCKET_VOLUME,
                    "Claimed full bucket lacks the expected honey capability");
            count += stack.getCount();
        }
        return count;
    }

    private IBlockState liveState() {
        require(world.isBlockLoaded(pos) && world.isBlockLoaded(pos.up()), "Flow Hive fixture chunk unloaded");
        IBlockState base = world.getBlockState(pos), roof = world.getBlockState(pos.up());
        require(base.getBlock() == block && base.getValue(BeeHousePart.FACING) == facing
                && roof.getBlock() == BeeHouseContent.ROOF && roof.getValue(BeeHousePart.FACING) == facing
                && world.getTileEntity(pos) == hive && hive.getWorld() == world && !hive.isInvalid(),
                "Placed Flow Hive or its roof is no longer intact");
        return base;
    }

    private int amount() {
        FluidStack content = hive.tank().getTankProperties()[0].getContents();
        if (content == null) return 0;
        require(content.getFluid() == honey && content.tag == null, "Unexpected fluid in stock Flow Hive fixture");
        return content.amount;
    }

    private JsonObject automation(int offset) {
        Capability<IFluidHandler> capability = CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY;
        require(capability != null, "Forge did not register fluid capability");
        JsonObject ports = new JsonObject();
        for (EnumFacing side : EnumFacing.values()) ports.addProperty(side.getName(), portPresent(capability, side));
        ports.addProperty("unsided", portPresent(capability, null));
        JsonObject result = new JsonObject();
        result.addProperty("offset", offset);
        result.add("ports", ports);
        result.addProperty("remaining_mb", amount());
        return result;
    }

    private boolean portPresent(Capability<IFluidHandler> capability, EnumFacing side) {
        boolean present = hive.hasCapability(capability, side) || hive.getCapability(capability, side) != null
                || FluidUtil.getFluidHandler(world, pos, side) != null;
        require(!present, "Flow Hive exposed a fluid port at " + side);
        return present;
    }

    public JsonObject evidence() throws Exception {
        require(lastOffset == END && complete && proof.has("creative_first") && proof.has("creative_repeat")
                && proof.has("creative_short") && proof.has("reject_filled_bucket"), "Incomplete native Flow Hive witness");
        return proof;
    }

    private static void require(boolean ok, String why) {
        if (!ok) throw new IllegalStateException("[R71 Flow Hive] " + why);
    }
}
