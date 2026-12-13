package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** The same overlapping resources as the fixed 26.3 GameTest, applied to a live Forge tile. */
final class BreederOverlapChecks {
    private static final String FIXTURE = "/breeder/overlap-26.3/";
    private static final String METADATA = "{\"pack\":{\"description\":\"Breeder ordering smoke\",\"min_format\":101,\"max_format\":101}}";
    private static final String PREFIX_EXTRA = "zz_order/recipe/prefix-extra.json";

    private BreederOverlapChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player) throws IOException {
        Path packs = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks");
        Path base = packs.resolve("01-breeder-overlap");
        Path override = packs.resolve("99-breeder-overlap");
        BlockPos pos = player.getPosition().up(7).north(4);
        require(world.isAirBlock(pos), "Breeder overlap fixture would overwrite " + pos);
        ItemStack previous = player.getHeldItemMainhand();
        try {
            try (BufferedReader files = new BufferedReader(new InputStreamReader(fixture("index.txt"), StandardCharsets.UTF_8))) {
                for (String file; (file = files.readLine()) != null;) {
                    Path destination = base.resolve("data/" + file);
                    Files.createDirectories(destination.getParent());
                    try (InputStream json = fixture(file)) {
                        Files.copy(json, destination, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
            write(base.resolve("pack.mcmeta"), METADATA);
            reload(world, player);
            ItemStack coal = BreederChecks.capture(world, player, PortContent.COAL_BEE, "Coal overlap parent");
            ItemStack jar = new ItemStack(BeeContainers.jar());
            ItemStack poppies = new ItemStack(Blocks.RED_FLOWER, 4, 0);
            ItemStack flint = new ItemStack(Items.FLINT);
            run(world, pos, coal, poppies, 100, new ItemStack(Items.DIAMOND));
            run(world, pos, jar, flint, 100, new ItemStack(Items.GOLD_INGOT));
            run(world, pos, jar, new ItemStack(Items.STICK), 100, new ItemStack(Items.COAL, 1, 1));
            run(world, pos, jar, new ItemStack(Items.FEATHER), 100, new ItemStack(Items.IRON_INGOT));

            TileBreeder inFlight = load(world, pos, jar, flint);
            tick(inFlight, 40);
            JsonObject replacement;
            try (InputStream in = fixture(PREFIX_EXTRA)) {
                replacement = new JsonParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            }
            replacement.addProperty("time", 120);
            replacement.getAsJsonArray("outputs").get(0).getAsJsonObject().addProperty("child", "minecraft:quartz");
            Path replaced = override.resolve("data/" + PREFIX_EXTRA);
            write(replaced, replacement.toString());
            write(override.resolve("pack.mcmeta"), METADATA);
            reload(world, player);
            require(inFlight.end(0) == 100 && inFlight.elapsed(0) == 40, "Reload invalidated the running breeder cache");
            finish(inFlight, jar, 60, new ItemStack(Items.GOLD_INGOT));
            run(world, pos, jar, flint, 120, new ItemStack(Items.QUARTZ));

            write(replaced, "{\"type\":\"resourcefulbees:breeder\",\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}");
            reload(world, player);
            run(world, pos, jar, flint, 100, new ItemStack(Items.EMERALD));
            // Without either pack, the built-in family wins again and plain jars/flint have no match.
            Files.delete(override.resolve("pack.mcmeta"));
            Files.delete(base.resolve("pack.mcmeta"));
            reload(world, player);
            TileBreeder builtIn = load(world, pos, coal, poppies);
            require(builtIn.end(0) == 2400, "Bundled coal recipe was not restored");
            tick(builtIn, 2399);
            require(builtIn.items().getStackInSlot(TileBreeder.OUTPUT_START).isEmpty(), "Early bundled output");
            builtIn.update();
            require(PortContent.COAL_BEE.equals(ItemBeeJar.species(builtIn.items().getStackInSlot(TileBreeder.OUTPUT_START))),
                    "Pack removal did not restore the coal bee jar output");
            TileBreeder unmatched = load(world, pos, jar, flint);
            tick(unmatched, 120);
            require(unmatched.elapsed(0) == 0 && unmatched.end(0) == 0 && unmatched.items().getStackInSlot(TileBreeder.OUTPUT_START).isEmpty(),
                    "Pack removal left a stale breeder match on a fresh tile");
            FMLLog.log.info("[local bee smoke] Verified 26.3 breeder file order, exact-ID override, in-flight cache, disabled winner and pack removal");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, previous);
            world.setBlockToAir(pos);
        }
    }

    static void run(WorldServer world, BlockPos pos, ItemStack parent, ItemStack feed, int duration, ItemStack expected) {
        TileBreeder tile = load(world, pos, parent, feed);
        require(tile.end(0) == duration, "Wrong match duration for " + feed + ": " + tile.end(0));
        finish(tile, parent, duration, expected);
    }

    private static TileBreeder load(WorldServer world, BlockPos pos, ItemStack parent, ItemStack feed) {
        world.setBlockToAir(pos);
        require(world.setBlockState(pos, BreederContent.BREEDER.getDefaultState()), "Failed to place breeder at " + pos);
        TileBreeder tile = (TileBreeder) world.getTileEntity(pos);
        require(tile != null, "Missing breeder tile");
        int start = TileBreeder.start(0);
        tile.items().setStackInSlot(start, parent.copy());
        tile.items().setStackInSlot(start + 1, feed.copy());
        tile.items().setStackInSlot(start + 2, parent.copy());
        tile.items().setStackInSlot(start + 3, feed.copy());
        tile.items().setStackInSlot(start + 4, new ItemStack(BeeContainers.jar()));
        return tile;
    }

    private static void finish(TileBreeder tile, ItemStack parent, int remaining, ItemStack expected) {
        tick(tile, remaining - 1);
        require(tile.items().getStackInSlot(TileBreeder.OUTPUT_START).isEmpty(), "Early output for " + expected);
        tile.update();
        ItemStack child = tile.items().getStackInSlot(TileBreeder.OUTPUT_START);
        require(ItemStack.areItemStacksEqual(expected, child), "Expected " + expected + " but breeder made " + child);
        int start = TileBreeder.start(0);
        require(ItemStack.areItemStacksEqual(parent, tile.items().getStackInSlot(start))
                        && ItemStack.areItemStacksEqual(parent, tile.items().getStackInSlot(start + 2))
                        && tile.items().getStackInSlot(start + 1).isEmpty() && tile.items().getStackInSlot(start + 3).isEmpty()
                        && tile.items().getStackInSlot(start + 4).isEmpty(), "Breeder overlap committed the wrong inputs");
        for (int i = TileBreeder.OUTPUT_START + 1; i < TileBreeder.SLOTS; i++) {
            require(tile.items().getStackInSlot(i).isEmpty(), "Breeder overlap produced an extra output");
        }
    }

    private static void tick(TileBreeder tile, int ticks) {
        for (int i = 0; i < ticks; i++) tile.update();
    }

    private static void reload(WorldServer world, EntityPlayerMP player) {
        require(world.getMinecraftServer().getCommandManager().executeCommand(player, "/reload") == 1, "Breeder overlap reload failed");
    }

    private static InputStream fixture(String name) {
        InputStream stream = BreederOverlapChecks.class.getResourceAsStream(FIXTURE + name);
        if (stream == null) throw new AssertionError("Missing fixture: " + name);
        return stream;
    }

    private static void write(Path path, String json) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, json.getBytes(StandardCharsets.UTF_8));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
