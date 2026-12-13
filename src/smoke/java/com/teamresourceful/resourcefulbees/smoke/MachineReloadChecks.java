package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.breeder.BreederRecipes;
import com.teamresourceful.resourcefulbees.breeder.TileBreeder;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeRecipes;
import com.teamresourceful.resourcefulbees.centrifuge.ContainerCentrifuge;
import com.teamresourceful.resourcefulbees.centrifuge.TileCentrifuge;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.generator.HoneyGeneratorRecipes;
import com.teamresourceful.resourcefulbees.generator.TileHoneyGenerator;
import com.teamresourceful.resourcefulbees.hive.HiveRecipes;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import com.teamresourceful.resourcefulbees.registry.BreederContent;
import com.teamresourceful.resourcefulbees.registry.CentrifugeContent;
import com.teamresourceful.resourcefulbees.registry.GeneratorContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.SolidificationContent;
import com.teamresourceful.resourcefulbees.solidification.SolidificationRecipes;
import com.teamresourceful.resourcefulbees.solidification.TileSolidificationChamber;
import net.minecraft.block.Block;
import net.minecraft.command.ICommandManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class MachineReloadChecks {
    private static final String CUSTOM = "orchard/third_party_honey";
    private static final ResourceLocation CUSTOM_HONEY = new ResourceLocation("smokepack", CUSTOM + "_fluid_source");
    private static final ResourceLocation CUSTOM_BLOCK = new ResourceLocation("smokepack", CUSTOM + "_block");
    private static final ResourceLocation COAL = PortContent.id("breeder/coal_bee_coal_bee_coal_bee");
    private static final ResourceLocation NATIVE_BREEDING = new ResourceLocation("rbtest", "breeder/native_carbon");
    private static final long JAR_TIME = 4_294_967_337L;
    private static final Path JAR_CHEST = Paths.get("machine-breeder-jar-position.txt");
    private static final ResourceLocation CAPTURED_BREEDING = new ResourceLocation("rbtest", "breeder/captured_snapshot");
    private static final ResourceLocation COMPONENT_BREEDING = new ResourceLocation("rbtest", "breeder/component_templates");
    private static final String CUSTOM_DATA = "minecraft:custom_data";
    private static final ResourceLocation PIG = new ResourceLocation("minecraft", "pig");
    private static final UUID CAPTURED_UUID = UUID.fromString("289faa39-5218-4b12-865f-fca9236a41fd");
    private static final long CAPTURE_TIME = 2530L;
    private static final int CAPTURE_ELAPSED = 12;
    private static final ResourceLocation CHAMBER = PortContent.id("solidification/smokepack/" + CUSTOM + "_block");
    private static final ResourceLocation GENERATOR = new ResourceLocation("rbtest", "nested/orchard_fuel");
    private static final ResourceLocation CENTRIFUGE = new ResourceLocation("rbtest", "nested/gravel_centrifuge");
    private static final ResourceLocation DISABLED = new ResourceLocation("rbtest", "nested/disabled_centrifuge");
    private static final ResourceLocation HIVE = new ResourceLocation("rbtest", "hive/000_machine_nectar");
    private static final ResourceLocation MUTATION = new ResourceLocation("rbtest", "nested/stone_to_ice");
    private static final ResourceLocation MARKER = new ResourceLocation("rbtest", "machine_marker");

    private MachineReloadChecks() {}

    static void verify(WorldServer world, EntityPlayerMP player, Path exports) throws IOException {
        ICommandManager commands = world.getMinecraftServer().getCommandManager();
        Path packs = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/machine-fixture");
        Path metadata = packs.resolve("pack.mcmeta");
        Path marker = packs.resolve("data/rbtest/resourcefulbees/traits/machine_marker.json");
        Path flow = packs.resolve("data/resourcefulbees/recipe/flowhive/honey.json");
        Path mutation = packs.resolve("data/rbtest/recipe/nested/stone_to_ice.json");
        Path centrifugeFile = packs.resolve("data/rbtest/recipe/nested/gravel_centrifuge.json");
        Path hiveFile = packs.resolve("data/rbtest/recipe/hive/000_machine_nectar.json");
        Fluid honey = HoneyContent.fromUpstream(CUSTOM_HONEY);
        FluidStack originalFlow = FlowHiveRecipes.output(PortContent.COAL_BEE);
        BreederRecipes.Recipe originalCoal = coal();
        require(originalFlow != null && originalFlow.amount == 250 && honey != null && originalCoal != null
                && !SolidificationRecipes.current().ids().contains(CHAMBER), "Wrong bundled machine snapshot at startup");

        write(metadata, "{\"pack\":{\"description\":\"machine reload smoke\",\"min_format\":101,\"max_format\":101}}");
        String breederExport = new String(Files.readAllBytes(exports.resolve(GenerateCommandChecks.BREEDER)), StandardCharsets.UTF_8);
        require(breederExport.contains("\"minecraft:poppy\""), "Expected the original generated breeder feed");
        write(packs.resolve(GenerateCommandChecks.BREEDER), breederExport.replace("\"minecraft:poppy\"", "\"#rbtest:parent_flowers\""));
        write(packs.resolve("data/rbtest/recipe/breeder/native_carbon.json"), nativeBreeding());
        copyBreederFixture(packs.resolve("data/rbtest/recipe/breeder/captured_snapshot.json"), "upstream-26.3-captured-jar.json");
        copyBreederFixture(packs.resolve("data/rbtest/recipe/breeder/component_templates.json"), "component-templates-26.3.json");
        copyExport(exports, packs, GenerateCommandChecks.CHAMBER);
        Path carbon = packs.resolve("data/rbtest/tags/item/carbon.json");
        String validCarbon = "{\"values\":[\"minecraft:coal\",\"minecraft:charcoal\"],\"remove\":[\"minecraft:coal\"]}";
        write(carbon, validCarbon);
        write(packs.resolve("data/rbtest/tags/item/nested/gravel.json"),
                "{\"values\":[\"minecraft:gravel\",\"#rbtest:carbon\",\"#resourcefulbees:waxed_tool_materials\"]}");
        write(packs.resolve("data/rbtest/tags/item/parent_flowers.json"), "{\"values\":[\"minecraft:poppy\"]}");
        write(marker, "{}");
        write(packs.resolve("data/rbtest/tags/fluid/orchard.json"), "{\"values\":[\"" + CUSTOM_HONEY + "\"]}");
        write(packs.resolve("data/rbtest/tags/fluid/fuel.json"), "{\"values\":[\"#rbtest:orchard\"]}");
        write(packs.resolve("data/rbtest/recipe/nested/orchard_fuel.json"),
                "{\"type\":\"resourcefulbees:honey_gen\",\"honey\":\"#rbtest:fuel\",\"energyFillRate\":81,\"honeyDrainRate\":3}");
        write(packs.resolve("data/rbtest/tags/entity_type/nested/all_test_bees.json"),
                "{\"values\":[\"#rbtest:native_bees\",\"resourcefulbees:coal_bee\"]}");
        write(packs.resolve("data/rbtest/tags/entity_type/native_bees.json"), "{\"values\":[\"minecraft:bee\"]}");
        write(flow, flow(420));
        write(hiveFile, hive("minecraft:flint"));
        write(centrifugeFile, centrifuge(3));
        write(packs.resolve("data/rbtest/recipe/nested/disabled_centrifuge.json"),
                "{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":false,"
                        + "\"neoforge:conditions\":[{\"type\":\"neoforge:never\"}]}");
        String validMutation = "{\"type\":\"resourcefulbees:mutation\",\"mutations\":[{\"input\":{\"type\":\"block\","
                + "\"block\":{\"id\":\"minecraft:stone\"}},\"outputs\":[{\"type\":\"block\",\"block\":{\"id\":\"minecraft:ice\"}}]}]}";
        write(mutation, validMutation);
        require(commands.executeCommand(player, "/reload") == 1, "Generated and hand-authored machine recipes did not reload");
        BeeTraitData trait = BeeTraitRuntime.current(false);
        SolidificationRecipes.Prepared chamber = SolidificationRecipes.current();
        HoneyGeneratorRecipes.Prepared generator = HoneyGeneratorRecipes.current();
        BreederRecipes.Snapshot breeder = BreederRecipes.active();
        List<FlowHiveRecipes.Recipe> flows = FlowHiveRecipes.all();
        CentrifugeRecipes.Prepared centrifuge = CentrifugeRecipes.current();
        HiveRecipes.Prepared hive = HiveRecipes.current();
        Map<ResourceLocation, MutationRecipes.Recipe> mutations = MutationRecipes.all();
        require(trait != null && trait.traitIds().contains(MARKER) && chamber.ids().contains(CHAMBER)
                        && generator.ids().contains(GENERATOR) && coal() != null && coal() != originalCoal
                        && centrifuge.ids().contains(CENTRIFUGE) && !centrifuge.ids().contains(DISABLED) && hive.ids().contains(HIVE),
                "The winning recipe or trait files were not published");
        FluidStack reloadedFlow = FlowHiveRecipes.output(PortContent.COAL_BEE);
        FluidStack nativeFlow = FlowHiveRecipes.output(FFDEntities.BEE_ID);
        require(reloadedFlow != null && reloadedFlow.getFluid() == honey && reloadedFlow.amount == 420
                        && nativeFlow != null && nativeFlow.isFluidStackIdentical(reloadedFlow)
                        && flows.stream().filter(recipe -> recipe.id.equals(PortContent.id("flowhive/honey"))).count() == 1,
                "Winning flow hive recipe or its native bee tag binding was not used");
        BreederDisplay nativeRow = breeder.displays().stream().filter(row -> NATIVE_BREEDING.equals(row.recipe)).findFirst()
                .orElseThrow(() -> new AssertionError("Reloaded native breeder recipe has no bound display"));
        require(nativeRow.first.jar.capturedBees.contains(FFDEntities.BEE_ID) && FFDEntities.BEE_ID.equals(nativeRow.childBee)
                        && nativeRow.first.feed.stacks().size() == 1 && nativeRow.first.feed.stacks().get(0).getMetadata() == 0
                        && nativeRow.second.feed.stacks().size() == 2,
                "Native bee binding or flattened food alternatives were not published to the breeder display");
        verifyJarMetadata(nativeRow.child());
        BreederDisplay capturedRow = breeder.displays().stream().filter(row -> CAPTURED_BREEDING.equals(row.recipe)).findFirst()
                .orElseThrow(() -> new AssertionError("Reloaded captured jar recipe has no bound display"));
        verifyCapturedMetadata(capturedRow.child());
        verifyMachineUse(world, player, honey, mutations.get(MUTATION));
        verifyCentrifuge(world, player);
        HiveRecipeChecks.deliver(world, player);
        Item wax = ForgeRegistries.ITEMS.getValue(PortContent.id("wax"));
        require(wax != null && CentrifugeRecipes.forManualInput(new ItemStack(wax)) != null
                        && CentrifugeRecipes.forManualInput(new ItemStack(Items.COAL, 1, 1)) != null
                        && CentrifugeRecipes.forManualInput(new ItemStack(Items.COAL, 1, 0)) == null,
                "The nested pack and original wax tags did not preserve flattened item IDs");

        write(flow, flow(421)); // Each rejected reload also carries a valid flow and trait change.
        write(centrifugeFile, centrifuge(4));
        write(hiveFile, hive("minecraft:stick"));
        Files.delete(marker); // Another valid change, this time in the trait snapshot.
        write(mutation, "{\"type\":\"resourcefulbees:mutation\",\"mutations\":[{}]}");
        commands.executeCommand(player, "/reload");
        require(BeeTraitRuntime.current(false) == trait && SolidificationRecipes.current() == chamber
                        && HoneyGeneratorRecipes.current() == generator && BreederRecipes.active() == breeder
                        && FlowHiveRecipes.all() == flows && CentrifugeRecipes.current() == centrifuge
                        && HiveRecipes.current() == hive && MutationRecipes.all() == mutations,
                "Invalid mutation partially published recipes or traits");

        write(mutation, validMutation);
        write(centrifugeFile, centrifuge(4).replace("minecraft:flint", "rbtest:nonexistent_item"));
        commands.executeCommand(player, "/reload");
        require(BeeTraitRuntime.current(false) == trait && SolidificationRecipes.current() == chamber
                        && HoneyGeneratorRecipes.current() == generator && BreederRecipes.active() == breeder
                        && FlowHiveRecipes.all() == flows && CentrifugeRecipes.current() == centrifuge
                        && HiveRecipes.current() == hive && MutationRecipes.all() == mutations,
                "Invalid centrifuge partially published recipes or traits");

        write(centrifugeFile, centrifuge(4));
        write(carbon, "{\"values\":[\"rbtest:missing_carbon\"]}");
        commands.executeCommand(player, "/reload");
        require(BeeTraitRuntime.current(false) == trait && SolidificationRecipes.current() == chamber
                        && HoneyGeneratorRecipes.current() == generator && BreederRecipes.active() == breeder
                        && FlowHiveRecipes.all() == flows && CentrifugeRecipes.current() == centrifuge
                        && HiveRecipes.current() == hive && MutationRecipes.all() == mutations,
                "Invalid item tag partially published recipes or traits");

        write(carbon, validCarbon);
        write(hiveFile, hive("rbtest:missing_nectar"));
        commands.executeCommand(player, "/reload");
        require(BeeTraitRuntime.current(false) == trait && SolidificationRecipes.current() == chamber
                        && HoneyGeneratorRecipes.current() == generator && BreederRecipes.active() == breeder
                        && FlowHiveRecipes.all() == flows && CentrifugeRecipes.current() == centrifuge
                        && HiveRecipes.current() == hive && MutationRecipes.all() == mutations,
                "Invalid hive output partially published recipes or traits");

        Files.delete(metadata);
        require(commands.executeCommand(player, "/reload") == 1, "Removing the machine pack did not reload");
        FluidStack restored = FlowHiveRecipes.output(PortContent.COAL_BEE);
        require(!BeeTraitRuntime.current(false).traitIds().contains(MARKER)
                        && !SolidificationRecipes.current().ids().contains(CHAMBER)
                        && !HoneyGeneratorRecipes.current().ids().contains(GENERATOR)
                        && !CentrifugeRecipes.current().ids().contains(CENTRIFUGE)
                        && BreederRecipes.all().stream().noneMatch(recipe -> NATIVE_BREEDING.equals(recipe.id)
                                || CAPTURED_BREEDING.equals(recipe.id) || COMPONENT_BREEDING.equals(recipe.id))
                        && !HiveRecipes.current().ids().contains(HIVE)
                        && HiveRecipes.current().ids().contains(PortContent.id("hive/vanilla_hive_output"))
                        && coal() != null && coal() != breeder.all().stream().filter(recipe -> recipe.id.equals(COAL)).findFirst().orElse(null)
                        && restored != null && restored.isFluidStackIdentical(originalFlow) && MutationRecipes.get(MUTATION) == null,
                "Removing the machine pack leaked a custom definition or did not restore bundled data");
        FMLLog.log.info("[machine reload smoke] PASS: imported breeder/chamber recipes ran in-world; centrifuge item/fluid, generator tag fuel and mutation ran; layered item/entity tags, nest and apiary output, four rollbacks and removal verified");
    }

    private static void verifyMachineUse(WorldServer world, EntityPlayerMP player, Fluid honey, MutationRecipes.Recipe mutation)
            throws IOException {
        BlockPos chamberPos = player.getPosition().up(4).east(12), generatorPos = chamberPos.east(2),
                breederPos = chamberPos.east(4), stone = chamberPos.east(6);
        ItemStack previous = player.getHeldItemMainhand();
        try {
            install(world, chamberPos, SolidificationContent.CHAMBER);
            TileSolidificationChamber chamber = (TileSolidificationChamber) world.getTileEntity(chamberPos);
            require(chamber != null && chamber.tank().fill(new FluidStack(honey, 1000), true) == 1000,
                    "Could not insert the custom honey into the chamber");
            for (int i = 0; i < 200; i++) chamber.update();
            Item product = ForgeRegistries.ITEMS.getValue(CUSTOM_BLOCK);
            require(product != null && chamber.output().getStackInSlot(0).getItem() == product && chamber.tank().getFluidAmount() == 0,
                    "The generated chamber recipe did not produce the registered custom honey block");

            install(world, generatorPos, GeneratorContent.GENERATOR);
            TileHoneyGenerator generator = (TileHoneyGenerator) world.getTileEntity(generatorPos);
            require(generator != null && generator.tank().fill(new FluidStack(honey, 20), true) == 20,
                    "Could not insert the custom honey into the generator");
            generator.update();
            require(generator.energy().getEnergyStored() == 81 && generator.tank().getFluidAmount() == 17,
                    "The generator did not use the nested tag or the reloaded fuel rates");

            install(world, breederPos, BreederContent.BREEDER);
            TileBreeder breeder = (TileBreeder) world.getTileEntity(breederPos);
            require(breeder != null, "Breeder tile did not install");
            breeder.items().setStackInSlot(1, BreederChecks.capture(world, player, "coal_bee", "Pack parent 1"));
            breeder.items().setStackInSlot(2, new ItemStack(Blocks.RED_FLOWER, 4, 1)); // Blue orchid, not the tagged poppy.
            breeder.items().setStackInSlot(3, BreederChecks.capture(world, player, "coal_bee", "Pack parent 2"));
            breeder.items().setStackInSlot(4, new ItemStack(Blocks.RED_FLOWER, 4, 0));
            breeder.items().setStackInSlot(5, new ItemStack(BeeContainers.jar()));
            require(breeder.end(0) == 0, "The tag incorrectly accepted another metadata of the same flower item");
            breeder.items().setStackInSlot(2, new ItemStack(Blocks.RED_FLOWER, 4, 0));
            require(breeder.end(0) == 2400, "Imported breeder recipe did not match the parent flowers in the tag");
            for (int i = 0; i < 2400; i++) breeder.update();
            require(PortContent.COAL_BEE.equals(ItemBeeJar.species(breeder.items().getStackInSlot(11)))
                            && breeder.items().getStackInSlot(2).isEmpty() && breeder.items().getStackInSlot(4).isEmpty(),
                    "Generated recipe did not deliver the coal bee jar and consume both feeds");

            BlockPos jarChest = verifyNativeBreeder(world, player, breeder);
            verifyCapturedBreeder(world, player, breeder, jarChest);
            verifyComponentBreeder(world, player, breeder, jarChest);
            install(world, stone, Blocks.STONE);
            require(mutation != null && mutation.apply(world, stone.up()) && world.getBlockState(stone).getBlock() == Blocks.ICE,
                    "Reloaded mutation did not transform a world block");
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, previous);
            for (BlockPos pos : new BlockPos[]{chamberPos, generatorPos, breederPos, stone}) world.setBlockToAir(pos);
        }
    }

    private static BlockPos verifyNativeBreeder(WorldServer world, EntityPlayerMP player, TileBreeder breeder) throws IOException {
        int start = TileBreeder.start(1);
        ItemStack nativeParent = BreederChecks.capture(world, player, FFDEntities.BEE_ID, "Native pack parent");
        ItemStack coalParent = BreederChecks.capture(world, player, "coal_bee", "Resource pack parent");
        breeder.items().setStackInSlot(start, nativeParent);
        breeder.items().setStackInSlot(start + 1, new ItemStack(Items.COAL, 2, 1));
        breeder.items().setStackInSlot(start + 2, coalParent);
        breeder.items().setStackInSlot(start + 3, new ItemStack(Blocks.RED_FLOWER, 1, 1));
        breeder.items().setStackInSlot(start + 4, new ItemStack(BeeContainers.jar()));
        require(breeder.end(1) == 0, "The direct coal ID incorrectly accepted charcoal in a real machine slot");
        breeder.items().setStackInSlot(start + 3, new ItemStack(Blocks.RED_FLOWER));
        breeder.items().setStackInSlot(start + 1, new ItemStack(Items.COAL, 2, 0));
        require(breeder.end(1) == 0, "The array incorrectly accepted poppy instead of blue orchid");
        breeder.items().setStackInSlot(start + 3, new ItemStack(Blocks.RED_FLOWER, 1, 1));
        require(breeder.end(1) == 100, "The 26.3 identifiers did not bind to the captured FFD parent and both feeds");
        for (int i = 0; i < 99; i++) breeder.update();
        int output = TileBreeder.OUTPUT_START + 1; // The original coal recipe already used the first output slot.
        require(breeder.items().getStackInSlot(output).isEmpty(), "The native recipe completed too early");
        breeder.update();
        ItemStack jar = breeder.items().getStackInSlot(output), returned = breeder.items().getStackInSlot(output + 1);
        verifyJarMetadata(jar);
        require(ItemStack.areItemStacksEqual(returned, new ItemStack(Items.DYE, 2, 15))
                        && breeder.items().getStackInSlot(start + 1).isEmpty() && breeder.items().getStackInSlot(start + 3).isEmpty()
                        && breeder.items().getStackInSlot(start + 4).isEmpty()
                        && breeder.items().getStackInSlot(start) == nativeParent && breeder.items().getStackInSlot(start + 2) == coalParent,
                "Breeding did not consume the exact feeds and empty jar, preserve the parents and emit the FFD bee with bone meal");
        require(Files.notExists(JAR_CHEST), "Machine jar persistence requires a new write instance");
        BlockPos chest = breeder.getPos().south(2);
        install(world, chest, Blocks.CHEST);
        chest(world, chest).setInventorySlotContents(0, jar.copy());
        Files.write(JAR_CHEST, Collections.singleton(Long.toString(chest.toLong())), StandardCharsets.UTF_8);
        FMLLog.log.info("[machine reload smoke] Native breeder accepted exact coal/orchid, returned two bone meal and produced an FFD jar in 100 ticks");
        return chest;
    }

    private static void verifyCapturedBreeder(WorldServer world, EntityPlayerMP player, TileBreeder breeder, BlockPos chestPos) {
        int start = TileBreeder.start(0);
        breeder.items().setStackInSlot(start, new ItemStack(BeeContainers.jar()));
        breeder.items().setStackInSlot(start + 1, new ItemStack(Items.COAL));
        breeder.items().setStackInSlot(start + 2, new ItemStack(BeeContainers.jar()));
        breeder.items().setStackInSlot(start + 3, new ItemStack(Items.COAL, 1, 1));
        breeder.items().setStackInSlot(start + 4, new ItemStack(BeeContainers.jar()));
        require(breeder.end(0) == 100, "The captured jar fixture did not match after loading");
        for (int i = 0; i < 100; i++) breeder.update();
        ItemStack stack = breeder.items().getStackInSlot(TileBreeder.OUTPUT_START + 3);
        verifyCapturedMetadata(stack);
        chest(world, chestPos).setInventorySlotContents(1, stack.copy());
        verifyCapturedTypeMustBeTagged(world, player, chestPos, stack);
        releaseCapturedJar(world, player, chestPos, stack);
        FMLLog.log.info("[machine reload smoke] Captured recipe retained its name, tint and insertion time; restored its distinct FFD bee and rejected an untagged entity");
    }

    private static void verifyComponentBreeder(WorldServer world, EntityPlayerMP player, TileBreeder breeder, BlockPos chestPos) {
        int start = TileBreeder.start(0), output = TileBreeder.OUTPUT_START + 4;
        breeder.items().setStackInSlot(start, new ItemStack(BeeContainers.jar()));
        breeder.items().setStackInSlot(start + 1, new ItemStack(Items.STICK, 2));
        breeder.items().setStackInSlot(start + 2, new ItemStack(BeeContainers.jar()));
        breeder.items().setStackInSlot(start + 3, new ItemStack(Items.FLINT));
        breeder.items().setStackInSlot(start + 4, new ItemStack(BeeContainers.jar()));
        require(breeder.end(0) == 100, "The component-bearing recipe did not match in the tile");
        for (int tick = 0; tick < 100; tick++) breeder.update();
        ItemStack tool = breeder.items().getStackInSlot(output), returned = breeder.items().getStackInSlot(output + 1);
        verifyComponentStacks(tool, returned);
        require(breeder.items().getStackInSlot(start + 1).isEmpty() && breeder.items().getStackInSlot(start + 3).isEmpty()
                        && breeder.items().getStackInSlot(start + 4).isEmpty(), "The component-bearing recipe did not consume its inputs");
        BreederDisplay row = BreederRecipes.active().displays().stream().filter(display -> COMPONENT_BREEDING.equals(display.recipe))
                .findFirst().orElseThrow(() -> new IllegalStateException("Missing component-bearing display row"));
        require(ItemStack.areItemStacksEqual(tool, row.child()) && ItemStack.areItemStacksEqual(returned, row.first.returnItem()),
                "Recipe display stacks lost the item component projection");
        chest(world, chestPos).setInventorySlotContents(2, tool.copy());
        chest(world, chestPos).setInventorySlotContents(3, returned.copy());
        boolean creative = player.capabilities.isCreativeMode;
        try {
            player.capabilities.isCreativeMode = false;
            ItemStack toolUse = tool.copy(), control = new ItemStack(Items.IRON_PICKAXE, 1, 37);
            control.damageItem(1, player);
            toolUse.damageItem(1, player);
            require(control.getItemDamage() == 38 && toolUse.getItemDamage() == 37,
                    "Normal and projected unbreakable pickaxes should wear differently");
        } finally { player.capabilities.isCreativeMode = creative; }
        FMLLog.log.info("[machine reload smoke] Component recipe produced the durable tool and two NBT-matched bone meal in 100 ticks");
    }

    private static void verifyComponentStacks(ItemStack tool, ItemStack returned) {
        require(tool.getItem() == Items.IRON_PICKAXE && tool.getCount() == 1 && tool.getItemDamage() == 37
                        && tool.getRepairCost() == 5 && !tool.isItemStackDamageable(), "Unexpected component tool " + tool);
        NBTTagCompound data = tool.getSubCompound(CUSTOM_DATA);
        require(data != null && !data.getBoolean("Unbreakable") && data.getLong("time") == 4_294_967_337L
                        && "port-marker".equals(data.getCompoundTag("fixture").getString("label"))
                        && data.getTagList("sample", NBT.TAG_COMPOUND).getCompoundTagAt(1).getShort("") == 300,
                "The component tool lost its independent nested data: " + data);
        NBTTagCompound returnedData = returned.getSubCompound(CUSTOM_DATA);
        require(returned.getItem() == Items.DYE && returned.getMetadata() == 15 && returned.getCount() == 2
                        && returnedData != null && returnedData.getByte("Damage") == 23
                        && returnedData.getCompoundTag("fixture").getByte("stage") == 4
                        && returnedData.getCompoundTag("fixture").getBoolean("passed"),
                "The return item lost its two-bone-meal count, subtype or independent custom data: " + returnedData);
    }

    static void reopenJar(WorldServer world, EntityPlayerMP player) throws IOException {
        BlockPos pos = BlockPos.fromLong(Long.parseLong(new String(Files.readAllBytes(JAR_CHEST), StandardCharsets.UTF_8).trim()));
        world.getChunkFromBlockCoords(pos);
        ItemStack jar = chest(world, pos).getStackInSlot(0);
        verifyJarMetadata(jar);
        AxisAlignedBB releaseArea = new AxisAlignedBB(pos.up()).grow(2);
        List<EntityBee> before = world.getEntitiesWithinAABB(EntityBee.class, releaseArea);
        ItemStack previous = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, jar.copy());
            require(BeeContainers.jar().onItemUse(player, world, pos, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F)
                            == EnumActionResult.SUCCESS,
                    "Could not release a bee from the saved recipe jar");
            List<EntityBee> released = world.getEntitiesWithinAABB(EntityBee.class, releaseArea,
                    entity -> !before.contains(entity) && FFDEntities.BEE_ID.equals(EntityList.getKey(entity)));
            require(released.size() == 1 && !released.get(0).hasCustomName(),
                    "The saved type-only jar did not release an unrenamed native bee");
        } finally { player.setHeldItem(EnumHand.MAIN_HAND, previous); }
        ItemStack captured = chest(world, pos).getStackInSlot(1);
        verifyCapturedMetadata(captured);
        releaseCapturedJar(world, player, pos, captured);
        verifyComponentStacks(chest(world, pos).getStackInSlot(2), chest(world, pos).getStackInSlot(3));
        FMLLog.log.info("[machine reload smoke] PASS: cold-opened both jars and the component-bearing tool and return from Anvil");
    }

    private static TileEntityChest chest(WorldServer world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileEntityChest, "Missing recipe jar fixture chest at " + pos);
        return (TileEntityChest) tile;
    }

    private static void verifyJarMetadata(ItemStack jar) {
        require(FFDEntities.BEE_ID.equals(ItemBeeJar.species(jar)) && jar.getCount() == 1 && !ItemBeeJar.hasCapturedBee(jar)
                        && jar.getTagCompound().getCompoundTag("JarBee").getLong("InsertionTime") == JAR_TIME
                        && jar.getDisplayName().contains("Patchwork bee"),
                "The native jar lost its declared name, type-only state or full insertion time: " + jar.getTagCompound());
    }

    private static void verifyCapturedMetadata(ItemStack jar) {
        require(PIG.equals(ItemBeeJar.species(jar)) && jar.getCount() == 1 && ItemBeeJar.hasCapturedBee(jar)
                        && ItemBeeJar.tint(jar) == 0xedc343 && jar.getDisplayName().contains("Display label"),
                "The captured recipe jar lost its declared display occupant, tint or name: " + jar.getTagCompound());
        NBTTagCompound occupant = jar.getTagCompound().getCompoundTag("JarBee");
        require(occupant.hasKey("InsertionTime", NBT.TAG_LONG) && occupant.getLong("InsertionTime") == CAPTURE_TIME,
                "The captured recipe jar lost its original 26.3 insertion time: " + occupant);
        NBTTagCompound data = occupant.getCompoundTag("EntityData");
        require(FFDEntities.BEE_ID.toString().equals(data.getString("id")) && CAPTURED_UUID.equals(data.getUniqueId("UUID"))
                        && data.getInteger("Age") == -86 && data.getBoolean("HasNectar"),
                "The captured recipe jar lost the independent typed bee payload: " + data);
    }

    private static void releaseCapturedJar(WorldServer world, EntityPlayerMP player, BlockPos pos, ItemStack captured) {
        // Simulate the same 12 elapsed game ticks as the pinned 26.3 harness on both write and read.
        // The stored timestamp is first checked against the saved compound; only this release copy is adjusted.
        ItemStack copy = captured.copy();
        NBTTagCompound jar = copy.getTagCompound().getCompoundTag("JarBee");
        jar.setLong("InsertionTime", world.getTotalWorldTime() - CAPTURE_ELAPSED);
        ItemStack previous = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, copy);
            require(world.getEntityFromUuid(CAPTURED_UUID) == null, "Unexpected pre-existing captured UUID");
            require(BeeContainers.jar().onItemUse(player, world, pos, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F)
                            == EnumActionResult.SUCCESS, "Could not use the captured recipe jar");
            Entity entity = world.getEntityFromUuid(CAPTURED_UUID);
            require(entity instanceof EntityBee && FFDEntities.BEE_ID.equals(EntityList.getKey(entity)),
                    "Released entity did not use the typed FFD bee ID and original UUID");
            EntityBee bee = (EntityBee) entity;
            require(bee.getGrowingAge() == -74 && bee.hasNectar() && bee.isAIDisabled() && bee.getHealth() == 5F
                            && bee.hasCustomName() && "Real entity name".equals(bee.getCustomNameTag())
                            && bee.hasNoGravity() && new BlockPos(71, 64, -39).equals(bee.getFlowerPos()),
                    "Captured bee did not preserve the original name, age, nectar, health, flower, no-AI, or no-gravity");
            world.removeEntity(bee);
        } finally { player.setHeldItem(EnumHand.MAIN_HAND, previous); }
    }

    private static void verifyCapturedTypeMustBeTagged(WorldServer world, EntityPlayerMP player, BlockPos pos, ItemStack captured) {
        ItemStack neverReleased = captured.copy();
        neverReleased.getTagCompound().getCompoundTag("JarBee").getCompoundTag("EntityData").setString("id", PIG.toString());
        ItemStack previous = player.getHeldItemMainhand();
        try {
            player.setHeldItem(EnumHand.MAIN_HAND, neverReleased);
            require(world.getEntityFromUuid(CAPTURED_UUID) == null, "Unexpected pre-existing captured UUID");
            require(BeeContainers.jar().onItemUse(player, world, pos, EnumHand.MAIN_HAND, EnumFacing.UP, .5F, 1F, .5F)
                            == EnumActionResult.SUCCESS && world.getEntityFromUuid(CAPTURED_UUID) == null,
                    "A captured entity absent from the server inhabitants tag leaked through the jar release");
        } finally { player.setHeldItem(EnumHand.MAIN_HAND, previous); }
    }

    private static void copyBreederFixture(Path recipe, String name) throws IOException {
        try (InputStream stream = MachineReloadChecks.class.getResourceAsStream("/breeder/" + name)) {
            if (stream == null) throw new IOException("Missing 26.3 breeder fixture " + name);
            Files.createDirectories(recipe.getParent());
            Files.copy(stream, recipe, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String nativeBreeding() {
        return "{\"type\":\"resourcefulbees:breeder\",\"time\":100,"
                + "\"parent1\":{\"parent\":{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\",\"id\":\"minecraft:bee\"},"
                + "\"feedItems\":\"minecraft:coal\",\"feedAmount\":2,\"returnItem\":\"minecraft:bone_meal\"},"
                + "\"parent2\":{\"parent\":{\"neoforge:ingredient_type\":\"resourcefulbees:bee_jar\",\"id\":\"resourcefulbees:coal_bee\"},"
                + "\"feedItems\":[\"minecraft:charcoal\",\"minecraft:blue_orchid\"]},"
                + "\"outputs\":[{\"child\":{\"id\":\"resourcefulbees:bee_jar\",\"components\":{\"resourcefulbees:jar_bee\":{"
                + "\"entity_type\":\"minecraft:bee\",\"insertion_game_time\":" + JAR_TIME + ","
                + "\"display_name\":{\"text\":\"Patchwork\",\"extra\":[\" bee\"]},\"color\":-1193046}}}}]}";
    }

    private static void verifyCentrifuge(WorldServer world, EntityPlayerMP player) {
        BlockPos base = player.getPosition().up(4).east(20), crank = base.up();
        ItemStack previous = player.getHeldItemMainhand();
        try {
            install(world, base, CentrifugeContent.CENTRIFUGE);
            install(world, crank, CentrifugeContent.CRANK);
            TileCentrifuge tile = (TileCentrifuge) world.getTileEntity(base);
            require(tile != null, "Centrifuge tile did not install");
            ContainerCentrifuge menu = new ContainerCentrifuge(player.inventory, tile);
            menu.getSlot(0).putStack(new ItemStack(Blocks.GRAVEL, 2));
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            for (int i = 0; i < 8; i++) {
                require(CentrifugeContent.CRANK.onBlockActivated(world, crank, world.getBlockState(crank), player,
                        EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 0.5F, 0.5F), "Reloaded centrifuge could not be cranked");
            }
            ItemStack flint = menu.getSlot(1).getStack();
            FluidStack water = tile.tanks().drain(1000, false);
            require(flint.getItem() == Items.FLINT && flint.getCount() == 3 && menu.getSlot(0).getStack().getCount() == 1
                            && water != null && water.getFluid() == FluidRegistry.WATER && water.amount == 77,
                    "Reloaded centrifuge did not consume exactly one input and produce both requested outputs");
            menu.getSlot(1).putStack(ItemStack.EMPTY);
            menu.getSlot(0).putStack(ItemStack.EMPTY);
        } finally {
            player.setHeldItem(EnumHand.MAIN_HAND, previous);
            world.setBlockToAir(crank);
            world.setBlockToAir(base);
        }
    }

    private static String centrifuge(int amount) {
        return "{\"type\":\"resourcefulbees:centrifuge\",\"ingredient\":\"#rbtest:nested/gravel\",\"inputAmount\":1,\"rotations\":1,"
                + "\"neoforge:conditions\":[{\"type\":\"neoforge:and\",\"values\":[{\"type\":\"neoforge:mod_loaded\","
                + "\"modid\":\"farmers_future_delight\"},{\"type\":\"neoforge:not\",\"value\":{\"type\":\"neoforge:never\"}}]}],"
                + "\"itemOutputs\":[{\"pool\":[{\"item\":{\"id\":\"minecraft:flint\",\"count\":" + amount + "}}]}],"
                + "\"fluidOutputs\":[{\"pool\":[{\"fluid\":{\"id\":\"minecraft:water\",\"amount\":77}}]}]}";
    }

    private static void install(WorldServer world, BlockPos pos, Block block) {
        require(world.isAirBlock(pos) && world.setBlockState(pos, block.getDefaultState()), "Could not place reload fixture at " + pos);
    }

    private static BreederRecipes.Recipe coal() {
        return BreederRecipes.all().stream().filter(recipe -> recipe.id.equals(COAL)).findFirst().orElse(null);
    }

    private static String flow(int amount) {
        return "{\"type\":\"resourcefulbees:flow_hive\",\"bees\":\"#rbtest:nested/all_test_bees\","
                + "\"fluid\":{\"id\":\"" + CUSTOM_HONEY + "\",\"amount\":" + amount + "}}";
    }

    private static String hive(String output) {
        return "{\"type\":\"resourcefulbees:hive\",\"bees\":\"#rbtest:nested/all_test_bees\","
                + "\"hiveCombs\":{\"resourcefulbees:t4\":{\"id\":\"" + output + "\",\"count\":3}},"
                + "\"apiaryCombs\":{\"resourcefulbees:t1\":{\"id\":\"minecraft:lapis_lazuli\",\"count\":5}}}";
    }

    private static void copyExport(Path exports, Path pack, String relative) throws IOException {
        Path destination = pack.resolve(relative);
        Files.createDirectories(destination.getParent());
        Files.copy(exports.resolve(relative), destination);
    }

    private static void write(Path path, String json) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, json.getBytes(StandardCharsets.UTF_8));
    }
}
