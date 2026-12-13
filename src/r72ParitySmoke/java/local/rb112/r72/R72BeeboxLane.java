package local.rb112.r72;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.beebox.BeeBoxOccupants;
import com.teamresourceful.resourcefulbees.beebox.BlockBeeBox;
import com.teamresourceful.resourcefulbees.beebox.TileBeeBox;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Native capture, portable-drop, placement and UUID release witness for the 1.12 Bee Box. */
public final class R72BeeboxLane {
    private static final ResourceLocation BEE_TYPE = new ResourceLocation("resourcefulbees", "coal_bee");
    private final WorldServer world;
    private final BlockPos pos;
    private final FakePlayer actor;
    private final BlockBeeBox block = BeeBoxContent.REUSABLE;
    private final ItemBlock reusableItem;
    private final ItemBlock temporaryItem;
    private final Item boxItem;
    private final JsonObject proof = new JsonObject();
    private final List<EntityItem> ownedDrops = new ArrayList<>();
    private EntityBee rejectedBee;
    private EntityBee capturedBee;
    private EntityBee releasedBee;
    private TileBeeBox placedTile;
    private UUID occupantId;
    private long captureTick;
    private int lastOffset;
    private boolean complete;

    public R72BeeboxLane(WorldServer world, EntityPlayerMP player, BlockPos site) {
        require(world != null && !world.isRemote && world.isCallingFromMinecraftThread()
                        && player != null && player.world == world,
                "Expected the coordinator's live server world and player");
        this.world = world;
        pos = site.toImmutable();
        require(world.isBlockLoaded(pos) && world.isBlockLoaded(pos.down()) && world.isBlockLoaded(pos.up())
                        && world.getBlockState(pos.down()).getBlock() == Blocks.STONE
                        && world.isAirBlock(pos) && world.isAirBlock(pos.up()),
                "Bee Box site must be clear over the supplied stone floor: " + pos);
        require(BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS).contains(BEE_TYPE),
                "The reloaded beehive_inhabitors tag does not contain " + BEE_TYPE);
        Item reusable = Item.getItemFromBlock(BeeBoxContent.REUSABLE);
        Item temporary = Item.getItemFromBlock(BeeBoxContent.TEMPORARY);
        require(reusable instanceof ItemBlock && temporary instanceof ItemBlock,
                "Registered Bee Box items are not ItemBlocks");
        reusableItem = (ItemBlock) reusable;
        temporaryItem = (ItemBlock) temporary;
        boxItem = reusable;
        actor = new FakePlayer(world, new GameProfile(new UUID(0L, 72072L), "[R72BeeBox]"));
        actor.capabilities.isCreativeMode = false;
        actor.setPosition(pos.getX() + 0.5D, pos.getY(), pos.getZ() + 3.5D);
        captureAndCarryThroughPortableDrop();
    }

    public void tick(int offset) {
        require(offset == lastOffset + 1 && offset > 0 && offset <= 400,
                "Bee Box lane received a nonconsecutive native offset: " + offset);
        lastOffset = offset;
        if (complete || offset < 20) return;
        try {
            releaseFromStandingHarvest(offset);
        } catch (RuntimeException | Error failure) {
            cleanup();
            throw failure;
        }
    }

    public JsonObject evidence() {
        require(complete && lastOffset == 400, "Bee Box capture-to-release witness did not reach native tick +400");
        proof.addProperty("lane_end_tick", world.getTotalWorldTime());
        return proof;
    }

    private void captureAndCarryThroughPortableDrop() {
        try {
            ItemStack temporary = new ItemStack(BeeBoxContent.TEMPORARY);
            rejectedBee = spawn(pos.east(2));
            actor.setHeldItem(EnumHand.MAIN_HAND, temporary);
            boolean temporaryAccepted = temporaryItem.itemInteractionForEntity(temporary, actor, rejectedBee, EnumHand.MAIN_HAND);
            require(!temporaryAccepted && !rejectedBee.isDead && BeeBoxOccupants.read(temporary).tagCount() == 0,
                    "Temporary Bee Box captured a live bee");
            JsonObject control = new JsonObject();
            control.addProperty("mode", "temporary");
            control.addProperty("capture_accepted", temporaryAccepted);
            control.addProperty("source_alive", !rejectedBee.isDead);
            control.addProperty("occupant_count", BeeBoxOccupants.read(temporary).tagCount());
            control.addProperty("entity_type", BEE_TYPE.toString());
            proof.add("temporary_control", control);
            rejectedBee.setDead();

            ItemStack reusable = new ItemStack(BeeBoxContent.REUSABLE);
            capturedBee = spawn(pos);
            occupantId = capturedBee.getUniqueID();
            captureTick = world.getTotalWorldTime();
            actor.setHeldItem(EnumHand.MAIN_HAND, reusable);
            boolean accepted = reusableItem.itemInteractionForEntity(reusable, actor, capturedBee, EnumHand.MAIN_HAND);
            NBTTagCompound entry = onlyOccupant(reusable);
            UUID taggedId = readUuid(entry.getCompoundTag("EntityData"));
            require(accepted && capturedBee.isDead && taggedId.equals(occupantId)
                            && BEE_TYPE.equals(new ResourceLocation(entry.getString("EntityType")))
                            && entry.getLong("InsertionTime") == captureTick
                            && BeeBoxOccupants.read(actor.getHeldItemMainhand()).tagCount() == 1,
                    "Real ItemBeeBox capture did not seal the live bee's identity and insertion time in hand");
            JsonObject capture = new JsonObject();
            capture.addProperty("method", "ItemBeeBox.itemInteractionForEntity");
            capture.addProperty("accepted", accepted);
            capture.addProperty("source_dead", capturedBee.isDead);
            capture.addProperty("source_uuid", occupantId.toString());
            capture.addProperty("occupant_count", BeeBoxOccupants.read(reusable).tagCount());
            capture.addProperty("entity_type", entry.getString("EntityType"));
            capture.addProperty("tagged_uuid", taggedId.toString());
            capture.addProperty("insertion_time", entry.getLong("InsertionTime"));
            capture.addProperty("capture_tick", captureTick);
            proof.add("capture", capture);

            EnumActionResult initialPlacement = place(reusable);
            placedTile = requireBeeBoxAtSite(1);
            NBTTagCompound placedEntry = tileOccupant(placedTile);
            require(occupantId.equals(readUuid(placedEntry.getCompoundTag("EntityData"))),
                    "Initial ItemBlock placement changed the captured UUID in the placed tile");
            proof.add("initial_placement", placementEvidence(initialPlacement, placedTile, placedEntry));

            actor.setSneaking(true);
            List<EntityItem> dropsBefore = boxDrops();
            require(dropsBefore.isEmpty(), "Bee Box site already contains a loose Bee Box drop");
            IBlockState stateBeforeHarvest = world.getBlockState(pos);
            TileEntity tileBeforeHarvest = world.getTileEntity(pos);
            block.harvestBlock(world, actor, pos, stateBeforeHarvest, tileBeforeHarvest, ItemStack.EMPTY);
            List<EntityItem> drops = boxDrops();
            require(drops.size() == 1, "Sneaking Bee Box harvest produced " + drops.size() + " portable item entities");
            EntityItem dropEntity = drops.get(0);
            ownedDrops.add(dropEntity);
            boolean dropObservedAlive = !dropEntity.isDead;
            ItemStack drop = dropEntity.getItem().copy();
            NBTTagCompound dropEntry = onlyOccupant(drop);
            UUID dropUuid = readUuid(dropEntry.getCompoundTag("EntityData"));
            require(dropObservedAlive && drop.getItem() == boxItem && drop.getCount() == 1
                            && dropUuid.equals(occupantId) && BeeBoxOccupants.read(drop).tagCount() == 1,
                    "Sneaking block harvest did not produce a live one-bee portable Bee Box drop");
            dropEntity.setDead();
            require(world.setBlockToAir(pos), "Could not remove the first placed Bee Box");
            actor.setSneaking(false);

            JsonObject portable = new JsonObject();
            portable.addProperty("method", "BlockBeeBox.harvestBlock");
            portable.addProperty("sneaking", true);
            portable.addProperty("drop_entity_count", drops.size());
            portable.addProperty("drop_entity_alive_when_observed", dropObservedAlive);
            portable.addProperty("item", drop.getItem().getRegistryName().toString());
            portable.addProperty("stack_count", drop.getCount());
            portable.addProperty("occupant_count", BeeBoxOccupants.read(drop).tagCount());
            portable.addProperty("entity_type", dropEntry.getString("EntityType"));
            portable.addProperty("tagged_uuid", dropUuid.toString());
            portable.addProperty("insertion_time", dropEntry.getLong("InsertionTime"));
            portable.addProperty("source_block_removed", world.isAirBlock(pos));
            proof.add("portable_drop", portable);

            EnumActionResult portablePlacement = place(drop);
            placedTile = requireBeeBoxAtSite(1);
            NBTTagCompound carriedEntry = tileOccupant(placedTile);
            UUID carriedUuid = readUuid(carriedEntry.getCompoundTag("EntityData"));
            require(carriedUuid.equals(occupantId) && carriedEntry.getLong("InsertionTime") == captureTick,
                    "ItemBlock placement from the portable drop changed its placed-tile occupant snapshot");
            proof.add("portable_placement", placementEvidence(portablePlacement, placedTile, carriedEntry));
        } catch (RuntimeException | Error failure) {
            cleanup();
            throw failure;
        }
    }

    private void releaseFromStandingHarvest(int offset) {
        require(world.getEntityFromUuid(occupantId) == null,
                "Captured source UUID was still registered before standing release");
        require(placedTile != null && placedTile.beeCount() == 1 && world.getBlockState(pos).getBlock() == block,
                "Portable Bee Box was not sealed at the release site");
        actor.setSneaking(false);
        actor.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
        IBlockState stateBeforeHarvest = world.getBlockState(pos);
        TileEntity tileBeforeHarvest = world.getTileEntity(pos);
        block.harvestBlock(world, actor, pos, stateBeforeHarvest, tileBeforeHarvest, ItemStack.EMPTY);
        int occupantsAfterSummon = placedTile.beeCount();
        List<EntityItem> standingDrops = boxDrops();
        require(standingDrops.size() == 1 && standingDrops.get(0).getItem().getCount() == 1,
                "Standing harvest did not produce exactly one ordinary Bee Box drop");
        ItemStack standingDrop = standingDrops.get(0).getItem().copy();
        require(BeeBoxOccupants.read(standingDrop).tagCount() == 0,
                "Standing harvest ordinary item drop unexpectedly retained summoned occupants");
        for (EntityItem drop : standingDrops) {
            ownedDrops.add(drop);
            drop.setDead();
        }
        require(world.setBlockToAir(pos) && world.isAirBlock(pos), "Standing harvest did not clear the Bee Box block");
        releasedBee = asBee(world.getEntityFromUuid(occupantId));
        ResourceLocation releasedType = releasedBee == null ? null : EntityList.getKey(releasedBee);
        require(releasedBee != null && releasedBee != capturedBee && !releasedBee.isDead
                        && occupantId.equals(releasedBee.getUniqueID()) && BEE_TYPE.equals(releasedType)
                        && occupantsAfterSummon == 0 && releasedBee.hasNoGravity(),
                "Standing harvest did not release a live bee with the original UUID and type");
        JsonObject release = new JsonObject();
        release.addProperty("mode", "standing");
        release.addProperty("method", "BlockBeeBox.harvestBlock");
        release.addProperty("offset", offset);
        release.addProperty("tick", world.getTotalWorldTime());
        release.addProperty("source_uuid_registered_before", false);
        release.addProperty("block_removed", world.isAirBlock(pos));
        release.addProperty("source_uuid", occupantId.toString());
        release.addProperty("released_found", true);
        release.addProperty("released_alive", !releasedBee.isDead);
        release.addProperty("released_is_new_entity", releasedBee != capturedBee);
        release.addProperty("released_uuid", releasedBee.getUniqueID().toString());
        release.addProperty("released_type", releasedType.toString());
        release.addProperty("no_gravity", releasedBee.hasNoGravity());
        release.addProperty("occupant_count_after_summon", occupantsAfterSummon);
        release.addProperty("ordinary_drop_count", standingDrops.size());
        release.addProperty("ordinary_drop_occupant_count", BeeBoxOccupants.read(standingDrop).tagCount());
        proof.add("release", release);
        releasedBee.setDead();
        complete = true;
    }

    private EnumActionResult place(ItemStack stack) {
        actor.setHeldItem(EnumHand.MAIN_HAND, stack);
        return reusableItem.onItemUse(actor, world, pos.down(), EnumHand.MAIN_HAND,
                EnumFacing.UP, 0.5F, 1.0F, 0.5F);
    }

    private TileBeeBox requireBeeBoxAtSite(int count) {
        TileEntity tile = world.getTileEntity(pos);
        require(world.getBlockState(pos).getBlock() == block && tile instanceof TileBeeBox
                        && ((TileBeeBox) tile).beeCount() == count,
                "ItemBlock.onItemUse did not place a Bee Box with " + count + " occupants");
        return (TileBeeBox) tile;
    }

    private JsonObject placementEvidence(EnumActionResult result, TileBeeBox tile, NBTTagCompound entry) {
        JsonObject row = new JsonObject();
        row.addProperty("method", "ItemBlock.onItemUse");
        row.addProperty("result", result.name());
        row.addProperty("block", block.getRegistryName().toString());
        row.addProperty("tile_bee_count", tile.beeCount());
        row.addProperty("entity_type", entry.getString("EntityType"));
        row.addProperty("tagged_uuid", readUuid(entry.getCompoundTag("EntityData")).toString());
        row.addProperty("insertion_time", entry.getLong("InsertionTime"));
        return row;
    }

    private List<EntityItem> boxDrops() {
        return world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(1.0D),
                item -> !item.isDead && item.getItem().getItem() == boxItem);
    }

    private EntityBee spawn(BlockPos at) {
        Entity entity = EntityList.createEntityByIDFromName(BEE_TYPE, world);
        require(entity instanceof EntityBee, "Could not create FFD bee " + BEE_TYPE);
        EntityBee bee = (EntityBee) entity;
        bee.setPosition(at.getX() + 0.5D, at.getY() + 0.5D, at.getZ() + 0.5D);
        require(world.spawnEntity(bee), "Could not spawn FFD bee " + BEE_TYPE);
        return bee;
    }

    private static NBTTagCompound onlyOccupant(ItemStack stack) {
        NBTTagList occupants = BeeBoxOccupants.read(stack);
        require(occupants.tagCount() == 1, "Expected one raw Bee Box occupant, found " + occupants.tagCount());
        return occupants.getCompoundTagAt(0);
    }

    private static NBTTagCompound tileOccupant(TileBeeBox tile) {
        NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
        NBTTagList occupants = saved.getTagList("occupants", 10);
        require(occupants.tagCount() == 1, "Placed TileBeeBox NBT has " + occupants.tagCount() + " occupants");
        return occupants.getCompoundTagAt(0);
    }

    private static UUID readUuid(NBTTagCompound entityData) {
        require(entityData.hasKey("UUIDMost", 4) && entityData.hasKey("UUIDLeast", 4),
                "Captured EntityData has no UUIDMost/UUIDLeast longs");
        return new UUID(entityData.getLong("UUIDMost"), entityData.getLong("UUIDLeast"));
    }

    private static EntityBee asBee(Entity entity) {
        return entity instanceof EntityBee ? (EntityBee) entity : null;
    }

    private void cleanup() {
        if (world.getBlockState(pos).getBlock() == BeeBoxContent.REUSABLE
                || world.getBlockState(pos).getBlock() == BeeBoxContent.TEMPORARY) world.setBlockToAir(pos);
        if (capturedBee != null && !capturedBee.isDead) capturedBee.setDead();
        if (rejectedBee != null && !rejectedBee.isDead) rejectedBee.setDead();
        if (releasedBee != null && !releasedBee.isDead) releasedBee.setDead();
        for (EntityItem drop : ownedDrops) if (!drop.isDead) drop.setDead();
        for (EntityItem drop : boxDrops()) if (!drop.isDead) drop.setDead();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
