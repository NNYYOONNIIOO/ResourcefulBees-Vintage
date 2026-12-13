package local.rb26.item;

import com.teamresourceful.resourcefulbees.smoke.motion.HorizontalCase;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.animal.pig.Pig;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.vehicle.minecart.Minecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.phys.Vec3;

/** Runs only the movement phase on the pinned release; no current/contact, vehicle travel or buoyancy step. */
final class HoneyHorizontalReference {
    static void run(GameTestHelper helper, Path profile) {
        ServerLevel world = helper.getLevel();
        var chunk = ChunkPos.containing(helper.absolutePos(BlockPos.ZERO));
        var at = new BlockPos(chunk.getMinBlockX() + 7, 64, chunk.getMinBlockZ() + 7);
        List<String> rows = new ArrayList<>();
        rows.add("mode=GameTestServer dedicated=false published=false version=26.3");
        for (HorizontalCase sample : HorizontalCase.matrix()) {
            set(world, at, state(sample.base));
            set(world, at.above(), state(sample.upper));
            set(world, at.west(), state(sample.west));
            Entity entity = actor(helper, world, sample.actor);
            double x = at.getX() + sample.x, y = at.getY() + sample.y, z = at.getZ() + .5;
            entity.setPos(x, y, z);
            entity.setDeltaMovement(HorizontalCase.VX, sample.initialVy(), HorizontalCase.VZ);
            entity.move(sample.piston ? MoverType.PISTON : MoverType.SELF, new Vec3(sample.dx, sample.dy, sample.dz));
            if (sample.supported() && !entity.isSupportedBy(at.west())) throw new AssertionError("Missing modern side support");
            var speed = entity.getDeltaMovement();
            rows.add(sample.observe(true, entity.getX() - x, entity.getY() - y, entity.getZ() - z,
                    speed.x, speed.y, speed.z, entity.onGround(), sample.initialVy()));
        }
        rows.add("PASS RB26 HONEY HORIZONTAL: " + (rows.size() - 1) + " moves");
        try {
            Files.write(profile.resolve("honey-horizontal-evidence.txt"), rows, StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }

    private static void set(ServerLevel world, BlockPos pos, BlockState state) {
        if (world.getBlockState(pos) != state) world.setBlock(pos, state, Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SKIP_ON_PLACE);
        if (world.getBlockState(pos) != state) throw new AssertionError("Incorrect staged block at " + pos + ": " + state);
    }

    private static Entity actor(GameTestHelper helper, ServerLevel world, HorizontalCase.Actor type) {
        return switch (type) {
            case ITEM -> new ItemEntity(world, 0, 64, 0, new ItemStack(Items.IRON_INGOT));
            case CART -> new Minecart(EntityTypes.MINECART, world);
            case ORB -> new ExperienceOrb(world, 0, 64, 0, 1);
            case PLAYER, FLYING, GLIDING -> {
                var player = helper.makeMockPlayer(type == HorizontalCase.Actor.FLYING ? GameType.CREATIVE : GameType.SURVIVAL);
                if (type == HorizontalCase.Actor.FLYING) player.getAbilities().flying = true;
                if (type == HorizontalCase.Actor.GLIDING) {
                    player.startFallFlying();
                    if (!player.isFallFlying()) throw new AssertionError("Missing Elytra flight flag");
                }
                yield player;
            }
            default -> {
                var pig = new Pig(EntityTypes.PIG, world);
                pig.noPhysics = type == HorizontalCase.Actor.NO_CLIP;
                yield pig;
            }
        };
    }

    private static BlockState state(HorizontalCase.Cell cell) {
        return switch (cell) {
            case HONEY -> honey("honey", false);
            case RAINBOW -> honey("rainbow_honey", false);
            case NO_PUSH -> honey("motion_no_push_probe_honey", false);
            case NO_SWIM -> honey("motion_no_swim_probe_honey", false);
            case HONEY_FLOW -> honey("honey", true);
            case WATER -> Blocks.WATER.defaultBlockState();
            case WATER_FLOW -> Fluids.FLOWING_WATER.getFlowing(1, false).createLegacyBlock();
            case BUBBLE -> Blocks.BUBBLE_COLUMN.defaultBlockState();
            case LAVA -> Blocks.LAVA.defaultBlockState();
            case STONE -> Blocks.STONE.defaultBlockState();
            case RAIL -> Blocks.RAIL.defaultBlockState();
            case AIR -> Blocks.AIR.defaultBlockState();
        };
    }

    private static BlockState honey(String path, boolean flow) {
        var fluid = BuiltInRegistries.FLUID.getValue(Identifier.fromNamespaceAndPath("resourcefulbees", path + "_fluid_source"));
        if (!(fluid instanceof FlowingFluid honey)) throw new AssertionError("Missing registered RB fluid " + path);
        var state = (flow ? honey.getFlowing(1, false) : honey.defaultFluidState()).createLegacyBlock();
        var id = Identifier.fromNamespaceAndPath("resourcefulbees", path + "_fluid_block");
        if (BuiltInRegistries.BLOCK.getValue(id) != state.getBlock() || state.getBlock().getSpeedFactor() != 0.15F) {
            throw new AssertionError("Unexpected registered honey block factor: " + id + " / " + state);
        }
        return state;
    }
}
