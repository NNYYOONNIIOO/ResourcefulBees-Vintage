package com.teamresourceful.resourcefulbees.client.jei;

import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.ResolvedIngredient;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;

/** Adapts already-resolved display data. Never evaluates recipes, tags or the client's item catalog. */
final class BreedingView {
    private BreedingView() {}

    static List<Row> rows(List<BreederDisplay> snapshot) {
        List<Row> rows = new ArrayList<>();
        for (BreederDisplay display : snapshot) {
            if (display.first.jar.isEmpty() || display.first.feed.isEmpty() || display.second.jar.isEmpty()
                    || display.second.feed.isEmpty() || display.extra.isEmpty()) continue;
            rows.add(new Row(display));
        }
        return rows;
    }

    /** Match the upstream BeeRegistry lookup, not the broader class of capturable entities. */
    @Nullable private static ResourceLocation definedBee(@Nullable ResourceLocation id) {
        return id != null && BeeContent.isDefined(id) && ForgeRegistries.ENTITIES.containsKey(id) ? id : null;
    }

    static final class Input {
        final List<ItemStack> stacks;
        final List<ResourceLocation> capturedBees;
        final boolean acceptsBothJars;

        Input(ResolvedIngredient resolved) {
            this.stacks = resolved.stacks();
            this.capturedBees = resolved.capturedBees;
            this.acceptsBothJars = resolved.jarMatch == ResolvedIngredient.JarMatch.ANY_JAR;
        }
    }

    static final class Parent {
        final Input jar;
        @Nullable final ResourceLocation displayEntity;
        final ItemStack displayJar;
        final Input feed;
        final int amount;
        final ItemStack returnItem;

        Parent(BreederDisplay.Parent source) {
            this.jar = new Input(source.jar);
            this.displayEntity = definedBee(source.displayEntity);
            this.displayJar = displayEntity == null ? ItemStack.EMPTY
                    : BeeContainers.jar().displayJar(displayEntity, BeeContent.definition(displayEntity).jarColor());
            this.feed = new Input(source.feed);
            this.amount = source.feed.amount;
            this.returnItem = source.returnItem();
        }
    }

    static final class Row {
        final ResourceLocation recipe;
        final Parent first;
        final Parent second;
        final Input optional;
        final ItemStack child;
        @Nullable final ResourceLocation childBee;
        @Nullable final ResourceLocation childDisplayEntity;
        final double weight;
        final double totalWeight;
        final double chance;

        Row(BreederDisplay display) {
            this.recipe = display.recipe;
            this.first = new Parent(display.first);
            this.second = new Parent(display.second);
            this.optional = new Input(display.extra);
            this.child = display.child();
            this.childBee = display.childBee;
            this.childDisplayEntity = definedBee(display.childDisplayEntity);
            this.weight = display.weight;
            this.totalWeight = display.totalWeight;
            this.chance = display.chance;
        }

        double selectionShare() { return weight / totalWeight; }
    }
}
