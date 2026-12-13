package com.teamresourceful.resourcefulbees.flowhive;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.common.entity.EntityBee;

/** Applies the 26.3 native entrance override only to loaded Flow Hives. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class NativeFlowHiveEntrance {
    private NativeFlowHiveEntrance() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void enterAssignedHive(LivingUpdateEvent event) {
        if (event.getEntityLiving().getClass() != EntityBee.class) return;
        EntityBee bee = (EntityBee) event.getEntityLiving();
        if (!(bee.world instanceof WorldServer) || !bee.isEntityAlive() || bee.isAIDisabled() || bee.getAnger() > 0) return;
        BlockPos target = bee.getHivePos();
        if (target == null || !bee.world.isBlockLoaded(target)) return;
        TileEntity tile = bee.world.getTileEntity(target);
        if (!(tile instanceof TileFlowHive) || tile.isInvalid()) return;
        TileFlowHive hive = (TileFlowHive) tile;
        // In 26.3 the Flow Hive branch is at the tail of the native entry goal. Once the home
        // has been selected it can admit the bee without the usual 2-block and readiness tests.
        if (!hive.canEnter()) bee.setHivePos(null);
        else if (hive.tryEnter(bee)) event.setCanceled(true); // The bee is now represented by the stored occupant.
    }
}
