package com.teamresourceful.resourcefulbees.breeder;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.IContainerListener;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.NonNullList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.items.ItemHandlerHelper;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Reader;
import java.lang.reflect.Constructor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.List;

/** Actual R60 code (translated to MCP for this offline harness). No server, chunks or game launch. */
public final class ForgeCases {
    private static final String REPAIR = "minecraft:repair_cost";
    private static final BlockPos POS = new BlockPos(2, 64, 2);
    private static final ResourceLocation RECIPE = new ResourceLocation("rboutputaudit", "cycle");

    public static void main(String[] args) throws Exception {
        boolean red = "r60".equals(args[1]);
        require(red || "candidate".equals(args[1]), "unknown mode");
        Path port = Paths.get(args[2]).toRealPath();
        require(origin(TileBreeder.class).equals(port) && origin(LegacyStackTemplate.class).equals(port)
                && origin(BreederItemComponents.class).equals(red ? port : Paths.get(args[3]).toRealPath()),
                "wrong frozen R60 class origin or proposed overlay");
        Bootstrap.register();
        BreederContent.registerTile();
        final JsonObject recipe;
        try (Reader stream = Files.newBufferedReader(Paths.get(args[0]))) {
            recipe = new JsonParser().parse(stream).getAsJsonObject();
        }
        ItemStack zero = LegacyStackTemplate.read(right(recipe)).requireStack();
        require(zero.getRepairCost() == 0 && zero.hasTagCompound() == red
                && ItemHandlerHelper.canItemStacksStack(zero, new ItemStack(Items.GLASS_BOTTLE)) == !red,
                "default repair-cost merge identity");

        TileBreeder fits = seed(recipe, 62);
        StackObserver fitsMenu = new StackObserver(fits);
        ItemStack[] initial = stacks(fits);
        tick(fits, 99);
        expect(fits, fitsMenu, initial, 99);
        tick(fits, 1);
        ItemStack[] result = red ? initial : committed(initial, false);
        expect(fits, fitsMenu, result, 0);
        TileBreeder saved = reopen(fits);
        StackObserver savedMenu = new StackObserver(saved);
        expect(saved, savedMenu, result, 0);
        tick(saved, 1);
        expect(saved, savedMenu, result, 1);
        System.out.println("FORGE " + args[1] + " zero-cost-fits " + summary(saved) + " nbt=exact listener=exact");

        JsonObject plain = copy(recipe);
        right(plain).remove("components");
        TileBreeder first = seed(plain, 63);
        StackObserver firstMenu = new StackObserver(first);
        ItemStack[] blocked = stacks(first);
        tick(first, 100);
        expect(first, firstMenu, blocked, 0);
        TileBreeder again = reopen(first);
        StackObserver againMenu = new StackObserver(again);
        expect(again, againMenu, blocked, 0);
        require(ItemStack.areItemStacksEqual(againMenu.source.getSlot(28).decrStackSize(64), blocked[28]), "remove full filler via menu slot");
        blocked[28] = ItemStack.EMPTY;
        expect(again, againMenu, blocked, 0); // Output withdrawal alone does not retry.
        tick(again, 99);
        expect(again, againMenu, blocked, 99);
        tick(again, 1);
        ItemStack[] after = committed(blocked, true);
        expect(again, againMenu, after, 0);
        TileBreeder afterSave = reopen(again);
        StackObserver afterMenu = new StackObserver(afterSave);
        expect(afterSave, afterMenu, after, 0);
        tick(afterSave, 1);
        expect(afterSave, afterMenu, after, 1);
        System.out.println("FORGE " + args[1] + " true-partial rollback=29/29 recovery " + summary(afterSave) + " nbt=exact listener=exact");

        JsonObject positive = copy(recipe);
        right(positive).getAsJsonObject("components").addProperty(REPAIR, 5);
        ItemStack five = LegacyStackTemplate.read(right(positive)).requireStack();
        require(five.getRepairCost() == 5 && !ItemHandlerHelper.canItemStacksStack(five, new ItemStack(Items.GLASS_BOTTLE)), "positive cost must not merge");
        TileBreeder distinct = seed(positive, 62);
        StackObserver distinctMenu = new StackObserver(distinct);
        ItemStack[] untouched = stacks(distinct);
        tick(distinct, 100);
        expect(distinct, distinctMenu, untouched, 0);
        System.out.println("FORGE " + args[1] + " positive-cost rolls back slots=29/29");
        componentEdges(right(recipe), red);
        System.out.println("FORGE " + args[1] + " components removal=rejected unbreakable=present wear/name/custom_data=kept");
    }

    private static void componentEdges(JsonObject template, boolean red) {
        JsonObject removal = copy(template);
        removal.getAsJsonObject("components").remove(REPAIR);
        removal.getAsJsonObject("components").add("!" + REPAIR, new JsonObject());
        try {
            LegacyStackTemplate.read(removal).requireStack();
            throw new AssertionError("explicit component removal was silently accepted");
        } catch (IllegalArgumentException heldBoundary) {
            require(heldBoundary.getMessage().equals("Unsupported item component removal !" + REPAIR),
                    "explicit removal rejected for the wrong reason");
        }

        JsonObject decorated = copy(template);
        decorated.addProperty("id", "minecraft:iron_pickaxe");
        JsonObject components = decorated.getAsJsonObject("components");
        components.add("minecraft:unbreakable", new JsonObject());
        components.addProperty("minecraft:damage", 7);
        JsonObject customData = new JsonObject();
        customData.addProperty("RepairCost", 17);
        customData.addProperty("label", "stay");
        components.add("minecraft:custom_data", customData);
        ItemStack withZeroFirst = LegacyStackTemplate.read(decorated).requireStack();
        components.remove(REPAIR);
        ItemStack atDefault = LegacyStackTemplate.read(decorated).requireStack();
        components.addProperty(REPAIR, 0);
        ItemStack withZeroLast = LegacyStackTemplate.read(decorated).requireStack();
        NBTTagCompound tag = withZeroLast.getTagCompound();
        NBTTagCompound expected = atDefault.getTagCompound().copy();
        if (red) expected.setInteger("RepairCost", 0);
        require(ItemStack.areItemStacksEqual(withZeroFirst, withZeroLast) && tag.equals(expected)
                && withZeroLast.getItemDamage() == 7 && withZeroLast.getRepairCost() == 0
                && tag.hasKey("Unbreakable", 1) && tag.getByte("Unbreakable") == 1
                && tag.getCompoundTag("minecraft:custom_data").getInteger("RepairCost") == 17
                && tag.getCompoundTag("minecraft:custom_data").getString("label").equals("stay"), "coexisting fields or patch order changed");

        // Exercise the pre-existing root key branches directly, without editing any saved stack.
        ItemStack named = atDefault.copy().setStackDisplayName("stay");
        expected = named.getTagCompound().copy();
        named.setRepairCost(5);
        ItemStack onlyCost = new ItemStack(Items.GLASS_BOTTLE);
        onlyCost.setRepairCost(5);
        BreederItemComponents.apply(named, template.getAsJsonObject("components"), "resourcefulbees:jar_bee");
        BreederItemComponents.apply(onlyCost, template.getAsJsonObject("components"), "resourcefulbees:jar_bee");
        if (red) expected.setInteger("RepairCost", 0);
        require(named.getTagCompound().equals(expected) && named.getDisplayName().equals("stay")
                && named.getRepairCost() == 0 && onlyCost.getRepairCost() == 0 && onlyCost.hasTagCompound() == red,
                "zero replaces only the root cost key and never discards other tags");
        ItemStack oldTagged = new ItemStack(Items.GLASS_BOTTLE);
        oldTagged.setRepairCost(0);
        require(!ItemHandlerHelper.canItemStacksStack(oldTagged, new ItemStack(Items.GLASS_BOTTLE)),
                "the change must not migrate old stacks or weaken ordinary tag-sensitive merging");
    }

    private static TileBreeder seed(JsonObject recipe, int bottles) throws Exception {
        // Use the real decoder and publish a one-recipe snapshot, without loading the bundled bee pack.
        Constructor<BreederRecipes.Snapshot> factory = BreederRecipes.Snapshot.class.getDeclaredConstructor(List.class);
        factory.setAccessible(true);
        BreederRecipes.publish(factory.newInstance(Collections.singletonList(BreederRecipeData.decode(RECIPE, recipe))));
        TileBreeder tile = new TileBreeder();
        new FixtureWorld().attach(tile);
        tile.items().setStackInSlot(1, new ItemStack(Items.COAL));
        tile.items().setStackInSlot(2, new ItemStack(Items.PAPER, 5));
        tile.items().setStackInSlot(3, new ItemStack(Items.CLAY_BALL));
        tile.items().setStackInSlot(4, new ItemStack(Items.FLINT, 6));
        tile.items().setStackInSlot(5, new ItemStack(Items.PRISMARINE_SHARD, 3));
        tile.items().setStackInSlot(11, new ItemStack(Items.DIAMOND, 63));
        tile.items().setStackInSlot(12, new ItemStack(Items.IRON_INGOT, 62));
        tile.items().setStackInSlot(13, new ItemStack(Items.GLASS_BOTTLE, bottles));
        for (int i = 14; i < 29; i++) tile.items().setStackInSlot(i, new ItemStack(Blocks.COBBLESTONE, 64));
        return tile;
    }

    private static TileBreeder reopen(TileBreeder original) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(original.writeToNBT(new NBTTagCompound()), bytes);
        NBTTagCompound saved = CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray()));
        FixtureWorld world = new FixtureWorld();
        TileEntity restored = TileEntity.create(world, saved);
        require(restored instanceof TileBreeder && restored != original, "vanilla NBT reopened a different or no tile type");
        TileBreeder breeder = (TileBreeder) restored;
        world.attach(breeder);
        require(original.inventoryTag().equals(saved.getCompoundTag("Items")) && breeder.inventoryTag().equals(original.inventoryTag()), "inventory NBT round-trip");
        require(original.elapsed(0) == breeder.elapsed(0) && original.end(0) == breeder.end(0), "timer NBT round-trip");
        return breeder;
    }

    private static ItemStack[] committed(ItemStack[] initial, boolean splitRight) {
        ItemStack[] after = initial.clone();
        after[2] = new ItemStack(Items.PAPER, 3);
        after[4] = new ItemStack(Items.FLINT, 4);
        after[5] = new ItemStack(Items.PRISMARINE_SHARD, 2);
        after[11] = new ItemStack(Items.DIAMOND, 64);
        after[12] = new ItemStack(Items.IRON_INGOT, 64);
        after[13] = new ItemStack(Items.GLASS_BOTTLE, 64);
        if (splitRight) after[28] = new ItemStack(Items.GLASS_BOTTLE);
        return after;
    }

    private static void expect(TileBreeder tile, StackObserver observer, ItemStack[] expected, int elapsed) {
        observer.source.detectAndSendChanges();
        for (int i = 0; i < 29; i++) {
            require(ItemStack.areItemStacksEqual(expected[i], tile.items().getStackInSlot(i)), "live inventory slot " + i + " at " + elapsed);
            require(ItemStack.areItemStacksEqual(expected[i], observer.stacks[i]), "listener inventory slot " + i + " at " + elapsed);
        }
        require(tile.elapsed(0) == elapsed && tile.end(0) == 100 && tile.elapsed(1) == 0 && tile.end(1) == 0
                && observer.sink.elapsed(0) == elapsed && observer.sink.end(0) == 100
                && observer.sink.elapsed(1) == 0 && observer.sink.end(1) == 0, "timer or listener reached wrong boundary");
    }

    private static ItemStack[] stacks(TileBreeder tile) {
        ItemStack[] copy = new ItemStack[29];
        for (int i = 0; i < copy.length; i++) copy[i] = tile.items().getStackInSlot(i).copy();
        return copy;
    }

    private static String summary(TileBreeder tile) {
        int[] counts = new int[29];
        for (int i : new int[] {2, 4, 5, 11, 12, 13, 28}) counts[i] = tile.items().getStackInSlot(i).getCount();
        return "feeds/extra=" + counts[2] + "/" + counts[4] + "/" + counts[5] + " outputs=" + counts[11] + "/" + counts[12] + "/" + counts[13] + "/" + counts[28];
    }

    private static Path origin(Class<?> cls) throws Exception {
        return Paths.get(cls.getProtectionDomain().getCodeSource().getLocation().toURI()).toRealPath();
    }

    private static JsonObject right(JsonObject data) { return data.getAsJsonObject("parent2").getAsJsonObject("returnItem"); }
    private static JsonObject copy(JsonObject data) { return new JsonParser().parse(data.toString()).getAsJsonObject(); }
    private static void tick(TileBreeder tile, int n) { for (int i = 0; i < n; i++) tile.update(); }
    private static void require(boolean ok, String problem) { if (!ok) throw new AssertionError(problem); }

    private static final class StackObserver implements IContainerListener {
        final ContainerBreeder source;
        final ContainerBreeder sink;
        final ItemStack[] stacks = new ItemStack[29];
        StackObserver(TileBreeder tile) {
            source = new ContainerBreeder(new InventoryPlayer(null), tile);
            sink = new ContainerBreeder(new InventoryPlayer(null), tile);
            source.addListener(this);
        }
        @Override public void sendAllContents(Container menu, NonNullList<ItemStack> items) {
            for (int i = 0; i < stacks.length; i++) stacks[i] = items.get(i).copy();
        }
        @Override public void sendSlotContents(Container menu, int slot, ItemStack stack) {
            if (slot < stacks.length) stacks[slot] = stack.copy();
        }
        @Override public void sendWindowProperty(Container menu, int id, int data) { sink.updateProgressBar(id, (short) data); }
        @Override public void sendAllWindowProperties(Container menu, IInventory inventory) { throw new AssertionError("not a breeder property path"); }
    }

    private static final class FixtureWorld extends World {
        private TileBreeder machine;
        FixtureWorld() {
            super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "offline-breeder"),
                    new WorldProviderSurface(), new Profiler(), false);
            rand.setSeed(0L);
        }
        void attach(TileBreeder tile) { machine = tile; tile.setWorld(this); tile.setPos(POS); }
        @Override public TileEntity getTileEntity(BlockPos pos) { return POS.equals(pos) ? machine : null; }
        @Override public IBlockState getBlockState(BlockPos pos) { return POS.equals(pos) ? BreederContent.BREEDER.getDefaultState() : Blocks.AIR.getDefaultState(); }
        @Override public void markChunkDirty(BlockPos pos, TileEntity tile) { }
        @Override public void updateComparatorOutputLevel(BlockPos pos, Block block) { }
        @Override protected IChunkProvider createChunkProvider() { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return true; }
    }
}
