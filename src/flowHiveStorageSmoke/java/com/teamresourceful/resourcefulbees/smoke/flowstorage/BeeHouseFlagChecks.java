package com.teamresourceful.resourcefulbees.smoke.flowstorage;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.beehouse.BlockBeeHouse;
import com.teamresourceful.resourcefulbees.beehouse.TileBeeHouse;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;

import java.lang.reflect.Field;
import java.util.UUID;

/** Exact pulse boundary, driven by ordinary world ticks, for both shared holder implementations. */
final class BeeHouseFlagChecks {
    private static final int PULSE = 81;
    private static final EnumFacing FACE = EnumFacing.WEST;

    private BeeHouseFlagChecks() {}

    static void verify(WorldServer world, Runnable tick) throws ReflectiveOperationException {
        Field flag = EntityResourcefulBee.class.getDeclaredField("hiveInRange");
        flag.setAccessible(true);
        BlockPos flowPos = new BlockPos(-10, 96, 15);
        BlockPos apiaryPos = new BlockPos(21, 96, -6);
        BlockPos emptyPos = new BlockPos(-13, 96, -9);
        TileBeeHouse flow = place(world, flowPos, FlowHiveContent.FLOW_HIVE);
        TileBeeHouse apiary = place(world, apiaryPos, ApiaryContent.apiary(ApiaryTier.ONE));
        TileBeeHouse empty = place(world, emptyPos, FlowHiveContent.FLOW_HIVE);
        UUID inFlow = occupy(world, flow);
        UUID inApiary = occupy(world, apiary);
        Entity witness = bee(world, emptyPos.offset(FACE, 2));
        require(world.spawnEntity(witness), "Could not spawn the empty-holder control bee");

        for (int step = 1; step < PULSE; step++) {
            tick.run();
            require(flow.bees().size() == 1 && flow.bees().get(0).ticks() == step
                    && apiary.bees().size() == 1 && apiary.bees().get(0).ticks() == step,
                    "Holder released before the 81st world tick: " + step);
            require(witness.isEntityAlive() && !flag.getBoolean(witness), "Empty holder pulsed early: " + step);
        }
        tileReleased(world, flow, inFlow, null, false);
        tileReleased(world, apiary, inApiary, null, false);
        tick.run();
        require(empty.bees().isEmpty() && witness.isEntityAlive() && flag.getBoolean(witness), "Empty holder stopped pulsing");
        // Check both actual same-tick releases before judging the production order.
        Entity flowBee = tileReleased(world, flow, inFlow, flowPos, true);
        Entity apiaryBee = tileReleased(world, apiary, inApiary, apiaryPos, true);
        boolean flowFlag = flag.getBoolean(flowBee);
        boolean apiaryFlag = flag.getBoolean(apiaryBee);
        require(flowFlag && apiaryFlag, "Pulse ran before release: flow=" + flowFlag + " apiary=" + apiaryFlag);

        for (Entity bee : new Entity[]{flowBee, apiaryBee, witness}) bee.setDead();
        for (BlockPos pos : new BlockPos[]{flowPos, apiaryPos, emptyPos}) world.setBlockToAir(pos);
        tick.run();
    }

    private static Entity tileReleased(WorldServer world, TileBeeHouse holder, UUID id, BlockPos pos, boolean released) {
        Entity bee = world.getEntityFromUuid(id);
        if (!released) {
            require(bee == null || bee.isDead, "Premature duplicate occupant: " + id);
            return null;
        }
        require(holder.bees().isEmpty() && bee instanceof EntityResourcefulBee && bee.isEntityAlive()
                && pos.distanceSqToCenter(bee.posX, bee.posY, bee.posZ) < 4D, "Missing actual holder release: " + pos);
        return bee;
    }

    private static TileBeeHouse place(WorldServer world, BlockPos pos, BlockBeeHouse block) {
        IBlockState state = block.getDefaultState().withProperty(BlockHorizontal.FACING, FACE);
        require(world.setBlockState(pos, state), "Cannot place holder: " + pos);
        block.onBlockPlacedBy(world, pos, state, null, ItemStack.EMPTY);
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileBeeHouse, "Cannot load holder tile: " + pos);
        return (TileBeeHouse) tile;
    }

    private static UUID occupy(WorldServer world, TileBeeHouse holder) {
        Entity entity = bee(world, holder.getPos().offset(FACE, 1));
        require(world.spawnEntity(entity) && holder.tryEnter((EntityResourcefulBee) entity), "Could not seed a holder");
        TileEntity tile = holder;
        NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
        NBTTagCompound occupant = saved.getTagList("Bees", 10).getCompoundTagAt(0);
        occupant.setInteger("MinOccupationTicks", PULSE); // Arrange only the boundary; the tile still owns release.
        tile.readFromNBT(saved);
        tile.markDirty();
        return entity.getUniqueID();
    }

    private static Entity bee(WorldServer world, BlockPos pos) {
        Entity entity = EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        require(entity instanceof EntityResourcefulBee, "Coal bee failed to register");
        ((EntityLiving) entity).setNoAI(true);
        entity.setNoGravity(true);
        entity.setLocationAndAngles(pos.getX() + .5D, pos.getY() + .3D, pos.getZ() + .5D, 0F, 0F);
        return entity;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
