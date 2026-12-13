package local.rb112.r71;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.block.BlockCampfire;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

/** Two ordinary tier-one nests, differing only by a stone above the sixth-block campfire. */
public final class R71HiveLane {
    private static final int HARVEST_OFFSET = 4;
    private static final int MIN_OCCUPATION = 600;
    private static final EnumFacing EXIT = EnumFacing.SOUTH;
    private static final ResourceLocation CAMPFIRE = new ResourceLocation("farmers_future_delight", "campfire");
    private final WorldServer world;
    private final EntityPlayerMP player;
    private final Trial positive, negative;
    private JsonObject positiveRow, negativeRow;

    public static void writeFixtures(Path pack) throws Exception {
        // This lane uses only registered content; no datapack additions are needed.
    }

    public R71HiveLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        require(player.getServerWorld() == world && !world.isRemote, "wrong server world/player");
        this.world = world;
        this.player = player;
        Block campfire = ForgeRegistries.BLOCKS.getValue(CAMPFIRE);
        Block hive = PortContent.nest(NestMaterial.OAK, HiveTier.ONE);
        require(campfire instanceof BlockCampfire && hive != null, "missing registered FFD campfire or tier-one oak nest");
        IBlockState fireState = campfire.getDefaultState().withProperty(BlockCampfire.LIT, true);
        IBlockState hiveState = hive.getDefaultState().withProperty(BlockHorizontal.FACING, EXIT);
        positive = new Trial(site.add(-3, 7, 0), true, fireState, hiveState);
        negative = new Trial(site.add(3, 7, 0), false, fireState, hiveState);
    }

    public void tick(int offset) throws Exception {
        if (offset != HARVEST_OFFSET) return;
        require(positiveRow == null && negativeRow == null, "duplicate harvest offset");
        require(PortConfig.allowShears && world.getGameRules().getBoolean("doTileDrops")
                && !player.capabilities.isCreativeMode && !player.isPotionActive(BeekeeperContent.RESOLVE),
                "need enabled shears, normal drops and a player without Creative or Resolve");
        positiveRow = positive.harvest();
        negativeRow = negative.harvest();
        checkOutcome(positiveRow, true);
        checkOutcome(negativeRow, false);
    }

    public JsonObject evidence() throws Exception {
        require(positiveRow != null && negativeRow != null, "both harvests must run at +" + HARVEST_OFFSET);
        checkOutcome(positiveRow, true);
        checkOutcome(negativeRow, false);
        NBTTagList retained = positive.storedBees();
        require(retained.tagCount() == 1 && positive.resident.equals(residentId(retained))
                && negative.storedBees().tagCount() == 0, "final native tiles lost their post-harvest occupancy");
        JsonObject result = new JsonObject();
        result.addProperty("action", "simulated_player_shears_block_activation");
        result.addProperty("harvest_offset", HARVEST_OFFSET);
        result.addProperty("occupancy_rechecked_at_evidence", true);
        result.add("positive", positiveRow);
        result.add("negative", negativeRow);
        return result;
    }

    private static void checkOutcome(JsonObject row, boolean shouldSedate) {
        require(row.get("sedated_before").getAsBoolean() == shouldSedate
                && row.get("occupants_after").getAsInt() == (shouldSedate ? 1 : 0)
                && row.get("resident_released").getAsBoolean() != shouldSedate,
                "wrong smoke/harvest boundary with blocker_at_five=" + shouldSedate + ": " + row);
    }

    private final class Trial {
        final BlockPos pos;
        final boolean blockedAtFive;
        final UUID resident;
        final ItemStack comb;
        final TileResourcefulNest nest;

        Trial(BlockPos pos, boolean blockedAtFive, IBlockState fire, IBlockState hive) {
            this.pos = pos;
            this.blockedAtFive = blockedAtFive;
            this.resident = UUID.nameUUIDFromBytes(("rb-r71-hive/" + pos.toLong()).getBytes(StandardCharsets.UTF_8));
            require(world.getEntityFromUuid(resident) == null, "resident UUID already present: " + resident);
            for (int d = 0; d <= 7; d++) requireAir(pos.down(d));
            requireAir(pos.offset(EXIT));
            place(pos.down(7), Blocks.STONE.getDefaultState());
            place(pos.down(6), fire);
            if (blockedAtFive) place(pos.down(5), Blocks.STONE.getDefaultState());
            place(pos, hive);
            TileEntity tile = world.getTileEntity(pos);
            require(tile instanceof TileResourcefulNest && !tile.isInvalid(), "missing native tile at " + pos);
            this.nest = (TileResourcefulNest) tile;

            Entity seed = EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
            require(seed instanceof EntityResourcefulBee, "missing registered coal bee");
            seed.setUniqueId(resident);
            NBTTagCompound entity = new NBTTagCompound();
            require(seed.writeToNBTAtomically(entity), "could not serialize the fixture bee");
            for (String transientTag : new String[]{"Pos", "Motion", "Rotation"}) entity.removeTag(transientTag);
            NBTTagCompound occupant = new NBTTagCompound();
            occupant.setTag("EntityData", entity);
            occupant.setInteger("MinOccupationTicks", MIN_OCCUPATION);
            NBTTagList bees = new NBTTagList();
            bees.appendTag(occupant);

            comb = new ItemStack(PortContent.coalComb()).setStackDisplayName("R71 hive " + resident);
            NBTTagList combs = new NBTTagList();
            for (int i = 0; i < HiveTier.ONE.maxCombs(); i++) combs.appendTag(comb.writeToNBT(new NBTTagCompound()));
            NBTTagCompound data = tile.writeToNBT(new NBTTagCompound());
            data.setTag("Bees", bees);
            data.setTag("Honeycombs", combs);
            tile.readFromNBT(data);
            tile.markDirty();
        }

        NBTTagList storedBees() {
            TileEntity tile = world.getTileEntity(pos);
            require(tile == nest && !tile.isInvalid(), "nest tile changed at " + pos);
            return tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        }

        JsonObject harvest() {
            for (int d = 1; d <= 4; d++) requireAir(pos.down(d));
            if (blockedAtFive) require(world.getBlockState(pos.down(5)).getBlock() == Blocks.STONE, "lost fifth-block stone at " + pos);
            else requireAir(pos.down(5));
            BlockPos fire = pos.down(6);
            require(BlockCampfire.isLit(world.getBlockState(fire), world, fire), "campfire not lit at " + fire);
            requireAir(pos.offset(EXIT));
            NBTTagList before = storedBees();
            int ticks = before.getCompoundTagAt(0).getInteger("TicksInHive");
            int honeyBefore = nest.honeyLevel();
            require(before.tagCount() == 1 && resident.equals(residentId(before)) && ticks > 0 && ticks <= MIN_OCCUPATION
                    && honeyBefore == 5 && world.getEntityFromUuid(resident) == null, "expected a full, natively ticked occupied hive at " + pos);
            boolean sedated = nest.isSedated();

            ItemStack shears = new ItemStack(Items.SHEARS);
            ItemStack previous = player.getHeldItem(EnumHand.MAIN_HAND);
            boolean accepted;
            try {
                player.setHeldItem(EnumHand.MAIN_HAND, shears);
                IBlockState state = world.getBlockState(pos);
                accepted = state.getBlock().onBlockActivated(world, pos, state, player, EnumHand.MAIN_HAND, EXIT, 0.5F, 0.5F, 1.0F);
            } finally {
                player.setHeldItem(EnumHand.MAIN_HAND, previous);
            }

            List<EntityItem> drops = world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(1), drop ->
                    !drop.isDead && ItemStack.areItemsEqual(drop.getItem(), comb) && ItemStack.areItemStackTagsEqual(drop.getItem(), comb));
            int count = drops.stream().mapToInt(drop -> drop.getItem().getCount()).sum();
            Entity released = world.getEntityFromUuid(resident);
            try {
                int honeyAfter = nest.honeyLevel();
                int damage = shears.getItemDamage();
                require(accepted && honeyAfter == 0 && damage == 1 && count == HiveTier.ONE.maxCombs(),
                        "expected four new combs, reset honey and one shears use at " + pos);
                NBTTagList after = storedBees();
                require(after.tagCount() == 0 || (after.tagCount() == 1 && resident.equals(residentId(after))),
                        "unexpected occupant data after harvest at " + pos);
                if (released != null) require(released instanceof EntityResourcefulBee && released.isEntityAlive()
                        && pos.equals(((EntityBee) released).getHivePos()), "wrong resident released at " + pos);
                JsonObject row = new JsonObject();
                row.addProperty("blocker_at_five", blockedAtFive);
                row.addProperty("campfire_distance", 6);
                row.addProperty("occupation_ticks_before", ticks);
                row.addProperty("sedated_before", sedated);
                row.addProperty("honey_before", honeyBefore);
                row.addProperty("honey_after", honeyAfter);
                row.addProperty("combs_dropped", count);
                row.addProperty("shears_damage", damage);
                row.addProperty("occupants_after", after.tagCount());
                row.addProperty("resident_uuid", resident.toString());
                row.addProperty("resident_released", released != null);
                return row;
            } finally {
                // Retire only this lane's witnessed outputs before they can affect another lane.
                for (EntityItem drop : drops) drop.setDead();
                if (released instanceof EntityResourcefulBee) released.setDead();
            }
        }
    }

    private void requireAir(BlockPos pos) {
        require(world.isBlockLoaded(pos) && world.isAirBlock(pos), "expected loaded air at " + pos);
    }

    private void place(BlockPos pos, IBlockState state) {
        require(world.setBlockState(pos, state, 3) && world.getBlockState(pos).equals(state), "could not place fixture at " + pos);
    }

    private static UUID residentId(NBTTagList bees) {
        return bees.getCompoundTagAt(0).getCompoundTag("EntityData").getUniqueId("UUID");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("R71 hive: " + message);
    }
}
