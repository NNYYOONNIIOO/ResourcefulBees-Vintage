package com.teamresourceful.resourcefulbees.trade;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.LegacyDataPacks;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.IMerchant;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.living.LivingEvent.LivingUpdateEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerCareer;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDModernVillagerTrades;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;

import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Random;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeekeeperProfession {
    public static final ResourceLocation ID = new ResourceLocation(ResourcefulBees.MOD_ID, "beekeeper");
    public static final String TRADE_SETS = "trade_set";
    public static final String TRADES = "villager_trade";
    public static final String TRADE_TAGS = "tags/villager_trade";
    private static final Logger LOGGER = LogManager.getLogger(ResourcefulBees.MOD_ID);

    private BeekeeperProfession() {}

    /** Called only by FFD's packet after isManaged; the profession still uses our own offer tables. */
    public static boolean showsFfdMerchantProgress(EntityVillager villager) {
        return FFDModernVillagerTrades.canManage(villager)
                || (FFDConfig.modernVillagerSystem && villager.getClass() == EntityVillager.class
                && !villager.world.isRemote && !villager.isChild()
                && ID.equals(villager.getProfessionForge().getRegistryName())
                && !FFDProfessionWorkstations.isProfessionUnassigned(villager));
    }

    @SubscribeEvent
    public static void register(RegistryEvent.Register<VillagerProfession> event) {
        // Forge fires Item registration before the other registries. Don't spawn an empty career or introduce alternate currency.
        Item currency = ForgeRegistries.ITEMS.getValue(LegacyTradeOffers.CURRENCY);
        if (currency == null || currency == Items.AIR) {
            LOGGER.warn("Not registering {}: all bundled offers require {}", ID, LegacyTradeOffers.CURRENCY);
            return;
        }
        event.getRegistry().register(create(bind(BeekeeperTradeTable.load())));
    }

    private static LegacyTradeOffers bind(BeekeeperTradeTable table) {
        return LegacyTradeOffers.bind(table, ForgeRegistries.ITEMS::getValue,
                id -> {
                    Class<? extends Entity> entity = EntityList.getClass(id);
                    return entity != null && EntityResourcefulBee.class.isAssignableFrom(entity);
                }, (id, reason) -> LOGGER.warn("Skipping beekeeper trade {}: {}", id, reason));
    }

    /** Null means use the bundled, already-bound fallback of the career. */
    @Nullable
    public static WorldOffers prepareWorldOffers(Path config, Map<ResourceLocation, LegacyDataPacks.Resource> sets,
                                                  Map<ResourceLocation, LegacyDataPacks.Resource> trades,
                                                  Map<ResourceLocation, List<LegacyDataPacks.Resource>> tags) throws IOException {
        if (!ForgeRegistries.VILLAGER_PROFESSIONS.containsKey(ID)) return null;
        BeekeeperExportedTrades exported = BeekeeperExportedTrades.read(config);
        if (sets.isEmpty() && trades.isEmpty() && tags.isEmpty() && exported.hasNoTags()) return null;
        return new WorldOffers(bind(BeekeeperTradeTable.load(sets, trades, tags, exported)));
    }

    public static final class WorldOffers {
        private final LegacyTradeOffers offers;

        WorldOffers(LegacyTradeOffers offers) {
            this.offers = offers;
        }
    }

    @Nullable
    static WorldOffers worldOffers(IMerchant merchant) {
        if (!(merchant instanceof EntityVillager)) return null;
        EntityVillager villager = (EntityVillager) merchant;
        return villager.world == null || villager.world.isRemote ? null : BeeTraitRuntime.serverBeekeeperOffers(villager.getServer());
    }

    static VillagerProfession create(LegacyTradeOffers offers) {
        // Keep the 1.12 base skins. BeekeeperProfessionAppearance draws the transparent overlays client-side.
        VillagerProfession profession = new VillagerProfession(ID.toString(), "minecraft:textures/entity/villager/villager.png",
                "minecraft:textures/entity/zombie_villager/zombie_villager.png");
        new Career(profession, offers);
        return profession;
    }

    static final class Career extends VillagerCareer {
        private final LegacyTradeOffers offers;

        Career(VillagerProfession profession, LegacyTradeOffers offers) {
            super(profession, ID.getResourcePath());
            this.offers = offers;
            for (int rank = 1; rank <= BeekeeperTradeTable.LEVELS; rank++) {
                int tier = rank;
                addTrade(tier, (merchant, recipes, rng) -> {
                    if (tier == 1 || !FfdBeekeeperProgression.suppressForgeAdvance(merchant, recipes, tier)) {
                        addOffers(tier, recipes, rng, worldOffers(merchant));
                    }
                });
            }
        }

        void addOffers(int rank, MerchantRecipeList recipes, Random rng, @Nullable WorldOffers worldOffers) {
            LegacyTradeOffers selected = worldOffers == null ? offers : worldOffers.offers;
            // Ranks can have been earned under different generations of resources; the packet
            // must still fit without mutating or deleting offers a villager already owns.
            int room = BeekeeperTradeTable.LEGACY_PACKET_LIMIT - recipes.size();
            if (room <= 0) return;
            List<MerchantRecipe> additions = selected.select(rank, rng, FFDConfig.modernVillagerSystem);
            recipes.addAll(additions.subList(0, Math.min(additions.size(), room)));
        }
    }

    // FFD's workstation update runs at NORMAL and can increment CareerLevel even when there is no next listing.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void advanceFfdCareer(LivingUpdateEvent event) {
        if (!FFDConfig.modernVillagerSystem || event.getEntityLiving().getClass() != EntityVillager.class) return;
        EntityVillager villager = (EntityVillager) event.getEntityLiving();
        if (!villager.world.isRemote && ID.equals(villager.getProfessionForge().getRegistryName())) {
            FfdBeekeeperProgression.tick(villager);
        }
    }
}
