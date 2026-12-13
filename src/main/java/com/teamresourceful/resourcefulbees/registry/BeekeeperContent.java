package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.item.ItemBeekeeperArmor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.potion.Potion;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.entity.living.LivingAttackEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeekeeperContent {
    private static final Map<EntityEquipmentSlot, ItemBeekeeperArmor> SUIT = new EnumMap<>(EntityEquipmentSlot.class);
    private static final String ID = "beekeepers_resolve";
    public static final Potion RESOLVE = new Resolve();

    private BeekeeperContent() {}
    public static Map<EntityEquipmentSlot, ItemBeekeeperArmor> suit() { return Collections.unmodifiableMap(SUIT); }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        add(event, EntityEquipmentSlot.HEAD, "helmet");
        add(event, EntityEquipmentSlot.CHEST, "chestplate");
        add(event, EntityEquipmentSlot.LEGS, "leggings");
        add(event, EntityEquipmentSlot.FEET, "boots");
    }

    private static void add(RegistryEvent.Register<Item> event, EntityEquipmentSlot slot, String name) {
        ItemBeekeeperArmor item = new ItemBeekeeperArmor(slot);
        String path = "beekeeper_" + name;
        item.setRegistryName(PortContent.id(path)).setUnlocalizedName("resourcefulbees." + path);
        SUIT.put(slot, item);
        event.getRegistry().register(item);
    }

    @SubscribeEvent public static void potions(RegistryEvent.Register<Potion> event) { event.getRegistry().register(RESOLVE); }

    @SubscribeEvent public static void tick(TickEvent.PlayerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !(event.player instanceof EntityPlayerMP) || event.player.ticksExisted % 20 != 0 || SUIT.size() != 4) return;
        for (Map.Entry<EntityEquipmentSlot, ItemBeekeeperArmor> piece : SUIT.entrySet()) {
            if (event.player.getItemStackFromSlot(piece.getKey()).getItem() != piece.getValue()) return;
        }
        event.player.addPotionEffect(new PotionEffect(RESOLVE, 40, 0, false, false));
    }

    @SubscribeEvent public static void preventBeeDamage(LivingAttackEvent event) {
        if (event.getEntityLiving() instanceof EntityPlayerMP && event.getSource().getTrueSource() instanceof EntityBee
                && event.getEntityLiving().isPotionActive(RESOLVE)) event.setCanceled(true);
    }

    public static boolean inRange(World world, BlockPos pos) {
        return world instanceof WorldServer && !world.getEntitiesWithinAABB(EntityPlayerMP.class, new AxisAlignedBB(pos).grow(4D),
                player -> player.isEntityAlive() && player.isPotionActive(RESOLVE)).isEmpty();
    }

    public static boolean accelerates(World world, BlockPos pos) {
        return world.getTotalWorldTime() % Math.max(1, PortConfig.beekeeperHiveAcceleration) == 0 && inRange(world, pos);
    }

    private static final class Resolve extends Potion {
        private static final ResourceLocation ICON = PortContent.id("textures/mob_effect/" + ID + ".png");

        private Resolve() {
            super(false, 0xE5B93F);
            setBeneficial();
            setRegistryName(PortContent.id(ID));
            setPotionName("effect.resourcefulbees." + ID);
        }

        @Override @SideOnly(Side.CLIENT)
        public void renderInventoryEffect(PotionEffect effect, Gui gui, int x, int y, float z) { draw(x + 6, y + 7, 1F); }

        @Override @SideOnly(Side.CLIENT)
        public void renderHUDEffect(PotionEffect effect, Gui gui, int x, int y, float z, float alpha) { draw(x + 3, y + 3, alpha); }

        @SideOnly(Side.CLIENT) private static void draw(int x, int y, float alpha) {
            Minecraft.getMinecraft().getTextureManager().bindTexture(ICON);
            GlStateManager.color(1F, 1F, 1F, alpha);
            Gui.drawModalRectWithCustomSizedTexture(x, y, 0F, 0F, 18, 18, 18F, 18F);
        }
    }
}
