package local.rb112.r90book;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiCrafting;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.gui.recipebook.GhostRecipe;
import net.minecraft.client.gui.recipebook.GuiRecipeBook;
import net.minecraft.client.gui.recipebook.IRecipeShownListener;
import net.minecraft.client.gui.recipebook.RecipeBookPage;
import net.minecraft.client.gui.recipebook.RecipeList;
import net.minecraft.client.util.RecipeBookClient;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.inventory.InventoryCrafting;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraftforge.fml.relauncher.ReflectionHelper;

import java.lang.reflect.Field;
import java.util.List;

import static local.rb112.r90book.R90RecipeBookReloadProbe.require;

/** Read the real page and ghost; never rebuild or clear either while measuring. */
final class NativeBook {
    private static final Field PAGE = field(GuiRecipeBook.class, "recipeBookPage", "field_193022_s");
    private static final Field LISTS = field(RecipeBookPage.class, "recipeLists", "field_194203_f");
    private static final Field GHOST = field(GuiRecipeBook.class, "ghostRecipe", "field_191915_z");
    private static final Field INVENTORY_REV = field(GuiRecipeBook.class, "timesInventoryChanged", "field_193966_v");

    final GuiContainer screen;
    final Container container;
    final GuiRecipeBook book;
    final IRecipe recipe;
    final RecipeList list;
    final GhostRecipe ghost;
    final int window, size;

    NativeBook(Minecraft mc, GuiContainer screen, IRecipe recipe, boolean bench) throws ReflectiveOperationException {
        this.screen = screen;
        this.recipe = recipe;
        container = screen.inventorySlots;
        window = container.windowId;
        size = bench ? 3 : 2;
        require(screen.getClass() == (bench ? GuiCrafting.class : GuiInventory.class) && screen.width >= 379,
                "expected the wide vanilla crafting screen");
        require(grid(container, bench).getWidth() == size && grid(container, bench).getHeight() == size,
                "wrong crafting grid");
        book = ((IRecipeShownListener) screen).func_194310_f();
        list = RecipeBookClient.ALL_RECIPES.stream().filter(row -> row.getRecipes().contains(recipe))
                .findFirst().orElseThrow(() -> new IllegalStateException("target absent from native book"));
        require(list.getRecipes().size() == 1, "target must be a singleton recipe list");
        if (!book.isVisible()) {
            // Open once via the native recipe button action, including its normal layout/settings sync.
            Field button = field(screen.getClass(), "recipeButton", bench ? "field_192049_w" : "field_192048_z");
            ReflectionHelper.findMethod(GuiScreen.class, "actionPerformed", "func_146284_a", GuiButton.class)
                    .invoke(screen, button.get(screen));
        }
        if (!mc.player.getRecipeBook().isFilteringCraftable()) {
            GuiButton filter = (GuiButton) field(GuiRecipeBook.class, "toggleRecipesBtn", "field_193960_m").get(book);
            require(book.mouseClicked(filter.x + 1, filter.y + 1, 0), "native craftable filter button not hit");
        }
        ghost = (GhostRecipe) GHOST.get(book);
        stillOpen(mc);
    }

    void stillOpen(Minecraft mc) {
        require(mc.currentScreen == screen && mc.player.openContainer == container && container.windowId == window
                        && ((IRecipeShownListener) screen).func_194310_f() == book && book.isVisible()
                        && mc.player.getRecipeBook().isFilteringCraftable() && mc.player.getRecipeBook().isUnlocked(recipe),
                "screen, book, filter, window or unlock changed during the observation");
        require(emptyGrid(container, size == 3) && mc.player.inventory.getItemStack().isEmpty(),
                "client matrix or cursor changed");
    }

    boolean inventorySettled(Minecraft mc) throws IllegalAccessException {
        return INVENTORY_REV.getInt(book) == mc.player.inventory.getTimesChanged();
    }

    void requestGhost(Minecraft mc) {
        require(ghost.size() == 0 && ghost.getRecipe() == null && !list.isCraftable(recipe),
                "ghost primer must request an uncraftable recipe on an empty matrix");
        // Sends normal CPacketPlaceRecipe. Only the native server's reply may build the ghost.
        mc.playerController.func_194338_a(window, recipe, false, mc.player);
    }

    JsonObject observe() throws IllegalAccessException {
        JsonObject row = new JsonObject();
        @SuppressWarnings("unchecked") List<RecipeList> page = (List<RecipeList>) LISTS.get(PAGE.get(book));
        row.addProperty("craftable", list.isCraftable(recipe));
        row.addProperty("listed", page.contains(list));
        row.addProperty("ghost_recipe", ghost.getRecipe() == null ? null : ghost.getRecipe().getRegistryName().toString());
        JsonArray icons = new JsonArray();
        for (int i = 0; i < ghost.size(); i++) icons.add(stack(ghost.get(i).getItem()));
        row.add("ghost_icons", icons);
        return row;
    }

    static InventoryCrafting grid(Container container, boolean bench) {
        if (bench && container.getClass() == ContainerWorkbench.class) return ((ContainerWorkbench) container).craftMatrix;
        if (!bench && container.getClass() == ContainerPlayer.class) return ((ContainerPlayer) container).craftMatrix;
        throw new IllegalStateException("not the requested vanilla container");
    }

    static boolean emptyGrid(Container container, boolean bench) {
        InventoryCrafting matrix = grid(container, bench);
        for (int i = 0; i < matrix.getSizeInventory(); i++) if (!matrix.getStackInSlot(i).isEmpty()) return false;
        return true;
    }

    static boolean hasOnly(EntityPlayer player, Item material) {
        ItemStack wanted = player.inventory.getStackInSlot(0);
        if (wanted.isEmpty() || wanted.getItem() != material || wanted.getCount() != 4
                || wanted.getMetadata() != 0 || wanted.hasTagCompound()) return false;
        for (int i = 1; i < player.inventory.getSizeInventory(); i++) {
            if (!player.inventory.getStackInSlot(i).isEmpty()) return false;
        }
        return player.inventory.getItemStack().isEmpty();
    }

    static String stack(ItemStack stack) {
        if (stack.isEmpty() || stack.getItem().getRegistryName() == null) return "empty";
        return stack.getItem().getRegistryName() + "@" + stack.getMetadata() + "x" + stack.getCount();
    }

    static Field field(Class<?> owner, String mcp, String srg) {
        return ReflectionHelper.findField(owner, mcp, srg);
    }

    static Field portField(String owner, String name) throws ReflectiveOperationException {
        Field field = Class.forName("com.teamresourceful.resourcefulbees." + owner).getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
