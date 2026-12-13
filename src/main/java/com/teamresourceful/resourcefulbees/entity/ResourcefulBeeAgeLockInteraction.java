package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import xy177.farmersfuturedelight.common.entity.FFDAgeLock;
import xy177.farmersfuturedelight.common.registry.FFDItems;

/** Lets donor-defined juvenile food take precedence over FFD's generic age-lock listener. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class ResourcefulBeeAgeLockInteraction {
    private ResourcefulBeeAgeLockInteraction() {}

    // FFD consumes Golden Dandelions or cancels locked-animal food at HIGH,
    // before Forge reaches processInitialInteract. Leave all other events alone.
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public static void feedBeforeAgeLock(PlayerInteractEvent.EntityInteract event) {
        if (!(event.getTarget() instanceof EntityResourcefulBee)) return;
        EntityResourcefulBee bee = (EntityResourcefulBee) event.getTarget();
        ItemStack held = event.getItemStack();
        if (!bee.isChild() || held.isEmpty() || !bee.isBreedingItem(held)) return;
        if (!FFDAgeLock.isLocked(bee) && !(held.getItem() == FFDItems.effectiveItem(FFDItems.GOLDEN_DANDELION)
                && FFDAgeLock.canLock(bee) && FFDAgeLock.feedbackTicks(bee) == 0)) return;

        EntityPlayer player = event.getEntityPlayer();
        EnumHand hand = event.getHand();
        ItemStack before = held.copy();
        // Keep legacy lead handling and the normal last-item Forge notification,
        // since the canceled event bypasses the rest of EntityPlayer.interactOn.
        if (!bee.processInitialInteract(player, hand)) return;
        if (player.capabilities.isCreativeMode) {
            if (held == player.getHeldItem(hand) && held.getCount() < before.getCount()) held.setCount(before.getCount());
        } else if (held.isEmpty()) {
            ForgeEventFactory.onPlayerDestroyItem(player, before, hand);
        }
        event.setCancellationResult(EnumActionResult.SUCCESS);
        event.setCanceled(true);
    }
}
