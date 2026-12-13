package com.teamresourceful.resourcefulbees.breeder;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.chunk.IChunkProvider;

import java.util.UUID;

/** Native Forge 2859 container clicks in memory: no ticking, saved level, renderer or game launch. */
public final class QuickMoveCases {
    private static final int FIRST_MAIN = 29, FIRST_HOTBAR = 56, LAST_HOTBAR = 64;

    public static void main(String[] args) {
        if (args.length != 1 || !(args[0].equals("baseline") || args[0].equals("candidate"))) {
            throw new IllegalArgumentException("Expected baseline/candidate");
        }
        Bootstrap.register();
        boolean baseline = args[0].equals("baseline");
        layout();
        blocked(FIRST_MAIN, FIRST_HOTBAR, baseline);
        blocked(FIRST_HOTBAR, FIRST_MAIN, baseline);
        fits();
        partial(baseline);
        output();
        System.out.println("BREEDER_QUICK_MOVE " + args[0] + " PASS (layout + 5 native QUICK_MOVE cases)");
    }

    private static void layout() {
        Scenario s = new Scenario();
        check(s.menu.inventorySlots.size() == 65, "29 machine slots + 36 player slots");
        s.position(0, 6, 18);
        check(s.menu.getSlot(0).getSlotStackLimit() == 8, "upgrade limit");
        check(s.menu.getSlot(0).isItemValid(new ItemStack(BreederContent.TIME_UPGRADE)), "upgrade allowed");
        check(!s.menu.getSlot(0).isItemValid(new ItemStack(Items.DIAMOND)), "diamond is not an upgrade");
        for (int i = 1; i < 11; i++) s.position(i, 30 + (i - 1) % 5 * 36, 18 + (i - 1) / 5 * 20);
        for (int i = 11; i < 29; i++) {
            s.position(i, 30 + (i - 11) % 9 * 18, 58 + (i - 11) / 9 * 18);
            check(!s.menu.getSlot(i).isItemValid(new ItemStack(Items.DIAMOND)), "output refuses insertion " + i);
        }
        for (int i = FIRST_MAIN; i < FIRST_HOTBAR; i++) s.position(i, 30 + (i - FIRST_MAIN) % 9 * 18, 106 + (i - FIRST_MAIN) / 9 * 18);
        for (int i = FIRST_HOTBAR; i <= LAST_HOTBAR; i++) s.position(i, 30 + (i - FIRST_HOTBAR) * 18, 164);
    }

    private static void blocked(int source, int other, boolean baseline) {
        Scenario s = new Scenario();
        s.fillInputs();
        s.seed(source, Items.DIAMOND, 7);
        ItemStack[] expected = s.snapshot();
        if (baseline) {
            expected[other] = expected[source];
            expected[source] = ItemStack.EMPTY;
        }
        String name = source == FIRST_MAIN ? "blocked-main" : "blocked-hotbar";
        s.clickAndCheck(source, expected, name);
        System.out.println(name + (baseline ? " rerouted" : " unchanged"));
    }

    private static void fits() {
        Scenario s = new Scenario();
        s.fillInputs();
        s.tile.items().setStackInSlot(10, ItemStack.EMPTY);
        s.seed(FIRST_MAIN, Items.DIAMOND, 7);
        ItemStack[] expected = s.snapshot();
        expected[10] = expected[FIRST_MAIN];
        expected[FIRST_MAIN] = ItemStack.EMPTY;
        s.clickAndCheck(FIRST_MAIN, expected, "fits-input");
        System.out.println("fits-input 7 moved to row 2 / slot 10");
    }

    private static void partial(boolean baseline) {
        Scenario s = new Scenario();
        s.fillInputs();
        s.seed(10, Items.DIAMOND, 62);
        s.seed(FIRST_MAIN, Items.DIAMOND, 7);
        ItemStack[] expected = s.snapshot();
        expected[10] = new ItemStack(Items.DIAMOND, 64);
        expected[FIRST_MAIN] = baseline ? ItemStack.EMPTY : new ItemStack(Items.DIAMOND, 5);
        if (baseline) expected[FIRST_HOTBAR] = new ItemStack(Items.DIAMOND, 5);
        s.clickAndCheck(FIRST_MAIN, expected, "partial-input");
        System.out.println("partial-input 2 moved; remaining 5 " + (baseline ? "rerouted on retry" : "stay at source"));
    }

    private static void output() {
        Scenario s = new Scenario();
        s.seed(28, Items.IRON_INGOT, 3);
        ItemStack[] expected = s.snapshot();
        expected[LAST_HOTBAR] = expected[28];
        expected[28] = ItemStack.EMPTY;
        s.clickAndCheck(28, expected, "output-extraction");
        System.out.println("output-extraction 3 moved to final hotbar slot");
    }

    private static final class Scenario {
        final World world = new MenuWorld();
        final EntityPlayer player = new MenuPlayer(world);
        final TileBreeder tile = new TileBreeder();
        final ContainerBreeder menu = new ContainerBreeder(player.inventory, tile);

        Scenario() {
            tile.setWorld(world);
            player.openContainer = menu;
        }

        void position(int index, int x, int y) {
            Slot slot = menu.getSlot(index);
            check(slot.slotNumber == index && slot.xPos == x && slot.yPos == y, "layout slot " + index);
        }

        void fillInputs() {
            for (int i = 1; i < 11; i++) seed(i, Items.BRICK, 64);
        }

        void seed(int index, Item item, int count) {
            ItemStack stack = new ItemStack(item, count);
            if (index < FIRST_MAIN) tile.items().setStackInSlot(index, stack);
            else player.inventory.setInventorySlotContents(index < FIRST_HOTBAR ? index - FIRST_MAIN + 9 : index - FIRST_HOTBAR, stack);
        }

        ItemStack[] snapshot() {
            ItemStack[] result = new ItemStack[menu.inventorySlots.size()];
            for (int i = 0; i < result.length; i++) result[i] = menu.getSlot(i).getStack().copy();
            return result;
        }

        void clickAndCheck(int source, ItemStack[] expected, String label) {
            menu.slotClick(source, 0, ClickType.QUICK_MOVE, player);
            for (int i = 0; i < expected.length; i++) {
                ItemStack actual = menu.getSlot(i).getStack();
                check(ItemStack.areItemStacksEqual(expected[i], actual), label + " slot " + i + ": expected " + expected[i] + ", got " + actual);
            }
            check(player.inventory.getItemStack().isEmpty(), label + " cursor moved");
        }
    }

    // Only gives the menu a player and item slots; do not attach chunks, tick, connect or save.
    private static final class MenuWorld extends World {
        MenuWorld() { super(null, null, new WorldProviderSurface(), new Profiler(), true); }
        @Override public BlockPos getSpawnPoint() { return BlockPos.ORIGIN; }
        @Override protected IChunkProvider createChunkProvider() { throw new AssertionError("No chunks in menu fixture"); }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
    }

    private static final class MenuPlayer extends EntityPlayer {
        MenuPlayer(World world) { super(world, new GameProfile(new UUID(0, 1), "BreederMenuFixture")); }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
