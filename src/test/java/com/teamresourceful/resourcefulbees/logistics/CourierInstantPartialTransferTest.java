package com.teamresourceful.resourcefulbees.logistics;

import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Filter;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.FilterMode;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer.Result;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer.Status;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.energy.EnergyStorage;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidTank;
import net.minecraftforge.items.ItemStackHandler;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class CourierInstantPartialTransferTest {
    @BeforeClass public static void bootstrapMinecraft() { Bootstrap.register(); }

    @Test public void itemPartialOfferDoesNotOverdrawAnOutputOnlySource() {
        ItemStackHandler source = outputOnlyItems(2);
        source.setStackInSlot(0, new ItemStack(Items.EMERALD, 6));
        source.setStackInSlot(1, taggedCharcoal(24));
        ItemStackHandler receiver = new LimitedItemReceiver() {
            @Override int accepted(ItemStack stack, boolean simulate) {
                return negotiate(stack.getCount(), 4);
            }
        };

        Result result = CourierTransfer.items(source, receiver, 16, only(Items.COAL.getRegistryName()));

        assertEquals(Status.PARTIAL, result.status);
        assertEquals(4, result.moved);
        assertEquals(6, source.getStackInSlot(0).getCount());
        assertEquals("source must only lose the deliverable four (escrow " + result.recoverItems().getCount() + ")", 20, source.getStackInSlot(1).getCount());
        assertTrue(ItemStack.areItemStacksEqual(taggedCharcoal(4), receiver.getStackInSlot(0)));
        assertFalse(result.needsRecovery());
    }

    @Test public void itemRouteSkipsAnAllowedVariantWithNoAgreedAmount() {
        ItemStackHandler source = outputOnlyItems(3);
        source.setStackInSlot(0, new ItemStack(Items.EMERALD, 24));
        source.setStackInSlot(1, taggedCharcoal(24));
        source.setStackInSlot(2, new ItemStack(Items.COAL, 24));
        ItemStackHandler receiver = new LimitedItemReceiver() {
            @Override int accepted(ItemStack stack, boolean simulate) {
                if (!stack.hasTagCompound()) return stack.getCount();
                return stack.getCount() >= 16 ? 8 : 0;
            }
        };

        Result result = CourierTransfer.items(source, receiver, 16, only(Items.COAL.getRegistryName()));

        assertEquals("receiver rejected the reduced offer; skip that variant, not escrow " + result.recoverItems().getCount(),
                Status.SUCCESS, result.status);
        assertEquals(16, result.moved);
        assertEquals(24, source.getStackInSlot(0).getCount());
        assertEquals(24, source.getStackInSlot(1).getCount());
        assertEquals(8, source.getStackInSlot(2).getCount());
        assertTrue(ItemStack.areItemStacksEqual(new ItemStack(Items.COAL, 16), receiver.getStackInSlot(0)));
        assertFalse(result.needsRecovery());
    }

    @Test public void fluidPartialOfferDoesNotOverdrawADrainOnlyTank() {
        FluidStack water = new FluidStack(FluidRegistry.WATER, 1_500, marker());
        FluidTank source = new FluidTank(water, 2_000);
        source.setCanFill(false);
        FluidTank receiver = new FluidTank(2_000) {
            @Override public int fill(FluidStack stack, boolean commit) {
                return super.fill(new FluidStack(stack, negotiate(stack.amount, 250)), commit);
            }
        };

        Result result = CourierTransfer.fluids(source, receiver, 1_000, only(new ResourceLocation("minecraft:water")));

        assertEquals(Status.PARTIAL, result.status);
        assertEquals(250, result.moved);
        assertEquals("source must only lose the deliverable 250 mB (escrow "
                + (result.needsRecovery() ? result.recoverFluid().amount : 0) + ")", 1_250, source.getFluidAmount());
        assertEquals(250, receiver.getFluidAmount());
        assertTrue(water.isFluidEqual(receiver.getFluid()));
        assertFalse(result.needsRecovery());
    }

    @Test public void energyPartialOfferDoesNotOverdrawAnOutputOnlyStore() {
        EnergyStorage source = new EnergyStorage(2_000, 0, 1_000, 1_500);
        EnergyStorage receiver = new EnergyStorage(2_000) {
            @Override public int receiveEnergy(int amount, boolean simulate) {
                return super.receiveEnergy(negotiate(amount, 250), simulate);
            }
        };

        Result result = CourierTransfer.energy(source, receiver, 1_000);

        assertEquals(Status.PARTIAL, result.status);
        assertEquals(250, result.moved);
        assertEquals("source must only lose the deliverable 250 FE (escrow " + result.recoverEnergy() + ")", 1_250, source.getEnergyStored());
        assertEquals(250, receiver.getEnergyStored());
        assertFalse(result.needsRecovery());
    }

    @Test public void energyStopsWhenNeitherDonorAttemptAgrees() {
        EnergyStorage source = new EnergyStorage(2_000, 0, 1_000, 1_500);
        EnergyStorage receiver = new EnergyStorage(2_000) {
            @Override public int receiveEnergy(int amount, boolean simulate) {
                return super.receiveEnergy(amount / 2, simulate);
            }
        };

        Result result = CourierTransfer.energy(source, receiver, 1_000);

        assertEquals("neither agreement attempt can commit (moved " + result.moved + ", escrow " + result.recoverEnergy() + ")",
                Status.DESTINATION_FULL, result.status);
        assertEquals(0, result.moved);
        assertEquals(1_500, source.getEnergyStored());
        assertEquals(0, receiver.getEnergyStored());
        assertFalse(result.needsRecovery());
    }

    @Test public void aFullyAcceptedSmallerExtractionKeepsItsOriginalRequest() {
        ItemStackHandler source = new ItemStackHandler(1) {
            @Override public ItemStack extractItem(int slot, int amount, boolean simulate) {
                return amount == 16 ? super.extractItem(slot, 4, simulate) : ItemStack.EMPTY;
            }
        };
        source.setStackInSlot(0, taggedCharcoal(24));
        ItemStackHandler receiver = new ItemStackHandler(1);

        Result result = CourierTransfer.items(source, receiver, 16, Filter.NONE);

        assertEquals(Status.PARTIAL, result.status);
        assertEquals(4, result.moved);
        assertEquals(20, source.getStackInSlot(0).getCount());
        assertTrue(ItemStack.areItemStacksEqual(taggedCharcoal(4), receiver.getStackInSlot(0)));
        assertFalse(result.needsRecovery());
    }

    @Test public void fluidNegotiationIsBoundedWithoutAnyMutatingAttempt() {
        FluidTank source = new FluidTank(new FluidStack(FluidRegistry.WATER, 4_000), 5_000);
        source.setCanFill(false);
        AtomicInteger probes = new AtomicInteger();
        FluidTank receiver = new FluidTank(5_000) {
            @Override public int fill(FluidStack stack, boolean commit) {
                assertTrue("unbounded fluid negotiation", probes.incrementAndGet() <= 16);
                return super.fill(new FluidStack(stack, stack.amount - 1), commit);
            }
        };

        Result result = CourierTransfer.fluids(source, receiver, 4_000, Filter.NONE);

        assertEquals("no exact amount was agreed within the budget", Status.DESTINATION_FULL, result.status);
        assertEquals(0, result.moved);
        assertEquals(4_000, source.getFluidAmount());
        assertEquals(0, receiver.getFluidAmount());
        assertFalse(result.needsRecovery());
    }

    @Test public void actualCommitDriftStillReturnsTheUnrecoverableRemainder() {
        ItemStackHandler source = outputOnlyItems(1);
        source.setStackInSlot(0, taggedCharcoal(24));
        ItemStackHandler receiver = new LimitedItemReceiver() {
            @Override int accepted(ItemStack stack, boolean simulate) {
                return Math.min(stack.getCount(), simulate ? 8 : 3);
            }
        };

        Result result = CourierTransfer.items(source, receiver, 16, Filter.NONE);

        assertEquals(Status.PARTIAL, result.status);
        assertEquals(3, result.moved);
        assertEquals(16, source.getStackInSlot(0).getCount());
        assertTrue(ItemStack.areItemStacksEqual(taggedCharcoal(3), receiver.getStackInSlot(0)));
        assertTrue(result.needsRecovery());
        assertTrue(ItemStack.areItemStacksEqual(taggedCharcoal(5), result.recoverItems()));
    }

    private abstract static class LimitedItemReceiver extends ItemStackHandler {
        abstract int accepted(ItemStack offer, boolean simulate);

        @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) {
            int allowed = accepted(stack, simulate);
            if (allowed == 0) return stack;
            ItemStack offer = stack.copy();
            offer.setCount(allowed);
            ItemStack rest = stack.copy();
            rest.shrink(allowed - super.insertItem(slot, offer, simulate).getCount());
            return rest.isEmpty() ? ItemStack.EMPTY : rest;
        }
    }

    private static ItemStackHandler outputOnlyItems(int slots) {
        return new ItemStackHandler(slots) {
            @Override public ItemStack insertItem(int slot, ItemStack stack, boolean simulate) { return stack; }
        };
    }

    // Same rule for simulate and commit: larger offers are accepted only in part.
    private static int negotiate(int amount, int wholeLimit) { return amount > wholeLimit ? amount / 2 : amount; }

    private static Filter only(ResourceLocation id) { return new Filter(FilterMode.WHITELIST, Collections.singletonList(id)); }

    private static NBTTagCompound marker() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("r84", "keep-variant");
        return tag;
    }

    private static ItemStack taggedCharcoal(int amount) {
        ItemStack stack = new ItemStack(Items.COAL, amount, 1);
        stack.setTagCompound(marker());
        return stack;
    }
}
