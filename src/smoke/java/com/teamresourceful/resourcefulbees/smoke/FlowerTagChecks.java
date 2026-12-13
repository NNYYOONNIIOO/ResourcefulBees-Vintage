package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.BlockFlower;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.ICommandManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.registry.FFDBlocks;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

/** The production flower matcher follows the world's data packs, not the client preview. */
final class FlowerTagChecks {
    private static final String PACK = "{\"pack\":{\"description\":\"flower tag smoke\",\"min_format\":101,\"max_format\":101}}";
    private static final String QUARTZ_TAG = "data/c/tags/block/storage_blocks/quartz.json";
    private static final String CATALYSTS = "data/rbtest/tags/block/nested/catalysts.json";
    private static final String NESTED = "{\"values\":[\"minecraft:sculk_catalyst\",{\"id\":\"rbtest:absent\",\"required\":false}]}";
    private static final String LAYER = "{\"values\":[\"#rbtest:nested/catalysts\"],\"remove\":[\"minecraft:quartz_block\"]}";

    private FlowerTagChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player) throws IOException {
        BlockPos poppy = player.getPosition().up(5).south(14);
        BlockPos orchid = poppy.east(2), catalyst = poppy.east(4), quartz = poppy.east(6);
        ICommandManager commands = world.getMinecraftServer().getCommandManager();
        Path packs = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks");
        Path lower = packs.resolve("flower-00-base"), upper = packs.resolve("flower-99-overlay");
        List<BlockPos> placed = new ArrayList<>();
        Entity entity = EntityList.createEntityByIDFromName(PortContent.id("nether_quartz_bee"), world);
        require(entity instanceof EntityResourcefulBee, "Missing the native tag-backed Quartz Bee fixture");
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        try {
            place(world, placed, poppy.down(), Blocks.DIRT.getDefaultState());
            place(world, placed, orchid.down(), Blocks.DIRT.getDefaultState());
            place(world, placed, poppy, Blocks.RED_FLOWER.getStateFromMeta(BlockFlower.EnumFlowerType.POPPY.getMeta()));
            place(world, placed, orchid, Blocks.RED_FLOWER.getStateFromMeta(BlockFlower.EnumFlowerType.BLUE_ORCHID.getMeta()));
            place(world, placed, catalyst, FFDBlocks.SCULK_CATALYST.getDefaultState());
            place(world, placed, quartz, Blocks.QUARTZ_BLOCK.getDefaultState());
            require(!bee.isFlower(poppy) && !bee.isFlower(catalyst) && !bee.isFlower(quartz),
                    "The empty bundled tag must not silently choose a flower block");

            write(lower.resolve("pack.mcmeta"), PACK);
            write(lower.resolve(QUARTZ_TAG), "{\"values\":[\"minecraft:poppy\",\"minecraft:quartz_block\"]}");
            write(upper.resolve("pack.mcmeta"), PACK);
            write(upper.resolve(QUARTZ_TAG), LAYER);
            write(upper.resolve(CATALYSTS), NESTED);
            require(commands.executeCommand(player, "/reload") == 1, "Could not reload the layered flower tags");
            require(bee.isFlower(poppy) && bee.isFlower(catalyst) && !bee.isFlower(orchid) && !bee.isFlower(quartz),
                    "Layering must bind the native FFD catalyst, remove quartz and keep legacy flower metadata distinct");

            BeeTraitData traits = BeeTraitRuntime.current(false);
            HiveRecipes.Prepared hive = HiveRecipes.current();
            write(upper.resolve(QUARTZ_TAG), "{\"replace\":true,\"values\":[\"#rbtest:nested/catalysts\",\"minecraft:blue_orchid\"]}");
            write(upper.resolve(CATALYSTS), "{\"values\":[\"rbtest:missing_required_block\"]}");
            commands.executeCommand(player, "/reload"); // Forge counts a cancelled command as handled.
            require(BeeTraitRuntime.current(false) == traits
                            && HiveRecipes.current() == hive && bee.isFlower(poppy) && bee.isFlower(catalyst) && !bee.isFlower(orchid),
                    "A required invalid flower tag must not partially publish recipes, traits or block tags");

            write(upper.resolve(CATALYSTS), NESTED);
            require(commands.executeCommand(player, "/reload") == 1 && !bee.isFlower(poppy) && bee.isFlower(orchid)
                            && bee.isFlower(catalyst) && !bee.isFlower(quartz),
                    "A replacement must switch the existing bee to the new exact flower variants");

            Files.delete(upper.resolve("pack.mcmeta"));
            Files.delete(lower.resolve("pack.mcmeta"));
            require(commands.executeCommand(player, "/reload") == 1 && !bee.isFlower(poppy)
                            && !bee.isFlower(orchid) && !bee.isFlower(catalyst) && !bee.isFlower(quartz),
                    "Removing flower packs failed to restore the original empty tag");
            FMLLog.log.info("[flower tag smoke] PASS: live bee switched between layered flattened flowers and native FFD catalyst; rollback and removal verified");
        } finally {
            Files.deleteIfExists(upper.resolve("pack.mcmeta"));
            Files.deleteIfExists(lower.resolve("pack.mcmeta"));
            for (int i = placed.size() - 1; i >= 0; i--) world.setBlockToAir(placed.get(i));
        }
    }

    private static void place(WorldServer world, List<BlockPos> placed, BlockPos pos, IBlockState state) {
        require(world.isBlockLoaded(pos) && world.isAirBlock(pos) && world.setBlockState(pos, state),
                "Could not place flower-tag fixture at " + pos);
        placed.add(pos);
    }

    private static void write(Path path, String json) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, json.getBytes(StandardCharsets.UTF_8));
    }
}
