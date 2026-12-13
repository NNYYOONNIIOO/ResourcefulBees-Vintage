package com.teamresourceful.resourcefulbees.registry;

import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeFamilies;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.entity.BundledBeeTypes;
import com.teamresourceful.resourcefulbees.entity.CustomBeeTypes;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.item.ItemBeeEgg;
import net.minecraft.item.Item;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.EntityEntry;
import net.minecraftforge.fml.common.registry.EntityEntryBuilder;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeContent {
    private static final Map<ResourceLocation, BeeDefinition> SPECIES = new LinkedHashMap<>();
    private static final Map<ResourceLocation, ItemBeeEgg> EGGS = new LinkedHashMap<>();
    private static final List<SpeciesType> TYPES = new ArrayList<>();
    private static final Set<ResourceLocation> BUNDLED_TYPES = new HashSet<>();

    private static BeeFamilies families;
    private static BundledDefaults catalog;

    private BeeContent() {}

    public static void load(BundledDefaults defaults) {
        catalog = defaults;
        SPECIES.clear();
        EGGS.clear();
        TYPES.clear();
        for (ResourceLocation id : defaults.ids(BundledDefaults.Kind.BEE)) {
            BeeDefinition bee = BeeDefinition.load(defaults, id);
            SPECIES.put(id, bee);
            bee.flowers().tag().filter(tag -> !LegacyBeeIngredients.canResolveTag(tag)).ifPresent(tag ->
                    FMLLog.log.warn("[Resourceful Bees] {} references empty flower tag #{} in the default data", id, tag));
        }
        families = new BeeFamilies(SPECIES.values());
        BUNDLED_TYPES.clear();
        int[] nextDiscriminator = {0};
        // Reserve all bundled IDs, including disabled optional ones, before numbering new local types.
        BundledBeeTypes.register(true, true, (path, discriminator, type) -> {
            ResourceLocation id = PortContent.id(path);
            BUNDLED_TYPES.add(id);
            nextDiscriminator[0] = Math.max(nextDiscriminator[0], discriminator + 1);
            if (isDefined(id)) TYPES.add(new SpeciesType(id, discriminator, type));
        });
        CustomBeeTypes types = new CustomBeeTypes();
        List<ResourceLocation> newIds = SPECIES.keySet().stream().filter(id -> !BUNDLED_TYPES.contains(id))
                .sorted().collect(Collectors.toList());
        for (ResourceLocation id : newIds) {
            // FML resolves network spawns by mod and local discriminator, not the registry ResourceLocation.
            if (nextDiscriminator[0] == ApiaryContent.THROWN_POLLEN_TRACKING_ID) nextDiscriminator[0]++;
            int discriminator = nextDiscriminator[0]++;
            TYPES.add(new SpeciesType(id, discriminator, types.create(id, discriminator)));
        }
    }

    /** Use the startup selection for both the Forge registry and client renderer registration. */
    public static void forEachType(TypeVisitor visitor) {
        for (SpeciesType entry : TYPES) visitor.accept(entry.id, entry.discriminator, entry.type);
    }

    @FunctionalInterface
    public interface TypeVisitor {
        void accept(ResourceLocation id, int discriminator, Class<? extends EntityResourcefulBee> type);
    }

    @SubscribeEvent
    public static void registerEntities(RegistryEvent.Register<EntityEntry> event) {
        forEachType((id, discriminator, type) -> {
            definition(id); // Fail during registration if definition/class IDs disagree.
            if (event.getRegistry().containsKey(id)) throw new IllegalStateException("Bee entity ID is already registered: " + id);
            event.getRegistry().register(EntityEntryBuilder.<EntityResourcefulBee>create().entity(type)
                    .id(id, discriminator).name(PortContent.translationPath(id)).tracker(64, 3, true).build());
        });
    }

    @SubscribeEvent
    public static void registerItems(RegistryEvent.Register<Item> event) {
        for (ResourceLocation bee : SPECIES.keySet()) {
            ResourceLocation id = eggId(bee);
            if (event.getRegistry().containsKey(id)) throw new IllegalStateException("Bee egg ID is already registered: " + id);
            ItemBeeEgg egg = new ItemBeeEgg(bee);
            egg.setRegistryName(id).setUnlocalizedName(PortContent.translationPath(id));
            event.getRegistry().register(egg);
            egg.registerDispenser();
            EGGS.put(bee, egg);
        }
    }

    public static boolean hasBundledType(ResourceLocation id) { return BUNDLED_TYPES.contains(id); }
    public static boolean isDefined(ResourceLocation id) { return SPECIES.containsKey(id); }
    public static boolean devBeesEnabled() { return catalog != null && catalog.devBeesEnabled(); }
    public static boolean supporterBeesEnabled() { return catalog != null && catalog.supporterBeesEnabled(); }

    public static BeeDefinition definition(String path) { return definition(PortContent.id(path)); }

    /** Used by generated entity constructors, for bees from any loaded mod source. */
    public static BeeDefinition definition(String domain, String path) { return definition(new ResourceLocation(domain, path)); }

    public static ResourceLocation eggId(ResourceLocation bee) {
        return new ResourceLocation(bee.getResourceDomain(), bee.getResourcePath() + "_spawn_egg");
    }

    public static BeeDefinition definition(ResourceLocation id) {
        BeeDefinition result = SPECIES.get(id);
        if (result == null) throw new IllegalArgumentException("Unregistered bee species: " + id);
        return result;
    }

    public static BeeFamilies families() { return families; }

    public static Collection<BeeDefinition> definitions() { return Collections.unmodifiableCollection(SPECIES.values()); }
    public static ItemBeeEgg egg(ResourceLocation bee) { return EGGS.get(bee); }

    private static final class SpeciesType {
        final ResourceLocation id;
        final int discriminator;
        final Class<? extends EntityResourcefulBee> type;
        SpeciesType(ResourceLocation id, int discriminator, Class<? extends EntityResourcefulBee> type) {
            this.id = id;
            this.discriminator = discriminator;
            this.type = type;
        }
    }
}
