package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionType;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.ActionView;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Client-local projection of one already decoded mutation generation. No world or JEI runtime needed. */
final class MutationView {
    private MutationView() {}

    /** Injection point for a client view. Never consult or publish the server's live generation. */
    static List<Row> rows(Map<ResourceLocation, List<RuleView>> rules, Collection<BeeDefinition> bees) {
        List<Row> rows = new ArrayList<>();
        for (BeeDefinition bee : bees) {
            ResourceLocation id = bee.mutation().orElse(null);
            if (id == null || !canPreview(bee.id())) continue;
            for (RuleView rule : rules.getOrDefault(id, Collections.emptyList())) {
                Action input = new Action(rule.input);
                for (ActionView output : rule.outputs) {
                    rows.add(new Row(bee.id(), id, bee.mutationLimit(), input, new Action(output), rule.totalWeight));
                }
            }
        }
        return Collections.unmodifiableList(rows);
    }

    private static boolean canPreview(ResourceLocation id) {
        EntityEntry entry = ForgeRegistries.ENTITIES.getValue(id);
        return entry != null && EntityLivingBase.class.isAssignableFrom(entry.getEntityClass());
    }

    static final class Action {
        final ActionView decoded;
        @Nullable final EntityIngredient entity;
        @Nullable private final Fluid fluid;
        private final ItemStack item;

        private Action(ActionView decoded) {
            this.decoded = decoded;
            ActionType type = decoded.type;
            ResourceLocation bound = decoded.registryId();
            this.entity = type == ActionType.ENTITY && canPreview(bound) ? new EntityIngredient(bound) : null;

            IBlockState state = decoded.state;
            Block block = state == null ? null : state.getBlock();
            if (type == ActionType.FLUID && block != null) {
                fluid = block == Blocks.WATER ? FluidRegistry.WATER : block == Blocks.LAVA ? FluidRegistry.LAVA
                        : FluidRegistry.lookupFluidForBlock(block);
            } else {
                fluid = null;
            }
            if (type == ActionType.BLOCK && block != null) {
                Item blockItem = Item.getItemFromBlock(block);
                this.item = blockItem == Items.AIR ? ItemStack.EMPTY
                        : new ItemStack(blockItem, 1, blockItem.getHasSubtypes() ? block.getMetaFromState(state) : 0);
            } else {
                // The predicate applies to dropped input stacks; activation always drops one item.
                this.item = type == ActionType.ITEM && decoded.item != null ? new ItemStack(decoded.item) : ItemStack.EMPTY;
            }
        }

        ItemStack itemStack() { return item.copy(); }
        @Nullable FluidStack fluidStack() { return fluid == null ? null : new FluidStack(fluid, Fluid.BUCKET_VOLUME); }
        boolean hasIngredient() { return entity != null || fluid != null || !item.isEmpty(); }
    }

    static final class Row {
        final ResourceLocation bee;
        final ResourceLocation recipe;
        final int limit;
        final Action input;
        final Action output;
        final double totalWeight;

        private Row(ResourceLocation bee, ResourceLocation recipe, int limit, Action input, Action output, double totalWeight) {
            this.bee = bee;
            this.recipe = recipe;
            this.limit = limit;
            this.input = input;
            this.output = output;
            this.totalWeight = totalWeight;
        }

        double selectionShare() { return output.decoded.weight / totalWeight; }
        double afterInput() { return selectionShare() * output.decoded.chance; }
    }
}
