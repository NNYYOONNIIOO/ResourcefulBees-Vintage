package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.entity.ai.EntityAITasks;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.teamresourceful.resourcefulbees.smoke.offspringpersistence.BeeWaterTravelTrace.*;

/** Calls the real released RB/FFD movement branches using identical, controlled pre-tick inputs. */
final class BeeWaterTravelWitness {
    private static final ResourceLocation NATIVE_BEE = new ResourceLocation("farmers_future_delight", "bee");

    private BeeWaterTravelWitness() {}

    static void observe(WorldServer world, BlockPos base, Map<String, Map<String, List<Frame>>> results) {
        Method jumpWater = ObfuscationReflectionHelper.findMethod(EntityLivingBase.class, "func_70629_bd", void.class);
        buildPool(world, base);
        for (String engine : new String[] {"rb", "ffd"}) {
            Map<String, List<Frame>> trials = new TreeMap<>();
            results.put(engine, trials);
            for (Trial trial : trials()) {
                set(world, base.add(1, 1, 0), trial.cap
                        ? Blocks.STONE_SLAB.getDefaultState().withProperty(BlockSlab.HALF, BlockSlab.EnumBlockHalf.TOP)
                        : Blocks.AIR.getDefaultState());
                EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(
                        engine.equals("rb") ? PortContent.COAL_BEE : NATIVE_BEE, world);
                if (bee == null) throw new IllegalStateException("Missing registered bee for " + engine);
                bee.setLocationAndAngles(base.getX() + trial.x, base.getY() + trial.y, base.getZ() + 0.5D, 0F, 0F);
                bee.setNoGravity(trial.noGravity);
                bee.motionX = trial.vx;
                bee.motionY = trial.vy;
                bee.motionZ = trial.vz;
                EntityAIBase floatGoal = floatGoal(bee, engine.equals("rb") ? 10 : 9);
                List<Frame> frames = new ArrayList<>();
                trials.put(trial.name, frames);
                for (int tick = 0; tick < STEPS; tick++) {
                    bee.handleWaterMovement();
                    Frame frame = new Frame(position(bee, base), velocity(bee), bee.isInWater(), floatGoal.shouldExecute(), null);
                    if (trial.jump && tick == 0 && frame.wet) {
                        try {
                            jumpWater.invoke(bee);
                        } catch (ReflectiveOperationException error) {
                            throw new IllegalStateException("Cannot observe the native water jump", error);
                        }
                        frame.jumpDelta = bee.motionY - frame.incoming[1];
                    }
                    bee.travel(trial.strafe, trial.vertical, trial.forward);
                    frame.finish(position(bee, base), velocity(bee), bee.isInWater(),
                            bee.collidedHorizontally, bee.collidedVertically, bee.onGround);
                    frames.add(frame);
                }
            }
        }
        set(world, base.add(1, 1, 0), Blocks.AIR.getDefaultState());
    }

    private static EntityAIBase floatGoal(EntityBee bee, int priority) {
        EntityAIBase match = null;
        for (EntityAITasks.EntityAITaskEntry entry : bee.tasks.taskEntries) {
            if (entry.priority != priority) continue;
            if (match != null) throw new IllegalStateException("More than one goal at the float priority");
            match = entry.action;
        }
        if (match == null) throw new IllegalStateException("Missing the registered float goal");
        return match;
    }

    private static void buildPool(WorldServer world, BlockPos base) {
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) for (int y = -2; y <= 4; y++) {
            boolean rim = Math.abs(x) == 2 || Math.abs(z) == 2;
            IBlockState block = (y == -2 || y <= 0 && rim ? Blocks.STONE : y <= 0 ? Blocks.WATER : Blocks.AIR).getDefaultState();
            set(world, base.add(x, y, z), block);
        }
    }

    private static void set(WorldServer world, BlockPos pos, IBlockState block) {
        world.setBlockState(pos, block, 2);
        if (world.getBlockState(pos) != block) throw new IllegalStateException("Cannot prepare the water pool at " + pos);
    }

    private static double[] position(EntityBee bee, BlockPos base) {
        return new double[] {bee.posX - base.getX(), bee.posY - base.getY(), bee.posZ - base.getZ()};
    }

    private static double[] velocity(EntityBee bee) {
        return new double[] {bee.motionX, bee.motionY, bee.motionZ};
    }
}
