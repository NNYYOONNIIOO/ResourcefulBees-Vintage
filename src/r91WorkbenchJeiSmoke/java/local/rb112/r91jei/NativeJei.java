package local.rb112.r91jei;

import com.google.gson.JsonArray;
import mezz.jei.Internal;
import mezz.jei.JustEnoughItems;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IRecipeRegistry;
import mezz.jei.api.gui.IGuiIngredient;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IRecipeCategory;
import mezz.jei.api.recipe.VanillaRecipeCategoryUid;
import mezz.jei.api.recipe.wrapper.ICraftingRecipeWrapper;
import mezz.jei.gui.ingredients.IngredientLookupState;
import mezz.jei.gui.recipes.RecipeGuiLogic;
import mezz.jei.gui.recipes.RecipeLayout;
import mezz.jei.gui.recipes.RecipesGui;
import mezz.jei.startup.ProxyCommon;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fml.common.network.FMLEventChannel;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static local.rb112.r91jei.R91WorkbenchJeiSmoke.*;

/** Read-only inspection of the pinned JEI 4.16.1.1013 screen and channel. */
final class NativeJei {
    private final Field logic = field(RecipesGui.class, "logic");
    private final Field state = field(RecipeGuiLogic.class, "state");
    private final Field layouts = field(RecipesGui.class, "recipeLayouts");
    private final Field wrapper = field(RecipeLayout.class, "recipeWrapper");

    static FMLEventChannel channel() {
        return (FMLEventChannel) read(field(ProxyCommon.class, "channel"), JustEnoughItems.getProxy());
    }

    static IJeiRuntime runtime() { return Internal.getRuntime(); }

    boolean focused(RecipesGui gui, IFocus.Mode mode, String item) {
        IFocus<?> focus = ((IngredientLookupState) read(state, read(logic, gui))).getFocus();
        return focus != null && focus.getMode() == mode && is(focus.getValue(), item, 0);
    }

    RecipeLayout sign(RecipesGui gui) {
        RecipeLayout sign = null;
        for (Object row : (List<?>) read(layouts, gui)) {
            RecipeLayout layout = (RecipeLayout) row;
            if (!VanillaRecipeCategoryUid.CRAFTING.equals(layout.getRecipeCategory().getUid())
                    || !isSign(read(wrapper, layout))) continue;
            require(sign == null, "duplicate visible sign layout");
            sign = layout;
        }
        return sign;
    }

    // Check real rendered GUI ingredient slots, not an independently constructed wrapper or recipe layout.
    static JsonArray cells(RecipeLayout row, String material) {
        Map<Integer, ? extends IGuiIngredient<ItemStack>> slots = row.getItemStacks().getGuiIngredients();
        ItemStack output = singleton(slots.get(0), false, SIGN, 6);
        require(output != null, "wrong JEI sign result");
        JsonArray result = new JsonArray();
        result.add(stack(output));
        for (int i = 1; i <= 9; i++) {
            IGuiIngredient<ItemStack> slot = slots.get(i);
            if (i == 2) {
                require(slot == null || slot.getAllIngredients().stream().allMatch(ItemStack::isEmpty), "nonempty JEI gap");
                result.add(stack(ItemStack.EMPTY));
            } else {
                ItemStack displayed = singleton(slot, true, i <= 3 ? material : PLANK, 1);
                require(displayed != null, "wrong JEI sign ingredient at slot " + i);
                result.add(stack(displayed));
            }
        }
        return result;
    }

    private static ItemStack singleton(IGuiIngredient<ItemStack> slot, boolean input, String id, int count) {
        if (slot == null || slot.isInput() != input || slot.getAllIngredients().size() != 1
                || !is(slot.getAllIngredients().get(0), id, count) || !is(slot.getDisplayedIngredient(), id, count)) return null;
        return slot.getDisplayedIngredient();
    }

    static boolean signUsage(ItemStack query) {
        IRecipeRegistry registry = runtime().getRecipeRegistry();
        IRecipeCategory<?> crafting = registry.getRecipeCategory(VanillaRecipeCategoryUid.CRAFTING);
        return registry.getRecipeWrappers(crafting,
                registry.createFocus(IFocus.Mode.INPUT, query)).stream().anyMatch(NativeJei::isSign);
    }

    private static boolean isSign(Object wrapper) {
        return wrapper instanceof ICraftingRecipeWrapper
                && TARGET.equals(((ICraftingRecipeWrapper) wrapper).getRegistryName());
    }

    private static Field field(Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("expected pinned JEI layout/channel field " + name, e);
        }
    }

    private static Object read(Field field, Object owner) {
        try {
            return field.get(owner);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(field.getName(), e);
        }
    }
}
