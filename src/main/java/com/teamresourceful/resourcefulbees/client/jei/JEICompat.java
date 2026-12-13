package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.client.jei.centrifuge.CentrifugeCategory;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import mezz.jei.api.IGuiHelper;
import mezz.jei.api.IJeiRuntime;
import mezz.jei.api.IModPlugin;
import mezz.jei.api.IModRegistry;
import mezz.jei.api.ISubtypeRegistry;
import mezz.jei.api.JEIPlugin;
import mezz.jei.api.ingredients.IModIngredientRegistration;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.IIngredientType;
import mezz.jei.api.recipe.IRecipeCategoryRegistration;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.stream.Collectors;

/** JEI loads this client plugin; screen entry points are guarded by the JEI mod check. */
@JEIPlugin
@SideOnly(Side.CLIENT)
public final class JEICompat implements IModPlugin {
    static final IIngredientType<EntityIngredient> ENTITY = () -> EntityIngredient.class;
    private static IJeiRuntime runtime;
    private WorldJeiRecipes liveRecipes;
    private WorkbenchJeiRecipes workbenchRecipes;

    @Override public void registerItemSubtypes(ISubtypeRegistry registry) { BreedingRecipe.registerSubtypes(registry); }

    @Override
    public void registerIngredients(IModIngredientRegistration registration) {
        Set<EntityIngredient> entities = new LinkedHashSet<>();
        for (BeeDefinition bee : BeeContent.definitions()) {
            entities.add(new EntityIngredient(bee.id()));
            entities.addAll(FlowersRecipe.entityFlowers(bee));
        }
        BreedingRecipe.addEntities(entities);
        registration.register(ENTITY, entities, new EntityIngredientHelper(), new EntityIngredientRenderer());
    }

    @Override
    public void registerCategories(IRecipeCategoryRegistration registration) {
        IGuiHelper gui = registration.getJeiHelpers().getGuiHelper();
        registration.addRecipeCategories(new FlowersCategory(gui), new FlowHiveCategory(gui),
                new BreedingCategory(gui), new HiveCategory(gui), new SolidificationCategory(gui), new HoneyGenCategory(gui),
                new CentrifugeCategory(gui), new MutationCategory(gui));
    }

    @Override
    public void register(IModRegistry registry) {
        liveRecipes = new WorldJeiRecipes(registry.getIngredientRegistry());
        liveRecipes.add(FlowersCategory.UID, () -> FlowersRecipe.create(BeeContent.definitions()));
        liveRecipes.add(FlowHiveCategory.UID, () -> FlowHiveRecipe.create(BeeTraitRuntime.clientFlowHives()));
        liveRecipes.add(SolidificationCategory.UID, () -> BeeTraitRuntime.clientSolidifications().stream()
                .map(SolidificationCategory.Recipe::new).collect(Collectors.toList()));
        liveRecipes.add(HoneyGenCategory.UID, () -> BeeTraitRuntime.clientHoneyFuels().stream()
                .map(HoneyGenCategory.Recipe::new).collect(Collectors.toList()));
        liveRecipes.addSynchronized(CentrifugeCategory.UID, BeeTraitRuntime::clientCentrifuges, CentrifugeCategory.Recipe::new);
        liveRecipes.addSynchronized(BreedingCategory.UID, () -> BreedingRecipe.create(BeeTraitRuntime.clientBreeding()));
        MutationRecipe.Art mutationArt = new MutationRecipe.Art(registry.getJeiHelpers().getGuiHelper());
        liveRecipes.addSynchronized(MutationCategory.UID, () -> MutationRecipe.create(
                MutationView.rows(BeeTraitRuntime.clientMutations(), BeeContent.definitions()), mutationArt));
        registry.addRecipeRegistryPlugin(liveRecipes);
        workbenchRecipes = new WorkbenchJeiRecipes(registry.getIngredientRegistry(), registry.getJeiHelpers().getStackHelper());
        registry.addRecipeRegistryPlugin(workbenchRecipes);
        CalmingBrewingJeiRecipes.register(registry);
        liveRecipes.addCatalysts(registry, SolidificationCategory.UID, SolidificationCategory.catalyst());
        liveRecipes.addCatalysts(registry, HoneyGenCategory.UID, HoneyGenCategory.catalyst());
        registry.addRecipeCatalyst(FlowHiveCategory.hive(), FlowHiveCategory.UID);
        ItemStack centrifuge = new ItemStack(CentrifugeContent.CENTRIFUGE), crank = new ItemStack(CentrifugeContent.CRANK);
        liveRecipes.addCatalysts(registry, CentrifugeCategory.UID, centrifuge, crank);
        liveRecipes.addCatalysts(registry, BreedingCategory.UID, new ItemStack(BreederContent.BREEDER));
        HiveView.Stations stations = HiveView.Stations.registered();
        IGuiHelper gui = registry.getJeiHelpers().getGuiHelper();
        liveRecipes.add(HiveCategory.UID, () -> HiveRecipe.create(BeeTraitRuntime.clientHives(), stations, gui));
        for (net.minecraft.item.ItemStack station : stations.catalysts()) registry.addRecipeCatalyst(station, HiveCategory.UID);
    }

    @Override public void onRuntimeAvailable(IJeiRuntime runtime) {
        JEICompat.runtime = runtime;
        if (liveRecipes != null) liveRecipes.attach(runtime);
        if (workbenchRecipes != null) workbenchRecipes.attach(runtime.getRecipeRegistry(), CraftingManager.REGISTRY);
    }

    public static void showBeeUsage(ResourceLocation bee) {
        IJeiRuntime current = runtime;
        if (current != null) current.getRecipesGui().show(current.getRecipeRegistry().createFocus(IFocus.Mode.INPUT, new EntityIngredient(bee)));
    }
}
