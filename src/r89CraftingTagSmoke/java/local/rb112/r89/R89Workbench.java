package local.rb112.r89;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import net.minecraft.block.BlockWorkbench;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.inventory.ClickType;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.util.IdentityHashMap;

import static local.rb112.r89.R89CraftingTagProbe.require;

/** Real ContainerWorkbench, on the integrated server thread; results are never written by the probe. */
final class R89Workbench {
    static final String BEE_BOX = "resourcefulbees:bee_box", PLANKS = "resourcefulbees:waxed_planks",
            BUTTON = "resourcefulbees:waxed_button", SIGN = "resourcefulbees:waxed_hanging_sign";
    static final String CHAIN = "farmers_future_delight:iron_chain", BARS = "minecraft:iron_bars";
    private static final String IRON = "minecraft:iron_ingot", SIGN_PATTERN = "C CWWWWWW";
    private static final String[] SIGN_TRIALS = {"chain", "bars", "mixed", "rejected_ingot"};
    static final String[] IDS = {BEE_BOX, PLANKS, BUTTON};
    static final String[] PATTERNS = {"PPPWIWPPP", "WPWPWPWPW"};
    static final String TAG_INGREDIENT = "com.teamresourceful.resourcefulbees.data.CraftingItemTagIngredient";
    private static final String[] TRIALS = {"wax", "red", "wrong_meta", "mixed_meta", "candidate_only"};
    private static final int[] DYE_META = {-1, 1, 0, 1, 15};
    private static final int[] HOLD_TRIAL = {0, 1, 4, 4};
    private final IdentityHashMap<IRecipe, Integer> recipes = new IdentityHashMap<>();
    private final EntityPlayerMP player;
    private final ContainerWorkbench table;
    private ItemStack controlPlanks = ItemStack.EMPTY;
    private boolean counting;
    private int craftEvents;
    private JsonElement craftedStack;

    R89Workbench(WorldServer world, EntityPlayerMP player) {
        this.player = player;
        require(!player.isCreative() && !player.isSpectator() && player.openContainer == player.inventoryContainer
                && player.inventory.getItemStack().isEmpty() && !world.getGameRules().getBoolean("doLimitedCrafting"),
                "expected unrestricted survival crafting with empty cursor");
        BlockPos pos = freePosition(world, player);
        require(world.setBlockState(pos, Blocks.CRAFTING_TABLE.getDefaultState()), "could not place vanilla workbench");
        player.displayGui(new BlockWorkbench.InterfaceCraftingTable(world, pos));
        require(player.openContainer instanceof ContainerWorkbench, "did not open native workbench");
        table = (ContainerWorkbench) player.openContainer;
        checkOpen();
    }

    JsonObject recipeRefs(boolean chains) {
        JsonObject ids = new JsonObject();
        for (String name : IDS) addRecipeRef(ids, name);
        if (chains) addRecipeRef(ids, SIGN);
        return ids;
    }

    private void addRecipeRef(JsonObject ids, String name) {
        ids.addProperty(name, recipes.computeIfAbsent(recipe(name), ignored -> recipes.size() + 1));
    }

    /** Run each real result pickup and leave the next positive (or candidate-only) matrix in place. */
    JsonObject observe(int stage, boolean chains) {
        JsonObject proof = new JsonObject();
        for (int r = 0; r < PATTERNS.length; r++) {
            JsonObject cases = new JsonObject();
            for (int t = 0; t < TRIALS.length; t++) {
                fill(r, t);
                boolean positive = (stage == 0 && t == 0) || (stage == 1 && t == 1);
                cases.add(TRIALS[t], trial(positive ? IDS[r] : null, r == 0 ? 1 : 4));
                if (r == 1 && stage == 0 && t == 0) controlPlanks = player.inventory.getItemStack().copy();
            }
            proof.add(IDS[r], cases);
        }
        reset();
        require(!controlPlanks.isEmpty(), "missing output from initial waxed-planks pickup");
        table.getSlot(9).putStack(controlPlanks.splitStack(1));
        JsonObject button = new JsonObject();
        button.add("plank", trial(BUTTON, 1));
        proof.add(BUTTON, button);
        if (chains) proof.add(SIGN, observeSign(stage));
        fill(1, HOLD_TRIAL[stage]);
        JsonElement heldResult = stage < 2 ? stack(make(PLANKS, 0, 4)) : JsonNull.INSTANCE;
        require(slotResult().equals(heldResult), "wrong held output before next phase");
        if (stage < 2) require(table.craftResult.getRecipeUsed() == recipe(PLANKS), "wrong held recipe");
        return proof;
    }

    private JsonObject observeSign(int stage) {
        JsonObject cases = new JsonObject();
        for (int i = 0; i < SIGN_TRIALS.length; i++) {
            reset();
            String left = i == 0 ? CHAIN : i == 3 ? IRON : BARS;
            String right = i == 2 ? CHAIN : left;
            table.getSlot(1).putStack(make(left, 0, 1));
            table.getSlot(3).putStack(make(right, 0, 1));
            for (int slot = 4; slot <= 9; slot++) table.getSlot(slot).putStack(make(PLANKS, 0, 1));
            cases.add(SIGN_TRIALS[i], trial(i == (stage == 0 ? 0 : 1) ? SIGN : null, 6));
        }
        return cases;
    }

    JsonObject open() {
        checkOpen();
        return open(table);
    }

    /** Called only after observing the post-command result, with no writes to the original matrix. */
    JsonObject denyStalePickup() {
        checkOpen();
        JsonArray before = grid(table);
        require(table.getSlot(0).getStack().isEmpty(), "stale crafting output survives /reload");
        JsonObject result = pickup();
        require(result.get("taken").isJsonNull() && result.get("craft_events").getAsInt() == 0
                && before.equals(result.get("grid")), "stale pickup changed the untouched grid or cursor");
        return result;
    }

    void crafted(PlayerEvent.ItemCraftedEvent event) {
        if (event.player == player && counting) {
            require(event.craftMatrix == table.craftMatrix, "item-crafted event came from a different matrix");
            craftEvents++;
            craftedStack = stack(event.crafting);
        }
    }

    private JsonObject trial(String id, int count) {
        checkOpen();
        JsonArray before = grid(table);
        JsonElement result = slotResult();
        // An empty result can still retain a stale InventoryCraftResult recipe reference.
        IRecipe used = result.isJsonNull() ? null : table.craftResult.getRecipeUsed();
        if (id == null) {
            require(result.isJsonNull(), "unexpected native result: " + result);
        } else {
            require(used == recipe(id) && result.equals(stack(make(id, 0, count))),
                    "wrong native result from " + id + ": " + result);
        }
        JsonObject picked = pickup();
        require(result.equals(picked.get("taken")) && result.equals(craftedStack) && craftEvents == (id == null ? 0 : 1),
                "wrong native result pickup or craft event output");
        require(id == null ? before.equals(picked.get("grid")) : table.craftMatrix.isEmpty(), "wrong matrix remainder");
        JsonObject row = new JsonObject();
        row.add("before", before);
        row.addProperty("recipe", used == null ? null : used.getRegistryName().toString());
        row.add("result", result);
        row.add("taken", picked.get("taken"));
        row.add("after", picked.get("grid"));
        row.addProperty("craft_events", craftEvents);
        return row;
    }

    private JsonObject pickup() {
        require(player.inventory.getItemStack().isEmpty(), "probe pickup expected empty cursor");
        craftEvents = 0;
        craftedStack = JsonNull.INSTANCE;
        counting = true;
        try {
            table.slotClick(0, 0, ClickType.PICKUP, player);
        } finally {
            counting = false;
        }
        JsonObject row = new JsonObject();
        row.add("taken", stack(player.inventory.getItemStack()));
        row.add("grid", grid(table));
        row.addProperty("craft_events", craftEvents);
        return row;
    }

    private void fill(int recipe, int trial) {
        reset();
        String pattern = PATTERNS[recipe];
        for (int i = 0; i < pattern.length(); i++) {
            char cell = pattern.charAt(i);
            ItemStack input;
            if (cell == 'P') input = make("minecraft:planks", 0, 1);
            else if (cell == 'I') input = make(IRON, 0, 1);
            else if (DYE_META[trial] == -1) input = make("resourcefulbees:wax", 0, 1);
            else input = make("minecraft:dye", trial == 3 && i == pattern.lastIndexOf('W') ? 0 : DYE_META[trial], 1);
            table.getSlot(i + 1).putStack(input);
        }
    }

    private void reset() {
        checkOpen();
        player.inventory.setItemStack(ItemStack.EMPTY); // Discard only the last probe pickup.
        for (int i = 1; i <= 9; i++) if (table.getSlot(i).getHasStack()) table.getSlot(i).putStack(ItemStack.EMPTY);
        require(table.craftMatrix.isEmpty() && table.getSlot(0).getStack().isEmpty(), "uncleared probe grid");
    }

    private void checkOpen() {
        require(player.openContainer == table && table.canInteractWith(player), "lost the original reachable workbench");
    }

    private JsonElement slotResult() { return stack(table.getSlot(0).getStack()); }

    static JsonObject open(ContainerWorkbench bench) {
        JsonObject row = new JsonObject();
        row.addProperty("window", bench.windowId);
        row.add("grid", grid(bench));
        row.add("result", stack(bench.getSlot(0).getStack()));
        return row;
    }

    static JsonArray grid(ContainerWorkbench bench) {
        JsonArray cells = new JsonArray();
        for (int i = 1; i <= 9; i++) cells.add(stack(bench.getSlot(i).getStack()));
        return cells;
    }

    static JsonElement stack(ItemStack stack) {
        if (stack.isEmpty()) return JsonNull.INSTANCE;
        require(!stack.hasTagCompound() && stack.getItem().getRegistryName() != null,
                "expected a plain, registered stack: " + stack);
        JsonArray key = new JsonArray();
        key.add(stack.getItem().getRegistryName().toString());
        key.add(stack.getMetadata());
        key.add(stack.getCount());
        return key;
    }

    static IRecipe recipe(String id) {
        ResourceLocation key = new ResourceLocation(id);
        IRecipe recipe = CraftingManager.getRecipe(key);
        require(recipe != null && key.equals(recipe.getRegistryName()) && ForgeRegistries.RECIPES.getValue(key) == recipe,
                "missing original registered recipe " + id);
        return recipe;
    }

    static JsonObject clientMatchingStacks(boolean chains) throws ReflectiveOperationException {
        JsonObject result = new JsonObject();
        for (int r = 0; r < PATTERNS.length; r++) result.add(IDS[r], matching(IDS[r], PATTERNS[r], 'W', R89Resources.WAX));
        if (chains) result.add(SIGN, matching(SIGN, SIGN_PATTERN, 'C', R89Resources.CHAINS));
        return result;
    }

    private static JsonArray matching(String id, String pattern, char symbol, ResourceLocation tag)
            throws ReflectiveOperationException {
        IRecipe recipe = recipe(id);
        require(recipe.getIngredients().size() == pattern.length(), "wrong native pattern for " + id);
        JsonArray first = null;
        for (int slot = 0; slot < pattern.length(); slot++) {
            if (pattern.charAt(slot) != symbol) continue;
            Ingredient ingredient = recipe.getIngredients().get(slot);
            require(TAG_INGREDIENT.equals(ingredient.getClass().getName())
                    && tag.equals(R89Resources.read(ingredient, "tag")), "not a live #" + tag + " slot in " + id);
            JsonArray stacks = new JsonArray();
            for (ItemStack stack : ingredient.getMatchingStacks()) stacks.add(stack(stack));
            if (first == null) first = stacks;
            else require(first.equals(stacks), "client representatives differ between #" + tag + " slots in " + id);
        }
        return first;
    }

    private static ItemStack make(String name, int meta, int count) {
        ResourceLocation id = new ResourceLocation(name);
        Item item = ForgeRegistries.ITEMS.getValue(id);
        require(item != null && id.equals(item.getRegistryName()), "missing exact registered item " + name);
        return new ItemStack(item, count, meta);
    }

    private static BlockPos freePosition(WorldServer world, EntityPlayerMP player) {
        for (int y = 0; y <= 2; y++) for (EnumFacing side : EnumFacing.Plane.HORIZONTAL) {
            BlockPos pos = player.getPosition().offset(side, 2).up(y);
            if (world.isBlockLoaded(pos) && world.isAirBlock(pos)) return pos;
        }
        throw new IllegalStateException("no open workbench position within reach");
    }
}
