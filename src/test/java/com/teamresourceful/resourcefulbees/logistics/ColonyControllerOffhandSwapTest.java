package com.teamresourceful.resourcefulbees.logistics;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.Slot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

import static com.teamresourceful.resourcefulbees.logistics.ContainerColonyController.OFFHAND_SWAP_SLOT;
import static com.teamresourceful.resourcefulbees.logistics.ContainerColonyController.exchangeOffhand;
import static org.junit.Assert.*;

public class ColonyControllerOffhandSwapTest {
    @BeforeClass public static void bootstrap() { Bootstrap.register(); }

    @Test public void installsAndRecoversTheActualOffhandStack() {
        InventoryPlayer inventory = new InventoryPlayer(null);
        inventory.setInventorySlotContents(0, new ItemStack(Items.STICK));
        inventory.setInventorySlotContents(36, new ItemStack(Items.IRON_BOOTS));
        inventory.offHandInventory.set(0, token(1, "hand"));
        Slot target = upgradeSlot(true);

        assertEquals(indices(40), exchangeWithoutOverflow(inventory, target));
        assertStack(token(1, "hand"), target.getStack());
        assertTrue(inventory.offHandInventory.get(0).isEmpty());
        assertEquals(indices(40), exchangeWithoutOverflow(inventory, target));
        assertTrue(target.getStack().isEmpty());
        assertStack(token(1, "hand"), inventory.offHandInventory.get(0));
        assertSame(Items.STICK, inventory.getStackInSlot(0).getItem());
        assertSame(Items.IRON_BOOTS, inventory.getStackInSlot(36).getItem());
    }

    @Test public void swapsAPlayerSlotByItsRawIndexOnly() {
        InventoryPlayer inventory = new InventoryPlayer(null);
        inventory.setInventorySlotContents(OFFHAND_SWAP_SLOT, token(2, "hand"));
        inventory.setInventorySlotContents(9, new ItemStack(Items.STICK, 3));
        Slot target = new Slot(inventory, 9, 0, 0);
        target.slotNumber = 3;

        assertNull(exchangeWithoutOverflow(inventory, new Slot(inventory, 36, 0, 0)));
        assertNull(exchangeWithoutOverflow(inventory, new Slot(inventory, 40, 0, 0)));
        assertEquals(indices(9, 40), exchangeWithoutOverflow(inventory, target));
        assertStack(token(2, "hand"), inventory.getStackInSlot(9));
        assertStack(new ItemStack(Items.STICK, 3), inventory.getStackInSlot(OFFHAND_SWAP_SLOT));
        assertTrue(inventory.getStackInSlot(3).isEmpty());
    }

    @Test public void rejectsAnInvalidInputOrUnremovableTargetWithoutChangingEitherStack() {
        InventoryPlayer inventory = new InventoryPlayer(null);
        Slot open = upgradeSlot(true), locked = upgradeSlot(false);
        open.putStack(token(1, "old"));
        locked.putStack(token(1, "old"));
        inventory.offHandInventory.set(0, new ItemStack(Items.STICK));
        assertNull(exchangeWithoutOverflow(inventory, open));
        assertStack(token(1, "old"), open.getStack());
        assertStack(new ItemStack(Items.STICK), inventory.offHandInventory.get(0));

        inventory.offHandInventory.set(0, token(7, "hand"));
        assertNull(exchangeWithoutOverflow(inventory, locked));
        assertStack(token(1, "old"), locked.getStack());
        assertStack(token(7, "hand"), inventory.offHandInventory.get(0));
        inventory.offHandInventory.set(0, ItemStack.EMPTY);
        assertNull(exchangeWithoutOverflow(inventory, locked));
        assertStack(token(1, "old"), locked.getStack());
        assertTrue(inventory.offHandInventory.get(0).isEmpty());
    }

    @Test public void capsAnOversizedOfferAndLeavesTheRestInHand() {
        InventoryPlayer inventory = new InventoryPlayer(null);
        inventory.offHandInventory.set(0, token(7, "hand"));
        Slot target = upgradeSlot(true);
        assertEquals(indices(40), exchangeWithoutOverflow(inventory, target));
        assertStack(token(4, "hand"), target.getStack());
        assertStack(token(3, "hand"), inventory.offHandInventory.get(0));
    }

    @Test public void aLegalOfferSwapsEvenWithNoInventorySpaceAndDoesNotDrop() {
        InventoryPlayer inventory = fullInventory();
        inventory.offHandInventory.set(0, token(1, "hand"));
        Slot target = upgradeSlot(true);
        target.putStack(token(4, "old"));

        assertEquals(indices(40), exchangeWithoutOverflow(inventory, target));
        assertStack(token(1, "hand"), target.getStack());
        assertStack(token(4, "old"), inventory.offHandInventory.get(0));
    }

    @Test public void stowsDisplacedItemsInNativeOrderWithoutMergingDifferentTags() {
        InventoryPlayer inventory = new InventoryPlayer(null);
        inventory.currentItem = 5;
        inventory.mainInventory.set(5, token(63, "old"));
        inventory.mainInventory.set(0, token(62, "old"));
        inventory.offHandInventory.set(0, token(7, "hand"));
        Slot target = upgradeSlot(true);
        target.putStack(token(2, "old"));

        assertEquals(indices(0, 5, 40), exchangeWithoutOverflow(inventory, target));
        assertStack(token(4, "hand"), target.getStack());
        assertStack(token(3, "hand"), inventory.offHandInventory.get(0));
        assertStack(token(64, "old"), inventory.mainInventory.get(5));
        assertStack(token(63, "old"), inventory.mainInventory.get(0));
    }

    @Test public void displacedStackCanFitInTheMatchingOffhandRemainder() {
        InventoryPlayer inventory = new InventoryPlayer(null);
        inventory.offHandInventory.set(0, token(7, "same"));
        Slot target = upgradeSlot(true);
        target.putStack(token(2, "same"));

        assertEquals(indices(40), exchangeWithoutOverflow(inventory, target));
        assertStack(token(4, "same"), target.getStack());
        assertStack(token(5, "same"), inventory.offHandInventory.get(0));
        assertTrue(inventory.mainInventory.stream().allMatch(ItemStack::isEmpty));
    }

    @Test public void aFullInventoryTossesOneExactTaggedStackEvenIfSwapIsPressedAgain() {
        InventoryPlayer inventory = fullInventory();
        inventory.offHandInventory.set(0, token(7, "hand"));
        Slot target = upgradeSlot(true);
        ItemStack installed = token(2, "old");
        target.putStack(installed);
        List<ItemStack> drops = new ArrayList<>();

        assertEquals(indices(40), exchangeOffhand(inventory, target, drops::add));
        assertEquals(1, drops.size());
        assertNotSame(installed, drops.get(0));
        assertStack(token(2, "old"), drops.get(0));
        assertStack(token(4, "hand"), target.getStack());
        assertStack(token(3, "hand"), inventory.offHandInventory.get(0));
        assertFiller(inventory, 0);

        // A separate native action is resolved from the new authoritative stacks, not the old click.
        assertEquals(indices(40), exchangeOffhand(inventory, target, drops::add));
        assertEquals(1, drops.size());
        assertStack(token(2, "old"), drops.get(0));
        assertStack(token(3, "hand"), target.getStack());
        assertStack(token(4, "hand"), inventory.offHandInventory.get(0));
    }

    @Test public void partialSpaceStowsWhatFitsAndTossesOnlyTheRemainder() {
        InventoryPlayer inventory = fullInventory();
        inventory.mainInventory.set(0, token(63, "old"));
        inventory.offHandInventory.set(0, token(7, "hand"));
        Slot target = upgradeSlot(true);
        target.putStack(token(2, "old"));
        List<ItemStack> drops = new ArrayList<>();

        assertEquals(indices(0, 40), exchangeOffhand(inventory, target, drops::add));
        assertEquals(1, drops.size());
        assertStack(token(1, "old"), drops.get(0));
        assertStack(token(64, "old"), inventory.mainInventory.get(0));
        assertStack(token(4, "hand"), target.getStack());
        assertStack(token(3, "hand"), inventory.offHandInventory.get(0));
        assertFiller(inventory, 1);
    }

    @Test public void aRefusedTossLeavesEvenThePartiallyStagedMergeUntouched() {
        InventoryPlayer inventory = fullInventory();
        ItemStack oldMerge = token(63, "old");
        inventory.mainInventory.set(0, oldMerge);
        inventory.offHandInventory.set(0, token(7, "hand"));
        Slot target = upgradeSlot(true);
        target.putStack(token(2, "old"));
        List<ItemStack> attempts = new ArrayList<>();

        assertNull(exchangeOffhand(inventory, target, overflow -> {
            attempts.add(overflow);
            return false;
        }));
        assertEquals(1, attempts.size());
        assertStack(token(1, "old"), attempts.get(0));
        assertStack(token(2, "old"), target.getStack());
        assertStack(token(7, "hand"), inventory.offHandInventory.get(0));
        assertSame(oldMerge, inventory.mainInventory.get(0));
        assertStack(token(63, "old"), oldMerge);
        assertFiller(inventory, 1);
    }

    private static BitSet exchangeWithoutOverflow(InventoryPlayer inventory, Slot target) {
        return exchangeOffhand(inventory, target, overflow -> {
            fail("unexpected toss: " + overflow);
            return false;
        });
    }

    private static InventoryPlayer fullInventory() {
        InventoryPlayer inventory = new InventoryPlayer(null);
        for (int i = 0; i < inventory.mainInventory.size(); ++i) {
            inventory.mainInventory.set(i, new ItemStack(Items.STICK, 64));
        }
        return inventory;
    }

    private static void assertFiller(InventoryPlayer inventory, int start) {
        for (int i = start; i < inventory.mainInventory.size(); ++i) {
            assertStack(new ItemStack(Items.STICK, 64), inventory.mainInventory.get(i));
        }
    }

    private static Slot upgradeSlot(boolean mayTake) {
        return new Slot(new InventoryBasic("upgrade", false, 1), 0, 0, 0) {
            @Override public boolean isItemValid(ItemStack stack) { return stack.getItem() == Items.IRON_INGOT; }
            @Override public int getSlotStackLimit() { return 4; }
            @Override public boolean canTakeStack(EntityPlayer player) { return mayTake; }
        };
    }

    private static ItemStack token(int count, String marker) {
        ItemStack stack = new ItemStack(Items.IRON_INGOT, count);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("Witness", marker);
        tag.setIntArray("WitnessPayload", new int[] {39, -2, 40});
        stack.setTagCompound(tag);
        return stack;
    }

    private static BitSet indices(int... indices) {
        BitSet bits = new BitSet();
        for (int index : indices) bits.set(index);
        return bits;
    }

    private static void assertStack(ItemStack expected, ItemStack actual) {
        assertTrue(expected + " != " + actual, ItemStack.areItemStacksEqual(expected, actual));
    }
}
