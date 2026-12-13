package com.teamresourceful.resourcefulbees.client;

import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.client.gui.recipebook.GhostRecipe;
import net.minecraft.client.gui.recipebook.GuiRecipeBook;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.inventory.Slot;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;

/** Standalone check against the mapped Forge 2859 jar; no world, launcher or display. */
public final class WorkbenchRecipeBookRefreshTest {
    public static void main(String[] args) {
        oldGhostCannotReadAnEmptiedIngredient();
        acceptedSnapshotUsesTheVanillaResultSlotHook();
        System.out.println("PASS: vanilla ghost zero-length control and snapshot hook");
    }

    private static void oldGhostCannotReadAnEmptiedIngredient() {
        ChangingIngredient ingredient = new ChangingIngredient();
        GhostRecipe ghost = new GhostRecipe();
        ghost.addIngredient(ingredient, 0, 0);
        // Only array length matters to the cycling code; no item registration is needed.
        check(ghost.get(0).getItem() == ItemStack.EMPTY, "the original stack can be read");
        ingredient.stacks = new ItemStack[0];
        try {
            ghost.get(0).getItem();
            throw new AssertionError("expected the old ghost to cycle modulo zero");
        } catch (ArithmeticException expected) {
            check(ghost.size() == 1, "the old ghost still retains the ingredient");
        }
    }

    private static void acceptedSnapshotUsesTheVanillaResultSlotHook() {
        ProbeWorkbench screen = new ProbeWorkbench();
        Slot output = screen.inventorySlots.getSlot(0);
        check(output instanceof SlotCrafting && output.slotNumber == 0, "vanilla workbench result slot");
        WorkbenchRecipeBookRefresh.afterSnapshotApplied(null);
        WorkbenchRecipeBookRefresh.afterSnapshotApplied(new GuiScreen() {});
        check(screen.book.lastSlot == null, "no crafting GUI to refresh");
        WorkbenchRecipeBookRefresh.afterSnapshotApplied(screen);
        check(screen.book.lastSlot == output, "the public recipe-book hook got slot 0");
        check(screen.book.visibilityChecks == 1, "the vanilla hook passed its ghost-clear branch");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class ChangingIngredient extends Ingredient {
        private ItemStack[] stacks = {ItemStack.EMPTY};

        ChangingIngredient() { super(0); }

        @Override public ItemStack[] getMatchingStacks() { return stacks; }
    }

    private static final class ProbeWorkbench extends GuiCrafting {
        private final ProbeBook book = new ProbeBook();

        ProbeWorkbench() { super(new InventoryPlayer(null), null); }

        @Override public GuiRecipeBook func_194310_f() { return book; }
    }

    private static final class ProbeBook extends GuiRecipeBook {
        private Slot lastSlot;
        private int visibilityChecks;

        @Override public void slotClicked(Slot slot) {
            lastSlot = slot;
            super.slotClicked(slot);
        }

        @Override public boolean isVisible() {
            ++visibilityChecks;
            return false; // The real visible branch needs Minecraft/player and an initialized screen.
        }
    }
}
