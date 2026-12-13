package com.teamresourceful.resourcefulbees.smoke.motion;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.honey.BlockHoneyLiquid;
import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityMinecartEmpty;
import net.minecraft.entity.passive.EntityPig;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.BlockFluidBase;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

/** Executes the stock move method in the same real Forge/FFD WorldServer as the older motion probes. */
final class HoneyHorizontalProbe {
    static void run(MinecraftServer server, WorldServer world, String mode,
                    BiConsumer<BlockPos, IBlockState> stage) throws IOException {
        List<String> rows = new ArrayList<>();
        BlockPos at = new BlockPos(7, 64, 7);
        for (HorizontalCase sample : HorizontalCase.matrix()) {
            stage.accept(at, state(sample.base));
            stage.accept(at.up(), state(sample.upper));
            stage.accept(at.west(), state(sample.west));
            Entity entity = actor(server, world, sample.actor);
            double x = at.getX() + sample.x, y = at.getY() + sample.y, z = at.getZ() + .5;
            entity.setPosition(x, y, z);
            entity.motionX = HorizontalCase.VX;
            entity.motionY = sample.initialVy();
            entity.motionZ = HorizontalCase.VZ;
            entity.move(sample.piston ? MoverType.PISTON : MoverType.SELF, sample.dx, sample.dy, sample.dz);
            // FFD's descending bubble column applies its own -0.03D in the collision callback.
            // In 26.3 that lives in a separate block-effects phase, outside this move sample.
            double vy = sample.initialVy() - (sample.upper == HorizontalCase.Cell.BUBBLE ? .03 : 0);
            rows.add(sample.observe("parity".equals(mode), entity.posX - x, entity.posY - y, entity.posZ - z,
                    entity.motionX, entity.motionY, entity.motionZ, entity.onGround, vy));
        }
        rows.add("PASS RB112 HONEY HORIZONTAL " + mode + ": " + rows.size() + " moves");
        Files.write(Paths.get("honey-horizontal-result.txt"), rows, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }

    private static Entity actor(MinecraftServer server, WorldServer world, HorizontalCase.Actor type) {
        switch (type) {
            case ITEM: return new EntityItem(world, 0, 64, 0, new ItemStack(Items.IRON_INGOT));
            case CART: return new EntityMinecartEmpty(world);
            case ORB: return new EntityXPOrb(world, 0, 64, 0, 1);
            case PLAYER: case FLYING: case GLIDING:
                EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(UUID.randomUUID(), "speed-probe"),
                        new PlayerInteractionManager(world));
                if (type == HorizontalCase.Actor.FLYING) player.capabilities.isFlying = player.capabilities.allowFlying = true;
                if (type == HorizontalCase.Actor.GLIDING) {
                    player.setElytraFlying();
                    if (!player.isElytraFlying()) throw new AssertionError("Missing Elytra flight flag");
                }
                return player;
            default:
                EntityPig pig = new EntityPig(world);
                pig.noClip = type == HorizontalCase.Actor.NO_CLIP;
                return pig;
        }
    }

    private static IBlockState state(HorizontalCase.Cell cell) {
        switch (cell) {
            case HONEY: return honey("honey");
            case RAINBOW: return honey("rainbow_honey");
            case NO_PUSH: return honey("motion_no_push_probe_honey");
            case NO_SWIM: return honey("motion_no_swim_probe_honey");
            case HONEY_FLOW: return honey("honey").withProperty(BlockFluidBase.LEVEL, 7);
            case WATER: return Blocks.WATER.getDefaultState();
            case WATER_FLOW: return Blocks.FLOWING_WATER.getDefaultState().withProperty(BlockLiquid.LEVEL, 7);
            case BUBBLE: return FFDBlocks.BUBBLE_COLUMN.getDefaultState();
            case LAVA: return Blocks.LAVA.getDefaultState();
            case STONE: return Blocks.STONE.getDefaultState();
            case RAIL: return Blocks.RAIL.getDefaultState();
            case AIR: return Blocks.AIR.getDefaultState();
            default: throw new AssertionError(cell);
        }
    }

    private static IBlockState honey(String path) {
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation("resourcefulbees", path + "_fluid_block"));
        if (!(block instanceof BlockHoneyLiquid)) throw new AssertionError("Missing registered RB fluid block " + path);
        return block.getDefaultState();
    }
}
