package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.gui.recipebook.IRecipeShownListener;
import net.minecraft.inventory.Slot;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/** Updates the current vanilla crafting screen on the client thread after its resource view changes. */
@SideOnly(Side.CLIENT)
public final class WorkbenchRecipeBookRefresh {
    private WorkbenchRecipeBookRefresh() {}

    public static void afterSnapshotApplied(GuiScreen screen) {
        if (!(screen instanceof GuiCrafting) && !(screen instanceof GuiInventory)) return;

        // Slot 0 is the result in both vanilla crafting containers. This 1.12.2 GUI hook
        // clears the ghost (whose old Ingredient can now be empty) and recomputes craftability
        // if the book is visible. It does not click the container or send a packet.
        Slot result = ((GuiContainer) screen).inventorySlots.getSlot(0);
        ((IRecipeShownListener) screen).func_194310_f().slotClicked(result);
    }
}
