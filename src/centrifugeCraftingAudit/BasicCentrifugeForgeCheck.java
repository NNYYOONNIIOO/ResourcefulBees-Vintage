import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.common.crafting.CraftingHelper;
import net.minecraftforge.common.crafting.JsonContext;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.oredict.OreDictionary;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.zip.ZipFile;

/** Plain JVM using cached mapped Forge: no FML launch, world, or FFD coremod. */
public final class BasicCentrifugeForgeCheck {
    private static final String MOD = "resourcefulbees";
    private static final String RECIPES = "assets/" + MOD + "/recipes/";
    private static final String BASIC = "crafting/basic_centrifuge";
    private static final String CLASSIC = "centrifuge";

    public static void main(String[] args) throws Exception {
        require(args.length == 2, "expected <R56 jar> <staged basic recipe JSON>");
        Bootstrap.register();
        CraftingHelper.init();

        // Register named fixtures; the shipped WaxContent/FFD registration is not run here.
        Item centrifuge = fixture(MOD + ":centrifuge");
        ItemStack ordinaryComb = new ItemStack(fixture("farmers_future_delight:honeycomb"));
        ItemStack coalComb = new ItemStack(fixture(MOD + ":coal_honeycomb"));
        ItemStack combBlock = new ItemStack(fixture("farmers_future_delight:honeycomb_block"));
        ItemStack machine = new ItemStack(fixture(MOD + ":waxed_machine_block"));
        ItemStack slab = new ItemStack(fixture(MOD + ":waxed_slab"));
        ItemStack iron = new ItemStack(Items.IRON_INGOT);
        ItemStack redstone = new ItemStack(Blocks.REDSTONE_BLOCK);
        OreDictionary.registerOre("itemHoneycomb", ordinaryComb);
        OreDictionary.registerOre("itemHoneycomb", coalComb);
        OreDictionary.registerOre("blockHoneycomb", combBlock);

        IRecipe classic;
        try (ZipFile r56 = new ZipFile(args[0])) {
            require(r56.getEntry(RECIPES + BASIC + ".json") == null, "R56 already contains the basic recipe");
            require(r56.getEntry(RECIPES + CLASSIC + ".json") != null, "R56 is missing the classic recipe");
            try (Reader data = new InputStreamReader(r56.getInputStream(r56.getEntry(RECIPES + CLASSIC + ".json")),
                    StandardCharsets.UTF_8)) {
                classic = registerRecipe(CLASSIC, data);
            }
        }
        InventoryCrafting basicGrid = grid(iron, ordinaryComb, iron, iron, machine, iron, slab, slab, slab);
        InventoryCrafting classicGrid = grid(machine, combBlock, machine, combBlock, redstone, combBlock,
                machine, combBlock, machine);
        expect("r56-basic-absent", basicGrid, null, centrifuge);
        expect("r56-classic", classicGrid, classic, centrifuge);

        IRecipe basic;
        try (Reader data = Files.newBufferedReader(Paths.get(args[1]), StandardCharsets.UTF_8)) {
            basic = registerRecipe(BASIC, data);
        }
        expect("candidate-ordinary-comb", basicGrid, basic, centrifuge);
        basicGrid.setInventorySlotContents(1, coalComb.copy());
        expect("candidate-rb-comb", basicGrid, basic, centrifuge);
        basicGrid.setInventorySlotContents(0, ItemStack.EMPTY);
        expect("candidate-missing-iron", basicGrid, null, centrifuge);
        basicGrid.setInventorySlotContents(0, iron.copy());
        basicGrid.setInventorySlotContents(1, combBlock.copy());
        expect("candidate-rejects-comb-block", basicGrid, null, centrifuge);
        basicGrid.setInventorySlotContents(1, ordinaryComb.copy());
        basicGrid.setInventorySlotContents(8, new ItemStack(Blocks.WOODEN_SLAB));
        expect("candidate-rejects-vanilla-slab", basicGrid, null, centrifuge);
        expect("candidate-classic-retained", classicGrid, classic, centrifuge);
    }

    private static Item fixture(String id) {
        Item item = new Item().setRegistryName(new ResourceLocation(id));
        ForgeRegistries.ITEMS.register(item);
        return item;
    }

    private static IRecipe registerRecipe(String path, Reader data) {
        JsonObject json = new JsonParser().parse(data).getAsJsonObject();
        IRecipe recipe = CraftingHelper.getRecipe(json, new JsonContext(MOD));
        ForgeRegistries.RECIPES.register(recipe.setRegistryName(new ResourceLocation(MOD, path)));
        return recipe;
    }

    private static InventoryCrafting grid(ItemStack... stacks) {
        InventoryCrafting matrix = new InventoryCrafting(new Container() {
            @Override public boolean canInteractWith(EntityPlayer player) { return true; }
        }, 3, 3);
        for (int i = 0; i < stacks.length; i++) matrix.setInventorySlotContents(i, stacks[i].copy());
        return matrix;
    }

    private static void expect(String scene, InventoryCrafting matrix, IRecipe recipe, Item expectedItem) {
        IRecipe found = CraftingManager.findMatchingRecipe(matrix, null);
        ItemStack output = CraftingManager.findMatchingResult(matrix, null);
        require(found == recipe, scene + ": unexpected recipe " + (found == null ? "none" : found.getRegistryName()));
        require(recipe == null ? output.isEmpty() : output.getItem() == expectedItem && output.getCount() == 1,
                scene + ": unexpected output " + output);
        System.out.println("PASS " + scene + " " + (found == null ? "none" : found.getRegistryName()) +
                " count=" + (output.isEmpty() ? 0 : output.getCount()));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
