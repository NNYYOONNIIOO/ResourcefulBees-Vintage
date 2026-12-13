package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;

import java.util.Random;

final class BeeMutationGoal extends EntityAIBase {
    private final EntityResourcefulBee bee;
    private final ResourceLocation recipeId;

    BeeMutationGoal(EntityResourcefulBee bee, ResourceLocation recipeId) { this.bee = bee; this.recipeId = recipeId; }

    @Override public boolean shouldExecute() {
        MutationRecipes.Recipe recipe = MutationRecipes.get(recipeId);
        return bee.world instanceof WorldServer && recipe != null && recipe.active() && bee.numberOfMutations() < bee.definition().mutationLimit()
                && bee.world.rand.nextFloat() >= .3F && bee.hasNectar() && bee.getAnger() == 0;
    }

    @Override public void updateTask() {
        if (bee.ticksExisted % 5 != 0 || !bee.hasNectar() || bee.getAnger() != 0 || bee.numberOfMutations() >= bee.definition().mutationLimit()) return;
        MutationRecipes.Recipe recipe = MutationRecipes.get(recipeId);
        if (recipe != null && recipe.apply((WorldServer) bee.world, bee.getPosition())) {
            bee.addMutation();
            particles((WorldServer) bee.world, bee, bee.getRNG());
        }
    }

    static void particles(WorldServer world, Entity entity, Random entityRandom) {
        // COMPOSTER uses the world RNG for spread and the source entity RNG for position.
        for (int i = 0; i < 5; i++) {
            double dx = world.rand.nextGaussian() * .02D;
            double dy = world.rand.nextGaussian() * .02D;
            double dz = world.rand.nextGaussian() * .02D;
            double x = entity.posX + entity.width * ((2D * entityRandom.nextDouble() - 1D) * 2D);
            double y = entity.posY + entity.height * entityRandom.nextDouble();
            double z = entity.posZ + entity.width * ((2D * entityRandom.nextDouble() - 1D) * 2D);
            world.spawnParticle(EnumParticleTypes.VILLAGER_HAPPY, x, y, z, 10, dx, dy, dz, .1F);
        }
    }
}
