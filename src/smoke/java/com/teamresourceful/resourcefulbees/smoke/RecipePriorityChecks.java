package com.teamresourceful.resourcefulbees.smoke;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.data.LegacyItemIds;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.block.Block;
import net.minecraft.entity.EntityList;
import net.minecraft.init.Blocks;
import net.minecraft.util.EnumFacing;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidStack;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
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
import java.util.Random;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

/** Reuse the priority JSON and actual machine input from the fixed NeoForge reference. */
final class RecipePriorityChecks {
    private static final String FIXTURE = "/breeder/priority-26.3/";
    private static final String PRIORITIES = "data/neoforge/recipe_priorities.json";
    private static final String META = "{\"pack\":{\"description\":\"Recipe priority smoke\",\"min_format\":101,\"max_format\":101}}";
    private static final String[] FEED = {"prismarine_shard", "ghast_tear", "rabbit_hide", "nautilus_shell", "echo_shard"};
    private static final String ID = "rb26_priority_probe";
    private static final ResourceLocation TEST_HONEY = new ResourceLocation("smokepack", "orchard/third_party_honey_fluid_source");
    private static final String SCOPE = "z_priority/"; // Default Flow Hive and Hive rules precede this path.
    private static final String EARLY = "a_early", LATE = "z_late";

    private RecipePriorityChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player) throws IOException {
        Path packs = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks");
        Path base = packs.resolve("00-priority-base"), overlay = packs.resolve("90-priority-overlay");
        BlockPos pos = player.getPosition().up(7).north(4);
        require(world.isAirBlock(pos), "Recipe priority fixture would overwrite " + pos);
        ItemStack previous = player.getHeldItemMainhand();
        try {
            try (BufferedReader files = new BufferedReader(new InputStreamReader(fixture("index.txt"), StandardCharsets.UTF_8))) {
                for (String file; (file = files.readLine()) != null;) {
                    copy(file, base.resolve("data/" + file));
                }
            }
            installMachineRecipes(base);
            meta(base);
            reload(world, player);
            ItemStack parent = BreederChecks.capture(world, player, PortContent.COAL_BEE, "Priority parent");
            verify(world, pos, parent, true, true, false, false, true);
            verifyMachines(world, player, pos.south(4), true);

            copy("merge.json", overlay.resolve(PRIORITIES));
            meta(overlay);
            reload(world, player);
            verify(world, pos, parent, true, true, false, true, true);

            copy("replace.json", overlay.resolve(PRIORITIES));
            reload(world, player);
            verify(world, pos, parent, true, true, false, true, false);
            verifyMachines(world, player, pos.south(4), false);

            // Removing only priority resources leaves all ten original recipe definitions in place.
            Files.delete(base.resolve(PRIORITIES));
            Files.delete(overlay.resolve("pack.mcmeta"));
            reload(world, player);
            verify(world, pos, parent, false, false, false, false, false);
            Files.delete(base.resolve("pack.mcmeta"));
            reload(world, player);
            FMLLog.log.info("[recipe priority smoke] PASS: five overlapping breeder pairs match the fixed reference with base, merge and replace; removal restored default order");
            FMLLog.log.info("[recipe priority smoke] PASS: Forge priorities and reset drive the chamber, generator, hand-cranked centrifuge, hive, flow hive and mutation pool");
        } finally {
            world.setBlockToAir(pos);
            player.setHeldItem(EnumHand.MAIN_HAND, previous);
        }
    }

    private static void installMachineRecipes(Path base) throws IOException {
        JsonObject priorities;
        try (InputStream in = fixture("base.json")) {
            priorities = new JsonParser().parse(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        for (int side = 0; side < 2; side++) {
            String path = SCOPE + (side == 0 ? EARLY : LATE);
            String item = side == 0 ? "minecraft:flint" : "minecraft:quartz";
            writeRecipe(base, "solidification", path, "{\"type\":\"resourcefulbees:solidification\",\"time\":1,"
                    + "\"fluid\":{\"ingredient\":\"" + TEST_HONEY + "\",\"amount\":1},\"result\":\"" + item + "\"}");
            writeRecipe(base, "generator", path, "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":\"" + TEST_HONEY + "\","
                    + "\"energyFillRate\":" + (side == 0 ? 13 : 31) + ",\"honeyDrainRate\":" + (side + 1) + "}");
            writeRecipe(base, "centrifuge", path, "{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"minecraft:gravel\","
                    + "\"rotations\":1,\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":\"" + item + "\"}}]}]}");
            writeRecipe(base, "flow", path, "{\"type\":\"resourcefulbees:flow_hive\",\"bees\":\"resourcefulbees:coal_bee\","
                    + "\"fluid\":{\"id\":\"resourcefulbees:honey_fluid_source\",\"amount\":" + (side == 0 ? 91 : 197) + "}}");
            writeRecipe(base, "hive", path, "{\"type\":\"resourcefulbees:hive\",\"bees\":\"resourcefulbees:coal_bee\","
                    + "\"hiveCombs\":{\"resourcefulbees:t4\":\"" + item + "\"},\"apiaryCombs\":{\"resourcefulbees:t1\":\"" + item + "\"}}");
            writeRecipe(base, "mutation", path, "{\"type\":\"resourcefulbees:mutation\",\"mutations\":[{\"input\":{\"type\":\"block\","
                    + "\"block\":{\"id\":\"minecraft:stone\"}},\"outputs\":[{\"type\":\"block\",\"block\":{\"id\":\"minecraft:ice\"}}]}]}");
        }
        for (String type : new String[]{"solidification", "generator", "centrifuge", "flow", "hive", "mutation"}) {
            // Keep all these paths after bundled files, so a late boosted match must beat a built-in too.
            priorities.getAsJsonObject("entries").addProperty(recipeId(type, SCOPE + LATE).toString(), 200);
        }
        Files.createDirectories(base.resolve(PRIORITIES).getParent());
        Files.write(base.resolve(PRIORITIES), priorities.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static void writeRecipe(Path pack, String type, String path, String json) throws IOException {
        Path file = pack.resolve("data/" + ID + "/recipe/" + recipeId(type, path).getResourcePath() + ".json");
        Files.createDirectories(file.getParent());
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
    }

    private static ResourceLocation recipeId(String type, String path) {
        return new ResourceLocation(ID, path + "_" + type);
    }

    private static void verifyMachines(WorldServer world, EntityPlayerMP player, BlockPos pos, boolean boosted) {
        BlockPos chamberPos = pos, generatorPos = pos.east(2), centrifugePos = pos.east(4), crankPos = centrifugePos.up();
        ItemStack expected = new ItemStack(boosted ? Items.QUARTZ : Items.FLINT);
        Fluid honey = HoneyContent.fromUpstream(TEST_HONEY);
        require(honey != null, "Missing local-bee smoke custom honey");
        try {
            install(world, chamberPos, SolidificationContent.CHAMBER);
            TileSolidificationChamber chamber = (TileSolidificationChamber) world.getTileEntity(chamberPos);
            require(chamber.tank().fill(new FluidStack(honey, 2), true) == 2, "Chamber did not accept probe fluid");
            chamber.update();
            require(ItemStack.areItemStacksEqual(expected, chamber.output().getStackInSlot(0))
                    && chamber.tank().getFluidAmount() == 1, "Chamber chose the wrong recipe priority");

            install(world, generatorPos, GeneratorContent.GENERATOR);
            TileHoneyGenerator generator = (TileHoneyGenerator) world.getTileEntity(generatorPos);
            require(generator.tank().fill(new FluidStack(honey, 10), true) == 10, "Generator did not accept probe fluid");
            generator.update();
            require(generator.energy().getEnergyStored() == (boosted ? 31 : 13)
                    && generator.tank().getFluidAmount() == (boosted ? 8 : 9), "Generator chose the wrong recipe priority");

            install(world, centrifugePos, CentrifugeContent.CENTRIFUGE);
            install(world, crankPos, CentrifugeContent.CRANK);
            TileCentrifuge centrifuge = (TileCentrifuge) world.getTileEntity(centrifugePos);
            ContainerCentrifuge menu = new ContainerCentrifuge(player.inventory, centrifuge);
            menu.getSlot(0).putStack(new ItemStack(Blocks.GRAVEL));
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            for (int i = 0; i < 8; i++) require(CentrifugeContent.CRANK.onBlockActivated(world, crankPos,
                    world.getBlockState(crankPos), player, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, .5F, .5F), "Crank activation failed");
            require(ItemStack.areItemStacksEqual(expected, menu.getSlot(1).getStack()) && menu.getSlot(0).getStack().isEmpty(),
                    "Centrifuge chose the wrong recipe priority");

            FluidStack output = FlowHiveRecipes.output(PortContent.COAL_BEE);
            require(output != null && output.amount == (boosted ? 197 : 250), "Flow hive chose the wrong recipe priority");
            EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
            require(bee != null, "Could not create the hive priority bee");
            if (boosted) require(ItemStack.areItemStacksEqual(expected, HiveRecipes.hiveOutput(HiveTier.FOUR, bee))
                    && ItemStack.areItemStacksEqual(expected, HiveRecipes.apiaryOutput(ApiaryTier.ONE, bee)), "Hive chose the wrong recipe priority");
            else require(!HiveRecipes.hiveOutput(HiveTier.FOUR, bee).isEmpty() && !HiveRecipes.apiaryOutput(ApiaryTier.ONE, bee).isEmpty()
                    && HiveRecipes.hiveOutput(HiveTier.FOUR, bee).getItem() != expected.getItem()
                    && HiveRecipes.apiaryOutput(ApiaryTier.ONE, bee).getItem() != expected.getItem(), "Hive did not restore its generated recipe");

            MutationRecipes.Recipe first = MutationRecipes.random(new Random(0) {
                @Override public int nextInt(int bound) { return 0; }
            });
            require(first != null && (boosted ? first.id.equals(recipeId("mutation", SCOPE + LATE))
                    : !first.id.getResourceDomain().equals(ID)), "Mutation pool ignored recipe priority order");
        } finally {
            for (BlockPos part : new BlockPos[]{chamberPos, generatorPos, crankPos, centrifugePos}) world.setBlockToAir(part);
        }
    }

    private static void install(WorldServer world, BlockPos pos, Block type) {
        require(world.isAirBlock(pos) && world.setBlockState(pos, type.getDefaultState()), "Machine priority fixture would overwrite " + pos);
    }

    private static void verify(WorldServer world, BlockPos pos, ItemStack parent, boolean... gold) {
        for (int i = 0; i < FEED.length; i++) {
            ItemStack feed = LegacyItemIds.requireItem(new ResourceLocation("minecraft", FEED[i]));
            BreederOverlapChecks.run(world, pos, parent, feed, 100, new ItemStack(gold[i] ? Items.GOLD_INGOT : Items.IRON_INGOT));
        }
    }

    private static void reload(WorldServer world, EntityPlayerMP player) {
        require(world.getMinecraftServer().getCommandManager().executeCommand(player, "/reload") == 1, "Recipe priority reload failed");
    }

    private static InputStream fixture(String name) {
        InputStream stream = RecipePriorityChecks.class.getResourceAsStream(FIXTURE + name);
        if (stream == null) throw new AssertionError("Missing priority fixture: " + name);
        return stream;
    }

    private static void copy(String name, Path destination) throws IOException {
        Files.createDirectories(destination.getParent());
        try (InputStream in = fixture(name)) {
            Files.copy(in, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void meta(Path pack) throws IOException {
        Files.write(pack.resolve("pack.mcmeta"), META.getBytes(StandardCharsets.UTF_8));
    }
}
