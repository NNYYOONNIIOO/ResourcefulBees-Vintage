package local.rb112.r72;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.apiary.BlockApiary;
import com.teamresourceful.resourcefulbees.apiary.TileApiary;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.items.ItemStackHandler;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Observes native Apiary delivery at the tier-four nectar release boundary. */
public final class R72ApiaryLane {
    private static final int RELEASE = 300, END = 400;
    private static final int STACK = 64, OPEN_SLOT = 27;
    private static final EnumFacing FACE = EnumFacing.SOUTH;
    private final WorldServer world;
    private final AxisAlignedBB siteBounds;
    private final Map<String, Trial> trials = new LinkedHashMap<>();
    private final JsonObject proof = new JsonObject();
    private int lastOffset;

    public R72ApiaryLane(WorldServer world, EntityPlayerMP player, BlockPos site) {
        require(!world.isRemote && world.isCallingFromMinecraftThread() && player.world == world
                && player.interactionManager.getGameType() == GameType.SURVIVAL, "Expected the shared survival server");
        this.world = world;
        siteBounds = new AxisAlignedBB(site).grow(6, 2, 6);
        BlockApiary block = ApiaryContent.apiary(ApiaryTier.FOUR);
        require(block != null, "Missing registered tier-four Apiary");
        proof.addProperty("schema", "r72-apiary-lane/v1");
        place("empty", block, site.west(4));
        place("partial", block, site.west(1));
        place("full", block, site.east(2));
        place("blocked", block, site.east(5));
        capture("sealed");
    }

    private void place(String name, BlockApiary block, BlockPos pos) {
        require(!BeekeeperContent.inRange(world, pos), "A nearby beekeeper effect would accelerate Apiary ticks");
        BlockPos exit = pos.offset(FACE);
        require(world.isBlockLoaded(pos, false) && world.isBlockLoaded(exit, false)
                && world.getBlockState(pos.down()).getBlock() == Blocks.STONE
                && world.isAirBlock(pos) && world.isAirBlock(pos.up()) && world.isAirBlock(exit),
                "Expected a clear Apiary site over the supplied stone floor: " + pos);
        IBlockState state = block.getDefaultState().withProperty(BlockHorizontal.FACING, FACE);
        require(world.setBlockState(pos, state, 3), "Could not place Apiary at " + pos);
        block.onBlockPlacedBy(world, pos, state, null, ItemStack.EMPTY);
        require(world.getBlockState(pos.up()).getBlock() == BeeHouseContent.ROOF, "Missing Apiary roof at " + pos);
        TileEntity placed = world.getTileEntity(pos);
        require(placed instanceof TileApiary && !placed.isInvalid(), "Missing live Apiary tile at " + pos);
        TileApiary tile = (TileApiary) placed;

        if ("partial".equals(name) || "full".equals(name)) {
            boolean partial = "partial".equals(name);
            Item combBlock = Item.getItemFromBlock(PortContent.coalCombBlock());
            for (int slot = 1; slot < tile.items().getSlots(); slot++) {
                // Two nonadjacent compatible stacks; slot 1 in the partial trial has room for stone only.
                ItemStack seed = slot == 2 || slot == 26 ? new ItemStack(combBlock, partial ? STACK - 2 : STACK)
                        : new ItemStack(Blocks.STONE, partial && slot == 1 ? STACK - 1 : STACK);
                tile.items().setStackInSlot(slot, seed);
            }
        } else if ("blocked".equals(name)) {
            require(world.setBlockState(exit, Blocks.STONE.getDefaultState(), 3), "Could not block the Apiary exit");
        }

        Entity entity = EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        require(entity instanceof EntityResourcefulBee && PortContent.COAL_BEE.equals(EntityList.getKey(entity)),
                "Missing registered coal bee");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.setPosition(pos.getX() + .5D, pos.getY(), pos.getZ() + .5D);
        bee.setHasNectar(true);
        bee.setNoAI(true);
        bee.enablePersistence();
        ItemStack output = HiveRecipes.apiaryOutput(tile.tier(), bee);
        require(!output.isEmpty(), "Missing Apiary output for the coal bee");
        require(tile.tryEnter(bee) && bee.isDead, "Could not seal the nectar bee: " + name);
        trials.put(name, new Trial(pos, exit, tile, bee.getUniqueID(), output.copy()));
    }

    public void tick(int offset) {
        require(offset == lastOffset + 1 && offset <= END, "Nonconsecutive Apiary offset: " + offset);
        for (Trial trial : trials.values()) require(!BeekeeperContent.inRange(world, trial.pos),
                "A nearby beekeeper effect would accelerate Apiary ticks");
        lastOffset = offset;
        if (offset == RELEASE - 1) capture("waiting");
        if (offset == RELEASE) {
            capture("boundary");
            // Run at world tick END, after the tiles' release attempt and before their next native tick.
            require(world.setBlockToAir(trials.get("blocked").exit), "Could not unblock the Apiary exit");
            for (String name : new String[]{"partial", "full"})
                trials.get(name).tile.items().extractItem(OPEN_SLOT, STACK, false);
            capture("opened");
        }
        if (offset == RELEASE + 1) capture("next_tick");
        if (offset == END) capture("end");
    }

    public JsonObject evidence() {
        require(lastOffset == END, "Apiary evidence requires +" + END + " native ticks");
        return proof;
    }

    private void capture(String phase) {
        JsonObject sample = new JsonObject(), cases = new JsonObject();
        sample.addProperty("world_tick", world.getTotalWorldTime());
        sample.addProperty("nearby_item_entities", world.getEntitiesWithinAABB(EntityItem.class, siteBounds).size());
        for (Map.Entry<String, Trial> entry : trials.entrySet()) cases.add(entry.getKey(), snapshot(entry.getValue()));
        sample.add("cases", cases);
        proof.add(phase, sample);
    }

    private JsonObject snapshot(Trial trial) {
        require(world.isBlockLoaded(trial.pos, false) && world.getTileEntity(trial.pos) == trial.tile
                && !trial.tile.isInvalid(), "Apiary tile was replaced or unloaded: " + trial.pos);
        JsonObject sample = new JsonObject();
        sample.addProperty("tier", trial.tile.tier().number());
        JsonObject output = new JsonObject();
        output.addProperty("item", trial.output.getItem().getRegistryName().toString());
        output.addProperty("meta", trial.output.getMetadata());
        output.addProperty("tagged", trial.output.hasTagCompound());
        output.addProperty("count", trial.output.getCount());
        sample.add("apiary_output", output);
        sample.addProperty("exit_block", world.getBlockState(trial.exit).getBlock().getRegistryName().toString());
        NBTTagList saved = trial.tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        JsonArray occupants = new JsonArray();
        for (int i = 0; i < saved.tagCount(); i++) {
            NBTTagCompound resident = saved.getCompoundTagAt(i), bee = resident.getCompoundTag("EntityData");
            JsonObject row = new JsonObject();
            row.addProperty("uuid", bee.getUniqueId("UUID").toString());
            row.addProperty("species", bee.getString("id"));
            row.addProperty("ticks", resident.getInteger("TicksInHive"));
            row.addProperty("duration", resident.getInteger("MinOccupationTicks"));
            row.addProperty("nectar", bee.getBoolean("HasNectar"));
            row.addProperty("locked", resident.getBoolean("Locked"));
            occupants.add(row);
        }
        sample.add("occupants", occupants);
        JsonObject released = new JsonObject();
        Entity outside = world.getEntityFromUuid(trial.bee);
        if (outside != null && !outside.isDead) {
            require(outside instanceof EntityResourcefulBee, "Apiary returned a different entity type");
            EntityResourcefulBee bee = (EntityResourcefulBee) outside;
            released.addProperty("uuid", bee.getUniqueID().toString());
            released.addProperty("species", EntityList.getKey(bee).toString());
            released.addProperty("nectar", bee.hasNectar());
            released.addProperty("home_matches", trial.pos.equals(bee.getHivePos()));
        }
        sample.add("released", released);
        ItemStackHandler inventory = trial.tile.items();
        sample.addProperty("slot_count", inventory.getSlots());
        JsonArray slots = new JsonArray();
        for (int slot = 0; slot < inventory.getSlots(); slot++) {
            ItemStack stack = inventory.getStackInSlot(slot);
            if (stack.isEmpty()) continue;
            JsonObject stackRow = new JsonObject();
            stackRow.addProperty("slot", slot);
            stackRow.addProperty("item", stack.getItem().getRegistryName().toString());
            stackRow.addProperty("meta", stack.getMetadata());
            stackRow.addProperty("tagged", stack.hasTagCompound());
            stackRow.addProperty("count", stack.getCount());
            slots.add(stackRow);
        }
        sample.add("slots", slots);
        return sample;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private static final class Trial {
        final BlockPos pos, exit;
        final TileApiary tile;
        final UUID bee;
        final ItemStack output;

        Trial(BlockPos pos, BlockPos exit, TileApiary tile, UUID bee, ItemStack output) {
            this.pos = pos;
            this.exit = exit;
            this.tile = tile;
            this.bee = bee;
            this.output = output;
        }
    }
}
