package local.rb112.r91honey;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.block.Block;
import net.minecraft.block.BlockWorkbench;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.SlotCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.item.crafting.ShapelessRecipes;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static local.rb112.r91honey.R91HoneyWorkbenchProbe.need;

/** Only the integrated server thread seeds/cleans the disposable matrix. Never supplies a result or takes one. */
final class NativeWorkbench {
    static final int TRIALS = 10;
    private static final int[][] LAYOUT = {{0, 2, 4, 6, 8}, {7, 5, 3, 1, 0}};
    private static final String FFD_HONEY = "farmers_future_delight:honey_block";
    private final IntegratedServer server;
    private final WorldServer world;
    private final EntityPlayerMP player;
    private final BlockPos pos;
    private final ContainerWorkbench table;
    private final List<Recipe> recipes = new ArrayList<>();
    final JsonObject registry = new JsonObject();
    final int window;
    private JsonObject last;
    private JsonArray craftEvents;
    private int taken;

    NativeWorkbench(IntegratedServer server, UUID owner, Path save) throws IOException {
        this.server = server;
        world = server.getWorld(0);
        player = server.getPlayerList().getPlayerByUUID(owner);
        need(player != null, "missing integrated host player");
        sameHost();
        need(player.openContainer == player.inventoryContainer && player.inventory.isEmpty()
                && player.inventory.getItemStack().isEmpty() && !world.getGameRules().getBoolean("doLimitedCrafting")
                && save.equals(world.getSaveHandler().getWorldDirectory().toPath().toRealPath()),
                "need the designated fresh save, empty survival inventory/cursor and no open container");
        ResourceLocation ffdId = new ResourceLocation(FFD_HONEY);
        Item ffdItem = item(FFD_HONEY);
        need(ffdItem instanceof ItemBlock && ForgeRegistries.BLOCKS.containsKey(ffdId)
                && ((ItemBlock) ffdItem).getBlock() == ForgeRegistries.BLOCKS.getValue(ffdId)
                && Item.getItemFromBlock(((ItemBlock) ffdItem).getBlock()) == ffdItem,
                "ordinary honey output must be the real FFD ItemBlock");
        loadCatalog();
        pos = placeTable();
        player.displayGui(new BlockWorkbench.InterfaceCraftingTable(world, pos));
        need(player.openContainer instanceof ContainerWorkbench, "not a native workbench container");
        table = (ContainerWorkbench) player.openContainer;
        window = table.windowId;
        checkOpen();
        last = state(player, table);
        need(last.equals(emptyState()) && drops() == 0, "workbench fixture was not empty");
    }

    private void loadCatalog() throws IOException {
        Set<Integer> numbers = new HashSet<>();
        try (InputStream raw = NativeWorkbench.class.getResourceAsStream("cases.json")) {
            need(raw != null, "missing private oracle");
            JsonObject catalog = new JsonParser().parse(new InputStreamReader(raw, StandardCharsets.UTF_8)).getAsJsonObject();
            need(catalog.entrySet().size() * 2 == TRIALS, "wrong catalog size");
            for (Map.Entry<String, JsonElement> entry : catalog.entrySet()) {
                Recipe recipe = new Recipe(entry.getKey(), entry.getValue().getAsJsonObject());
                need(numbers.add(recipe.number), "duplicate numeric recipe ID");
                recipes.add(recipe);
                registry.add(recipe.id.toString(), recipe.witness());
            }
        }
    }

    private BlockPos placeTable() {
        BlockPos feet = new BlockPos(player);
        for (EnumFacing face : EnumFacing.HORIZONTALS) {
            BlockPos candidate = feet.offset(face, 2);
            if (world.isBlockLoaded(candidate) && world.getBlockState(candidate).getBlock() == Blocks.AIR
                    && world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(candidate).grow(8)).isEmpty()
                    && world.setBlockState(candidate, Blocks.CRAFTING_TABLE.getDefaultState())) return candidate;
        }
        throw new IllegalStateException("no quiet air position within workbench reach");
    }

    JsonObject seed(int index) {
        checkOpen();
        need(index == taken && craftEvents == null && drops() == 0 && state(player, table).equals(last),
                "foreign input before next trial");
        clear();
        Recipe recipe = recipes.get(index / 2);
        int[] slots = LAYOUT[index % 2];
        for (int i = 0; i < recipe.inputs.size(); i++) table.craftMatrix.setInventorySlotContents(slots[i], recipe.inputs.get(i).copy());
        table.detectAndSendChanges();
        need(table.craftResult.getRecipeUsed() == recipe.registered
                && CraftingManager.findMatchingRecipe(table.craftMatrix, world) == recipe.registered
                && recipe.registered.matches(table.craftMatrix, world)
                && stack(recipe.registered.getCraftingResult(table.craftMatrix)).equals(stack(recipe.output)),
                "native workbench chose a different recipe/result: " + recipe.id);
        JsonArray remainder = new JsonArray();
        for (ItemStack value : CraftingManager.getRemainingItems(table.craftMatrix, world)) remainder.add(stack(value));
        JsonArray expected = emptyGrid();
        for (int i = 0; i < recipe.remainders.size(); ++i) expected.set(slots[i], stack(recipe.remainders.get(i)));
        need(remainder.equals(expected), "registered recipe has incorrect per-slot remainders: " + recipe.id);
        JsonObject before = state(player, table);
        JsonObject expectedBefore = emptyState();
        for (int i = 0; i < recipe.inputs.size(); i++) expectedBefore.getAsJsonArray("grid").set(slots[i], stack(recipe.inputs.get(i)));
        expectedBefore.add("result", stack(recipe.output));
        need(before.equals(expectedBefore), "wrong seeded state: " + recipe.id);
        craftEvents = new JsonArray();
        JsonObject row = new JsonObject();
        row.addProperty("recipe", recipe.id.toString());
        row.add("registered_remainders", remainder);
        row.add("server_before", before);
        JsonObject after = emptyState();
        after.add("grid", expected);
        if (index % 2 == 0) after.add("cursor", stack(recipe.output));
        else after.getAsJsonArray("bag").add(stack(recipe.output));
        row.add("expected_after", after);
        return row;
    }

    void crafted(PlayerEvent.ItemCraftedEvent event) {
        if (event.player == player && event.craftMatrix == table.craftMatrix && server.isCallingFromMinecraftThread() && craftEvents != null) {
            // Capped so a wrong repeating quick-move cannot grow the trace without bound.
            if (craftEvents.size() < 2) craftEvents.add(stack(event.crafting));
        }
    }

    JsonObject readTake(int index, JsonObject expected) {
        checkOpen();
        need(index == taken && craftEvents != null, "read without armed native take");
        JsonElement output = registry.getAsJsonObject(recipes.get(index / 2).id.toString()).get("output");
        need(craftEvents.size() == 1 && craftEvents.get(0).equals(output), "expected one actual server ItemCraftedEvent");
        JsonObject after = state(player, table);
        need(after.equals(expected) && drops() == 0, "wrong server outcome for trial " + index + ": " + after);
        JsonObject proof = new JsonObject();
        proof.add("server_after", after);
        proof.add("craft_events", craftEvents);
        proof.addProperty("item_drops", drops());
        craftEvents = null;
        last = after;
        ++taken;
        return proof;
    }

    JsonObject clean() {
        checkOpen();
        need(taken == TRIALS && craftEvents == null && state(player, table).equals(last) && drops() == 0,
                "unexpected state before cleanup");
        clear();
        JsonObject cleaned = state(player, table);
        need(cleaned.equals(emptyState()), "fixture did not clear");
        return cleaned;
    }

    boolean finish() {
        sameHost();
        if (player.openContainer == table) return false;
        need(player.openContainer == player.inventoryContainer && player.inventory.isEmpty()
                && player.inventory.getItemStack().isEmpty() && drops() == 0 && table.craftMatrix.isEmpty()
                && table.craftResult.isEmpty() && world.getBlockState(pos).getBlock() == Blocks.CRAFTING_TABLE,
                "window did not close cleanly or temporary table was replaced");
        need(world.setBlockToAir(pos) && world.isAirBlock(pos), "temporary workbench was not removed");
        return true;
    }

    private void clear() {
        for (int i = 0; i < 9; ++i) table.craftMatrix.setInventorySlotContents(i, ItemStack.EMPTY);
        player.inventory.clear();
        player.inventory.setItemStack(ItemStack.EMPTY);
        player.updateHeldItem();
        table.detectAndSendChanges();
    }

    private int drops() { return world.getEntitiesWithinAABB(EntityItem.class, new AxisAlignedBB(pos).grow(8)).size(); }

    private void sameHost() {
        need(server.isCallingFromMinecraftThread() && !server.getPublic() && server.getWorld(0) == world
                && player.getServerWorld() == world && server.getPlayerList().getPlayers().size() == 1
                && server.getPlayerList().getPlayerByUUID(player.getUniqueID()) == player
                && player.isEntityAlive() && !player.isCreative() && !player.isSpectator(), "private survival host changed");
    }

    private void checkOpen() {
        sameHost();
        need(player.openContainer == table && window > 0 && table.windowId == window && table.canInteractWith(player)
                && table.inventorySlots.size() == 46 && table.getSlot(0) instanceof SlotCrafting && table.getCanCraft(player),
                "native server workbench changed");
    }

    static JsonObject state(EntityPlayer player, ContainerWorkbench table) {
        JsonObject state = new JsonObject();
        JsonArray grid = new JsonArray(), bag = new JsonArray();
        for (int i = 1; i <= 9; i++) grid.add(stack(table.getSlot(i).getStack()));
        for (int i = 0; i < player.inventory.getSizeInventory(); i++) {
            ItemStack value = player.inventory.getStackInSlot(i);
            if (!value.isEmpty()) bag.add(stack(value));
        }
        state.add("grid", grid);
        state.add("result", stack(table.getSlot(0).getStack()));
        state.add("cursor", stack(player.inventory.getItemStack()));
        state.add("bag", bag);
        return state;
    }

    static JsonObject emptyState() {
        JsonObject empty = new JsonObject();
        empty.add("grid", emptyGrid());
        empty.add("result", JsonNull.INSTANCE);
        empty.add("cursor", JsonNull.INSTANCE);
        empty.add("bag", new JsonArray());
        return empty;
    }

    private static JsonArray emptyGrid() {
        JsonArray value = new JsonArray();
        for (int i = 0; i < 9; ++i) value.add(JsonNull.INSTANCE);
        return value;
    }

    private static Item item(String name) {
        ResourceLocation id = new ResourceLocation(name);
        Item value = ForgeRegistries.ITEMS.getValue(id);
        need(value != null && id.equals(value.getRegistryName()), "missing actual item " + id);
        return value;
    }

    static JsonElement stack(ItemStack value) {
        if (value.isEmpty()) return JsonNull.INSTANCE;
        JsonObject data = new JsonObject();
        data.addProperty("item", value.getItem().getRegistryName().toString());
        data.addProperty("meta", value.getMetadata());
        data.addProperty("count", value.getCount());
        if (value.hasTagCompound()) data.addProperty("nbt", value.getTagCompound().toString());
        return data;
    }

    private static final class Recipe {
        final ResourceLocation id;
        final IRecipe registered;
        final int number;
        final List<ItemStack> inputs = new ArrayList<>(), remainders = new ArrayList<>();
        final ItemStack output;
        final JsonArray ingredients = new JsonArray();

        Recipe(String name, JsonObject spec) {
            id = new ResourceLocation(name);
            registered = ForgeRegistries.RECIPES.getValue(id);
            need(registered != null && registered.getClass() == ShapelessRecipes.class && id.equals(registered.getRegistryName())
                    && registered == CraftingManager.getRecipe(id), "not the actual registered shapeless recipe: " + id);
            number = CraftingManager.getIDForRecipe(registered);
            need(number >= 0 && CraftingManager.getRecipeById(number) == registered, "unmapped recipe: " + id);
            output = new ItemStack(item(spec.get("output").getAsString()), spec.get("count").getAsInt());
            need(stack(registered.getRecipeOutput()).equals(stack(output)), "incorrect registered output: " + id);
            for (JsonElement input : spec.getAsJsonArray("inputs")) inputs.add(new ItemStack(item(input.getAsString())));
            for (JsonElement rest : spec.getAsJsonArray("remainders"))
                remainders.add(rest.isJsonNull() ? ItemStack.EMPTY : new ItemStack(item(rest.getAsString())));
            need(!inputs.isEmpty() && inputs.size() <= LAYOUT[0].length && remainders.size() == inputs.size(), "bad oracle: " + id);
            Map<JsonElement, Integer> expected = new HashMap<>(), actual = new HashMap<>();
            for (ItemStack input : inputs) expected.merge(stack(input), 1, Integer::sum);
            for (Ingredient ingredient : registered.getIngredients()) {
                ItemStack[] alternatives = ingredient.getMatchingStacks();
                need(alternatives.length == 1, "unexpected alternative ingredient: " + id);
                JsonElement value = stack(alternatives[0]);
                actual.merge(value, 1, Integer::sum);
                ingredients.add(value);
            }
            need(actual.equals(expected), "wrong registered ingredient multiset: " + id);
        }

        JsonObject witness() {
            JsonObject entry = new JsonObject();
            entry.addProperty("numeric_id", number);
            entry.addProperty("class", registered.getClass().getName());
            entry.add("ingredients", ingredients);
            entry.add("output", stack(registered.getRecipeOutput()));
            return entry;
        }
    }
}
