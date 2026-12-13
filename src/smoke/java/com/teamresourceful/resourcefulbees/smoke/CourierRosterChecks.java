package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;

import java.util.UUID;

final class CourierRosterChecks {
    private final WorldServer world;
    private final BlockPos base;
    private TileColonyController colony;
    private final EntityResourcefulBee nearest, backup, tooMany, outside;
    private int step, ticks;

    CourierRosterChecks(WorldServer world, EntityPlayerMP player, BlockPos base) {
        this.world = world;
        this.base = base;
        colony = place(world, base);
        TileColonyController other = place(world, base.east(25));
        EntityResourcefulBee bee = spawn(world, "courier_bee", base.east(12));
        EntityResourcefulBee coal = spawn(world, "coal_bee", base.north(2));
        ItemStack original = player.getHeldItemMainhand();
        ItemStack dipper = new ItemStack(HoneyPotContent.DIPPER);
        player.setHeldItem(EnumHand.MAIN_HAND, dipper);
        try {
            require(HoneyPotContent.DIPPER.itemInteractionForEntity(dipper, player, coal, EnumHand.MAIN_HAND)
                    && dip(world, player, base) == EnumActionResult.FAIL && colony.couriers().memberCount() == 0,
                    "a non-courier answered to the logistics controller");
            ItemHoneyDipper.clearBee(dipper);
            recruit(player, dipper, bee, colony);
            recruit(player, dipper, bee, colony); // Idempotent for the same colony.
            require(colony.couriers().memberCount() == 1, "duplicate recruitment added an entry");
            recruit(player, dipper, bee, other);
            require(colony.couriers().memberCount() == 0 && other.couriers().memberCount() == 1, "transfer did not clear the previous roster");
            Entity copy = EntityList.createEntityFromNBT(BeeInContainer.capture(bee), world);
            require(copy instanceof EntityResourcefulBee && ((EntityResourcefulBee) copy).courier().belongsTo(other), "bee lost controller position/UUID during NBT restore");
        } finally { player.setHeldItem(EnumHand.MAIN_HAND, original); }
        // The non-courier fixture was directly in front of the entrance; remove it before testing flight.
        world.removeEntityDangerously(coal);
        nearest = spawn(world, "courier_bee", base.north(6));
        backup = spawn(world, "courier_bee", base.west(9));
        tooMany = spawn(world, "courier_bee", base.west(13));
        outside = spawn(world, "courier_bee", base.west(13).north(13));
        require(!colony.couriers().recruitOrTransfer(outside), "out-of-sphere courier was recruited");
    }

    boolean tick() {
        if (++ticks >= 430) throw new IllegalStateException("Courier roster: timed out in step " + step + " near " + base
                + " bee at " + nearest.getPositionVector() + " bound=" + nearest.courier().belongsTo(colony)
                + " navigation=" + nearest.getNavigator().getPath() + " pollinating=" + nearest.isPollinating() + " ticks=" + nearest.ticksExisted);
        switch (step) {
            case 0:
                if (colony.couriers().memberCount() != 2) return false;
                require(nearest.courier().belongsTo(colony) && backup.courier().belongsTo(colony)
                        && !tooMany.courier().isMember() && !outside.courier().isMember(), "auto recruitment ignored distance or capacity");
                require(!colony.couriers().recruitOrTransfer(tooMany), "full colony recruited another bee");
                nearest.setNoAI(false);
                break;
            case 1:
                if (colony.couriers().storedCount() != 1) return false;
                require(nearest.isDead, "stored courier also remained live");
                world.setBlockState(base.north(), Blocks.STONE.getDefaultState());
                NBTTagCompound saved = colony.writeToNBT(new NBTTagCompound());
                TileColonyController restored = new TileColonyController();
                restored.readFromNBT(saved);
                world.setTileEntity(base, restored);
                colony = restored;
                require(colony.couriers().storedCount() == 1 && colony.couriers().memberCount() == 2, "controller lost roster or occupants after NBT restore");
                break;
            case 2:
                if (ticks < 165) return false;
                require(colony.couriers().storedCount() == 1 && world.getEntityFromUuid(nearest.getUniqueID()) == null,
                        "courier escaped a blocked entrance");
                world.setBlockToAir(base.north());
                break;
            case 3:
                if (colony.couriers().storedCount() != 0) return false;
                UUID id = nearest.getUniqueID();
                Entity released = world.getEntityFromUuid(id);
                require(released instanceof EntityResourcefulBee && released != nearest && released.isEntityAlive(), "occupant was not restored once with its UUID");
                EntityResourcefulBee active = (EntityResourcefulBee) released;
                require(active.courier().belongsTo(colony) && !active.courier().canReturn(), "released courier lost its membership or return grace");
                active.attackEntityFrom(DamageSource.OUT_OF_WORLD, 1000F);
                require(!colony.couriers().contains(id) && colony.couriers().memberCount() == 1, "courier death did not clean up the loaded roster");
                FMLLog.log.info("[coal smoke] Verified courier manual and sorted automatic recruitment, controller transfer, physical return, stored NBT, blocked exit and registered death");
                return true;
            default: throw new IllegalStateException("Unexpected courier roster stage");
        }
        ticks = 0; ++step;
        return false;
    }

    private void recruit(EntityPlayerMP player, ItemStack tool, EntityResourcefulBee bee, TileColonyController target) {
        require(HoneyPotContent.DIPPER.itemInteractionForEntity(tool, player, bee, EnumHand.MAIN_HAND)
                && dip(world, player, target.getPos()) == EnumActionResult.SUCCESS, "honey dipper could not recruit or transfer the selected bee");
        require(ItemHoneyDipper.selectedId(tool) == null && bee.courier().belongsTo(target) && target.couriers().contains(bee.getUniqueID()),
                "successful recruitment did not update both sides or clear the dipper");
    }

    private static EnumActionResult dip(WorldServer world, EntityPlayerMP player, BlockPos target) {
        return HoneyPotContent.DIPPER.onItemUseFirst(player, world, target, EnumFacing.NORTH, .5F, .5F, 0, EnumHand.MAIN_HAND);
    }

    private static TileColonyController place(WorldServer world, BlockPos pos) {
        world.setBlockState(pos, ColonyContent.CONTROLLER.getDefaultState());
        return (TileColonyController) world.getTileEntity(pos);
    }

    private static EntityResourcefulBee spawn(WorldServer world, String species, BlockPos pos) {
        EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id(species), world);
        require(bee != null, "missing species " + species);
        bee.setPosition(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5);
        bee.setNoAI(true);
        bee.setNoGravity(true);
        require(world.spawnEntity(bee), "could not spawn " + species);
        return bee;
    }

    private static void require(boolean condition, String message) { CoalSmokeMod.require(condition, "Courier roster: " + message); }
}
