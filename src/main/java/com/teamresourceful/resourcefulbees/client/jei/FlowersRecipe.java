package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeSelector;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.ingredients.VanillaTypes;
import mezz.jei.api.recipe.IRecipeWrapper;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.IFluidBlock;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

final class FlowersRecipe implements IRecipeWrapper {
    private final Consumer<IIngredients> inputs;

    private FlowersRecipe(Consumer<IIngredients> inputs) {
        this.inputs = inputs;
    }

    @Override public void getIngredients(IIngredients ingredients) { inputs.accept(ingredients); }

    static List<FlowersRecipe> create(Collection<BeeDefinition> definitions) {
        List<FlowersRecipe> recipes = new ArrayList<>();
        for (BeeDefinition bee : definitions) {
            EntityIngredient preview = new EntityIngredient(bee.id());
            if (bee.flowers().isEmpty()) {
                List<EntityIngredient> entities = entityFlowers(bee);
                if (!entities.isEmpty()) recipes.add(new FlowersRecipe(ingredients -> ingredients.setInputLists(
                        JEICompat.ENTITY, Arrays.asList(Collections.singletonList(preview), entities))));
                continue;
            }

            List<ItemStack> items = new ArrayList<>();
            Set<Fluid> fluids = new LinkedHashSet<>();
            for (ResourceLocation id : LegacyBeeIngredients.flowerBlockIds(bee.flowers())) {
                IBlockState state = LegacyBeeIngredients.flowerDisplayState(id);
                if (state == null) continue;
                Fluid fluid = fluidOf(state.getBlock());
                if (fluid != null) {
                    fluids.add(fluid);
                } else {
                    List<ItemStack> projected = LegacyBeeIngredients.flowerDisplayItems(id, state);
                    if (projected.isEmpty()) projected = Collections.singletonList(unobtainableBlock(id, state.getBlock()));
                    for (ItemStack stack : projected) {
                        if (items.stream().noneMatch(existing -> ItemStack.areItemStacksEqual(existing, stack))) items.add(stack);
                    }
                }
            }
            if (!items.isEmpty()) recipes.add(new FlowersRecipe(ingredients -> {
                ingredients.setInput(JEICompat.ENTITY, preview);
                ingredients.setInputLists(VanillaTypes.ITEM, Collections.singletonList(items));
            }));
            if (!fluids.isEmpty()) {
                List<FluidStack> stacks = fluids.stream().map(fluid -> new FluidStack(fluid, Fluid.BUCKET_VOLUME))
                        .collect(Collectors.toList());
                recipes.add(new FlowersRecipe(ingredients -> {
                    ingredients.setInput(JEICompat.ENTITY, preview);
                    ingredients.setInputLists(VanillaTypes.FLUID, Collections.singletonList(stacks));
                }));
            }
        }
        return recipes;
    }

    static List<EntityIngredient> entityFlowers(BeeDefinition bee) {
        // The upstream category gives block selectors precedence, unlike the pollination goal.
        if (!bee.flowers().isEmpty()) return Collections.emptyList();
        BeeSelector selector = bee.entityFlowers();
        Stream<ResourceLocation> candidates = selector.tag().isPresent()
                ? BeeTraitRuntime.clientEntityTypeTag(selector.tag().get()).stream()
                : selector.ids().stream().map(RecipeEntityTags::legacyId);
        return candidates.distinct().filter(id -> {
            EntityEntry type = ForgeRegistries.ENTITIES.getValue(id);
            return type != null && EntityLivingBase.class.isAssignableFrom(type.getEntityClass());
        }).map(EntityIngredient::new).collect(Collectors.toList());
    }

    @Nullable
    private static Fluid fluidOf(Block block) {
        if (block == Blocks.WATER || block == Blocks.FLOWING_WATER) return FluidRegistry.WATER;
        if (block == Blocks.LAVA || block == Blocks.FLOWING_LAVA) return FluidRegistry.LAVA;
        return block instanceof IFluidBlock ? ((IFluidBlock) block).getFluid() : null;
    }

    private static ItemStack unobtainableBlock(ResourceLocation id, Block block) {
        // As in 26.3, a source with no corresponding inventory item uses a named barrier.
        String key = block.getUnlocalizedName() + ".name";
        return new ItemStack(Blocks.BARRIER).setStackDisplayName(I18n.hasKey(key) ? I18n.format(key) : id.toString());
    }
}
