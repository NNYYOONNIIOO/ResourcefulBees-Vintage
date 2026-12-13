package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.apiary.ApiaryTier;
import com.teamresourceful.resourcefulbees.beehouse.TileBeeHouse;
import com.teamresourceful.resourcefulbees.client.LegacyBeekeeperModel;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.item.ItemBeekeeperArmor;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelBiped;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.block.model.ModelManager;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.DamageSource;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.IOException;
import java.util.EnumMap;
import java.util.Map;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class BeekeeperChecks {
    private final Map<EntityEquipmentSlot, ItemStack> old = new EnumMap<>(EntityEquipmentSlot.class);
    private final BlockPos[] positions = new BlockPos[4];
    private int stage;
    private long started;
    private int[] previous;
    private boolean normalTick;
    private boolean fasterTick;
    private boolean renewed;
    private volatile boolean clientSynced;

    static void models(Minecraft client) throws IOException {
        ModelManager models = client.getRenderItem().getItemModelMesher().getModelManager();
        require(BeekeeperContent.suit().size() == 4, "Missing four beekeeper pieces");
        for (Map.Entry<EntityEquipmentSlot, ItemBeekeeperArmor> entry : BeekeeperContent.suit().entrySet()) {
            ItemBeekeeperArmor armor = entry.getValue();
            require(models.getModel(new ModelResourceLocation(armor.getRegistryName(), "inventory")) != models.getMissingModel(), "Missing beekeeper item model " + armor.getRegistryName());
            ModelBiped model = armor.getArmorModel(null, new ItemStack(armor), entry.getKey(), new ModelBiped(0));
            require(model instanceof LegacyBeekeeperModel && model.textureWidth == 128 && model.textureHeight == 64, "Original suit geometry not read");
            ModelRenderer[] bones = {model.bipedHead, model.bipedBody, model.bipedRightArm, model.bipedLeftArm, model.bipedRightLeg, model.bipedLeftLeg};
            int[][] expected = {{0, 0, 0, 0, 1, 1}, {0, 0, 0, 0, 2, 2}, {0, 4, 2, 2, 0, 0}, {3, 0, 0, 0, 0, 0}};
            for (int i = 0; i < bones.length; i++) {
                int count = 0;
                if (bones[i].childModels != null) for (ModelRenderer part : bones[i].childModels) {
                    for (ModelRenderer cube : part.childModels) count += cube.cubeList.size();
                }
                require(count == expected[entry.getKey().getIndex()][i], "Wrong rendered geometry for " + entry.getKey() + " bone " + i);
            }
        }
        client.getResourceManager().getResource(new ResourceLocation(ItemBeekeeperArmor.TEXTURE)).close();
        client.getResourceManager().getResource(PortContent.id("textures/mob_effect/beekeepers_resolve.png")).close();
    }

    void clientTick(Minecraft client) {
        if (client.player != null) {
            PotionEffect effect = client.player.getActivePotionEffect(BeekeeperContent.RESOLVE);
            if (effect != null && !effect.doesShowParticles()) clientSynced = true;
        }
    }

    void tick(WorldServer world, EntityPlayerMP player) {
        if (stage == 4 || player.ticksExisted < 80) return;
        long now = world.getTotalWorldTime();
        PotionEffect resolve = player.getActivePotionEffect(BeekeeperContent.RESOLVE);
        if (stage == 0) {
            if (player.ticksExisted % 20 != 0) return;
            require(Potion.REGISTRY.getObject(PortContent.id("beekeepers_resolve")) == BeekeeperContent.RESOLVE, "Missing source potion ID");
            int[] defence = {2,5,6,2};
            int[] durability = {195,225,240,165};
            for (Map.Entry<EntityEquipmentSlot, ItemBeekeeperArmor> entry : BeekeeperContent.suit().entrySet()) {
                EntityEquipmentSlot slot = entry.getKey();
                ItemBeekeeperArmor armor = entry.getValue();
                ItemStack stack = new ItemStack(armor);
                require(armor.armorType == slot && armor.damageReduceAmount == defence[slot.getIndex()]
                        && stack.getMaxDamage() == durability[slot.getIndex()] && armor.getItemEnchantability() == 15 && armor.toughness == 0,
                        "Source armour statistics differ for " + slot);
                require(armor.getIsRepairable(stack, new ItemStack(WaxContent.wax())) && !armor.getIsRepairable(stack, new ItemStack(Items.LEATHER)), "Incorrect wax repair ingredient");
                old.put(slot, player.getItemStackFromSlot(slot));
                player.setItemStackToSlot(slot, stack);
            }
            started = now;
            stage = 1;
        } else if (stage == 1) {
            if (resolve == null) {
                require(now - started <= 21, "Resolve was not applied by the 20-tick equipment check");
                return;
            }
            require(resolve.getDuration() == 40 && resolve.getAmplifier() == 0 && !resolve.getIsAmbient()
                    && !resolve.doesShowParticles(), "Source Resolve instance flags or duration differ");
            verifyAttacks(world, player, true);
            prepareHouses(world, player);
            previous = ages(world);
            started = now;
            stage = 2;
        } else if (stage == 2) {
            require(resolve != null, "A complete suit lost Resolve");
            if (now - started >= 20 && resolve.getDuration() == 40) renewed = true;
            int[] ages = ages(world);
            boolean accelerates = now % 10 == 0;
            int bonus = accelerates ? 1 : 0;
            require(ages[0] - previous[0] == 2 + 2 * bonus && ages[1] - previous[1] == 1 + bonus
                    && ages[2] - previous[2] == 1 + bonus && ages[3] - previous[3] == 2,
                    "Wrong Resolve occupation deltas at tick " + now);
            fasterTick |= accelerates;
            normalTick |= !accelerates;
            previous = ages;
            if (fasterTick && normalTick && renewed && clientSynced) {
                player.setItemStackToSlot(EntityEquipmentSlot.HEAD, ItemStack.EMPTY);
                started = now;
                stage = 3;
            } else require(now - started <= 100, "Resolve did not renew or sync to the client");
        } else {
            if (resolve != null) {
                require(now - started <= 40, "Resolve was renewed with a piece missing");
                return;
            }
            require(!BeekeeperContent.inRange(world, positions[0]), "Expired Resolve still accelerated a hive");
            verifyAttacks(world, player, false);
            for (BlockPos pos : positions) world.setBlockToAir(pos);
            old.forEach(player::setItemStackToSlot);
            stage = 4;
            FMLLog.log.info("[coal smoke] Verified original suit geometry/defence/wax repair, Resolve renewal/expiry, sting immunity, client sync and three hive timers");
        }
    }

    private void prepareHouses(WorldServer world, EntityPlayerMP player) {
        BlockPos pos = new BlockPos(player).up(3).north(2);
        positions[0] = pos.west(3);
        positions[1] = pos;
        positions[2] = pos.east(3);
        positions[3] = pos.east(7);
        world.setBlockState(positions[0], PortContent.nest(NestMaterial.OAK, HiveTier.ONE).getDefaultState());
        world.setBlockState(positions[1], ApiaryContent.apiary(ApiaryTier.ONE).getDefaultState());
        world.setBlockState(positions[2], FlowHiveContent.FLOW_HIVE.getDefaultState());
        world.setBlockState(positions[3], PortContent.nest(NestMaterial.OAK, HiveTier.ONE).getDefaultState());
        for (int i = 0; i < positions.length; i++) {
            BlockPos entry = positions[i];
            require(BeekeeperContent.inRange(world, entry) == (i != 3), "Incorrect Resolve range for " + entry);
            EntityResourcefulBee bee = (EntityResourcefulBee) EntityList.createEntityByIDFromName(PortContent.id("coal_bee"), world);
            if (i == 0 || i == 3) require(((TileResourcefulNest) world.getTileEntity(entry)).tryEnter(bee), "Could not seed a Resolve test nest");
            else require(((TileBeeHouse) world.getTileEntity(entry)).tryEnter(bee), "Could not seed a Resolve test house");
        }
    }

    private int[] ages(WorldServer world) {
        int[] values = new int[positions.length];
        for (int i = 0; i < positions.length; i++) {
            if (i == 0 || i == 3) values[i] = world.getTileEntity(positions[i]).writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND)
                    .getCompoundTagAt(0).getInteger("TicksInHive");
            else values[i] = ((TileBeeHouse) world.getTileEntity(positions[i])).bees().get(0).ticks();
        }
        return values;
    }

    private static void verifyAttacks(WorldServer world, EntityPlayerMP player, boolean protectedByResolve) {
        GameType before = player.interactionManager.getGameType();
        float health = player.getHealth();
        int immunity = player.hurtResistantTime;
        boolean flying = player.capabilities.isFlying;
        boolean velocityChanged = player.velocityChanged;
        double motionX = player.motionX, motionY = player.motionY, motionZ = player.motionZ;
        player.setGameType(GameType.SURVIVAL);
        try {
            for (ResourceLocation id : new ResourceLocation[]{PortContent.id("coal_bee"), new ResourceLocation("farmers_future_delight", "bee")}) {
                EntityBee bee = (EntityBee) EntityList.createEntityByIDFromName(id, world);
                player.hurtResistantTime = 0;
                require(bee.attackEntityAsMob(player) != protectedByResolve && (protectedByResolve ? player.getHealth() == health : player.getHealth() < health),
                        "Incorrect bee damage when Resolve is " + (protectedByResolve ? "present" : "absent") + ": " + id);
                player.setHealth(health);
            }
            player.hurtResistantTime = 0;
            require(player.attackEntityFrom(DamageSource.GENERIC, 1F) && player.getHealth() < health, "Resolve affected non-bee damage");
        } finally {
            player.setGameType(before);
            player.setHealth(health);
            player.hurtResistantTime = immunity;
            player.motionX = motionX;
            player.motionY = motionY;
            player.motionZ = motionZ;
            player.velocityChanged = velocityChanged;
            player.capabilities.isFlying = flying;
            player.sendPlayerAbilities();
            player.removePotionEffect(MobEffects.POISON);
        }
    }

    boolean isComplete() { return stage == 4; }
}
