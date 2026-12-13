package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.client.BeepediaCatalogSmoke;
import com.teamresourceful.resourcefulbees.honey.HoneyTransfers;
import com.teamresourceful.resourcefulbees.honey.TileHoneyPot;
import com.teamresourceful.resourcefulbees.logistics.CourierTransfer;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ItemModelMesher;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.item.EnumRarity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.FluidUtil;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class CustomHoneyChecks {
    private static final ResourceLocation LOCAL = PortContent.id("meadow_tea");
    private static final ResourceLocation EXTERNAL = new ResourceLocation("smokepack", "orchard/third_party");
    private static final Path POS = Paths.get("custom-honey-tank.txt");

    private CustomHoneyChecks() {}

    static void models(Minecraft client) {
        require(Files.isRegularFile(Paths.get("config", "resourcefulbees", "honey", "Rainbow.json")), "Missing generated Rainbow honey JSON");
        BeepediaCatalogSmoke.verify();
        HoneyContent.Variant local = find(LOCAL), external = find(EXTERNAL);
        require(local.fluid() == null && local.liquid() == null && local.solid() == null && local.bucket() == null
                        && !ForgeRegistries.BLOCKS.containsKey(PortContent.id("meadow_tea_honey_fluid_block"))
                        && !ForgeRegistries.ITEMS.containsKey(PortContent.id("meadow_tea_honey_bucket"))
                        && !ForgeRegistries.ITEMS.containsKey(PortContent.id("meadow_tea_honey_block")),
                "Bottle-only honey registered extra forms");
        require(local.bottle().getRarity(new ItemStack(local.bottle())) == EnumRarity.RARE
                        && local.bottle().getMaxItemUseDuration(new ItemStack(local.bottle())) == 30,
                "Wrong local honey bottle properties");
        ItemModelMesher models = client.getRenderItem().getItemModelMesher();
        checkItem(models, local.bottle(), LOCAL.getResourceDomain(), "meadow_tea_honey_bottle");
        checkItem(models, external.bottle(), EXTERNAL.getResourceDomain(), "orchard/third_party_honey_bottle");
        checkItem(models, external.bucket(), EXTERNAL.getResourceDomain(), "orchard/third_party_honey_bucket");
        checkItem(models, external.solidItem(), EXTERNAL.getResourceDomain(), "orchard/third_party_honey_block");
        require(external.liquid() == ForgeRegistries.BLOCKS.getValue(new ResourceLocation("smokepack", "orchard/third_party_honey_fluid_block"))
                        && external.solid() == ForgeRegistries.BLOCKS.getValue(new ResourceLocation("smokepack", "orchard/third_party_honey_block")),
                "External honey blocks lost their data namespace");
        IBakedModel liquid = client.getBlockRendererDispatcher().getModelForState(external.liquid().getDefaultState());
        require(liquid != models.getModelManager().getMissingModel()
                        && liquid.getParticleTexture().getIconName().equals(external.fluid().getStill().toString())
                        && client.getBlockRendererDispatcher().getModelForState(external.solid().getDefaultState()) != models.getModelManager().getMissingModel(),
                "Missing external fluid sprite or solid model: " + liquid.getParticleTexture().getIconName());
        require(external.fluid().getDensity() == 1234 && external.fluid().getViscosity() == 3210 && external.solid().jumpFactor() == 0.9F,
                "External properties were not applied");
        ResourceLocation source = new ResourceLocation("smokepack", "orchard/third_party_honey_fluid_source");
        require(source.equals(CourierTransfer.fluidId(external.fluid())) && external.fluid() == HoneyContent.fromUpstream(source)
                        && external.fluid() == HoneyContent.fromUpstream(new ResourceLocation("smokepack", "orchard/third_party_honey_fluid_flowing")),
                "Failed external honey-fluid ID round trip");
        FluidStack bucket = FluidUtil.getFluidContained(new ItemStack(external.bucket()));
        require(bucket != null && bucket.getFluid() == external.fluid() && bucket.amount == 1000, "Wrong external bucket capability");
    }

    static void world(WorldServer world, EntityPlayerMP player, boolean read) throws IOException {
        HoneyContent.Variant external = find(EXTERNAL);
        BlockPos pos;
        if (read) {
            pos = BlockPos.fromLong(Long.parseLong(Files.readAllLines(POS, StandardCharsets.UTF_8).get(0)));
        } else {
            pos = player.getPosition().add(4, 0, 4);
            require(world.setBlockState(pos.east(), external.solid().getDefaultState()), "Failed to place external solid honey");
            require(world.setBlockState(pos, HoneyPotContent.POT.getDefaultState()), "Failed to create custom honey tank");
        }
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileHoneyPot, "Missing persisted honey pot");
        TileHoneyPot pot = (TileHoneyPot) tile;
        if (!read) {
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(find(LOCAL).bottle()));
            require(!HoneyTransfers.bottle(pot.tank(), player, EnumHand.MAIN_HAND), "Bottle-only honey filled a fluid tank");
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(external.bottle()));
            require(HoneyTransfers.bottle(pot.tank(), player, EnumHand.MAIN_HAND), "Could not bottle-transfer external honey");
            external.bottle().onItemUseFinish(new ItemStack(external.bottle()), world, player);
            require(player.isPotionActive(MobEffects.NIGHT_VISION), "Custom bottle did not apply its configured effect");
            player.setHeldItem(EnumHand.MAIN_HAND, ItemStack.EMPTY);
            Files.write(POS, Collections.singleton(Long.toString(pos.toLong())), StandardCharsets.UTF_8);
        }
        require(world.getBlockState(pos.east()).getBlock() == external.solid() && pot.tank().getFluid() != null
                        && pot.tank().getFluid().getFluid() == external.fluid() && pot.tank().getFluidAmount() == 250,
                "Wrong world or tank contents for external honey");
        FMLLog.log.info("[custom honey smoke] {} external solid and 250 mB in real honey pot", read ? "Reopened" : "Stored");
    }

    private static void checkItem(ItemModelMesher models, Item item, String domain, String path) {
        ResourceLocation id = new ResourceLocation(domain, path);
        require(item != null && item == ForgeRegistries.ITEMS.getValue(id) && id.equals(item.getRegistryName())
                        && models.getItemModel(new ItemStack(item)) != models.getModelManager().getMissingModel(),
                "Bad custom honey item or model for " + id);
    }

    private static HoneyContent.Variant find(ResourceLocation id) {
        return HoneyContent.variants().stream().filter(v -> v.definition != null && id.equals(v.definition.id())).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing honey " + id));
    }
}
