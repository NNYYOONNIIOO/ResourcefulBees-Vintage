package com.teamresourceful.resourcefulbees.data;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.ResourcefulBees;
import com.teamresourceful.resourcefulbees.breeder.BreederDisplay;
import com.teamresourceful.resourcefulbees.centrifuge.CentrifugeDisplay;
import com.teamresourceful.resourcefulbees.entity.EntityFlowerTags;
import com.teamresourceful.resourcefulbees.hive.HiveDisplay;
import com.teamresourceful.resourcefulbees.loot.BeeDeathLoot;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes.RuleView;
import com.teamresourceful.resourcefulbees.network.PortNetwork;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.trade.BeekeeperProfession;
import com.teamresourceful.resourcefulbees.worldgen.BeeNaturalSpawns;
import com.teamresourceful.resourcefulbees.worldgen.BeeSpawnRules;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandReload;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.ContainerPlayer;
import net.minecraft.inventory.ContainerWorkbench;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.PlayerEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import javax.annotation.Nullable;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** One published snapshot per logical side. An integrated client never reads the server reference. */
@Mod.EventBusSubscriber(modid = ResourcefulBees.MOD_ID)
public final class BeeTraitRuntime {
    private static final Logger LOGGER = LogManager.getLogger(ResourcefulBees.MOD_ID);
    private static final Map<ResourceLocation, BeeAbilityDefinition> BUILT_INS = BeeAbilityDefinition.builtins();
    private static final Set<String> SPAWN_TAG_LAYERS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            BeeSpawnRules.BIOME_TAGS, BeeSpawnRules.STRUCTURE_TAGS, LegacyBeeIngredients.BLOCK_TAG_DIRECTORY,
            MachineRecipeRuntime.FLUID_TAGS, MachineRecipeRuntime.ITEM_TAGS, MachineRecipeRuntime.ENTITY_TAGS)));
    private static volatile ServerSnapshot serverData;
    private static volatile WorldResourceView clientData;

    private BeeTraitRuntime() {}

    /** Prepare the spawn projection before initial spawn-chunk population, not at ServerStarting. */
    public static void startWorldgen(MinecraftServer server) throws IOException {
        Path packs = server.getActiveAnvilConverter().getFile(server.getFolderName(), "datapacks").toPath();
        LegacyDataPacks.Snapshot resources = LegacyDataPacks.scan(modSources(), packs, SPAWN_TAG_LAYERS, BeeSpawnRules.MODIFIERS);
        BeeNaturalSpawns.publish(server, spawnRules(resources, new CandidateTags(resources)));
    }

    public static void start(MinecraftServer server) throws IOException {
        apply(prepare(server));
        EntityFlowerTags.bindServerSnapshot(BeeTraitRuntime::serverEntityTypeTags);
    }

    public static void stop() {
        serverData = null;
        BeeNaturalSpawns.clearWorldRules();
        MachineRecipeRuntime.reset();
    }

    private static ServerSnapshot prepare(MinecraftServer server) throws IOException {
        WorldServer world = server.getWorld(0);
        if (world == null) throw new IOException("No overworld for Resourceful Bees server resource loading");
        Path config = Loader.instance().getConfigDir().toPath().resolve(ResourcefulBees.MOD_ID);
        Path packs = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks");
        Set<ResourceLocation> beeLootKeys = BeeContent.definitions().stream().map(BeeDefinition::id)
                .filter(ForgeRegistries.ENTITIES::containsKey).map(BeeDeathLoot::resourceId).collect(Collectors.toSet());
        Set<String> tagLayers = new HashSet<>(SPAWN_TAG_LAYERS);
        tagLayers.add(BeekeeperProfession.TRADE_TAGS);
        tagLayers.add(BrewingRecipeRuntime.POTION_TAGS);
        LegacyDataPacks.Snapshot resources = LegacyDataPacks.scanWithBeeLoot(modSources(), packs, config.resolve("resources"), beeLootKeys,
                tagLayers,
                BeeTraitData.TRAITS, BeeTraitData.ABILITIES, MachineRecipeRuntime.RECIPES,
                BeekeeperProfession.TRADE_SETS, BeekeeperProfession.TRADES, BeeSpawnRules.MODIFIERS);
        BeeTraitData traits = BeeTraitData.prepare(config, ResourcefulBees.defaults(), BeeContent.definitions(),
                resources.winners(BeeTraitData.TRAITS), resources.winners(BeeTraitData.ABILITIES));
        CandidateTags tags = new CandidateTags(resources);
        Map<ResourceLocation, Set<ResourceLocation>> fluidTagIds = MachineRecipeRuntime.prepareFluidTagIds(
                resources.layers(MachineRecipeRuntime.FLUID_TAGS));
        LegacyRecipeConditions.Context conditions = LegacyRecipeConditions.Context.candidate(
                tags.items, tags.blocks.spawnBlocks, tags.fluids, tags.entities)
                .withBiomeLayers(resources.layers(BeeSpawnRules.BIOME_TAGS));
        MachineRecipeRuntime.Snapshot recipes = MachineRecipeRuntime.prepareWithConditions(resources.winners(MachineRecipeRuntime.RECIPES),
                fluidTagIds, tags.items, tags.entities, resources.layers(BrewingRecipeRuntime.POTION_TAGS),
                LegacyRecipeOrder.prepare(resources.recipePriorities()), conditions);
        BeeDeathLoot deathLoot = BeeDeathLoot.prepare(resources.winners(BeeDeathLoot.DIRECTORY));
        BeekeeperProfession.WorldOffers trades = BeekeeperProfession.prepareWorldOffers(config,
                resources.winners(BeekeeperProfession.TRADE_SETS), resources.winners(BeekeeperProfession.TRADES),
                resources.layers(BeekeeperProfession.TRADE_TAGS));
        return new ServerSnapshot(server, traits, recipes, tags.blocks, tags.entities, deathLoot, trades, spawnRules(resources, tags));
    }

    /** The same complete projected tag views for the pre-worldgen and full resource transactions. */
    private static final class CandidateTags {
        final LegacyBeeIngredients.PreparedBlockTags blocks;
        final Map<ResourceLocation, Set<ResourceLocation>> fluids, entities;
        final RecipeItemTags items;

        CandidateTags(LegacyDataPacks.Snapshot resources) throws IOException {
            blocks = LegacyBeeIngredients.prepareBlockTags(resources.layers(LegacyBeeIngredients.BLOCK_TAG_DIRECTORY));
            fluids = MachineRecipeRuntime.prepareSpawnFluidTagIds(resources.layers(MachineRecipeRuntime.FLUID_TAGS));
            items = RecipeItemTags.prepare(resources.layers(MachineRecipeRuntime.ITEM_TAGS));
            entities = RecipeEntityTags.prepare(resources.layers(MachineRecipeRuntime.ENTITY_TAGS));
        }
    }

    private static List<Path> modSources() {
        List<Path> sources = Loader.instance().getActiveModList().stream().map(ModContainer::getSource)
                .filter(Objects::nonNull).map(File::toPath).collect(Collectors.toList());
        Path local = Loader.instance().getConfigDir().toPath().resolve(ResourcefulBees.MOD_ID).resolve("pack");
        if (java.nio.file.Files.isDirectory(local)) sources.add(local);
        return sources;
    }

    private static BeeSpawnRules spawnRules(LegacyDataPacks.Snapshot resources, CandidateTags tags) throws IOException {
        Set<ResourceLocation> biomes = ForgeRegistries.BIOMES.getKeys();
        Map<ResourceLocation, Set<ResourceLocation>> biomeTags = LegacyTags.resolveWorld(
                resources.layers(BeeSpawnRules.BIOME_TAGS), BeeSpawnRules.projectedTags(biomes),
                BeeSpawnRules.projectedTagReferences(), id -> BeeSpawnRules.legacyBiomeId(id, biomes), resource -> false);
        // A valid but unmapped biome ID never matches a legacy registry entry. In particular it cannot
        // turn a mixed modern/legacy whitelist into a wildcard; no missing vanilla biomes are created.
        // Intersect the fixed 26.3 builtin structure tags with the proven native legacy piece queries.
        Map<ResourceLocation, List<ResourceLocation>> structureDefaults = new LinkedHashMap<>();
        structureDefaults.put(new ResourceLocation("minecraft", "eye_of_ender_located"),
                Collections.singletonList(new ResourceLocation("minecraft", "stronghold")));
        structureDefaults.put(new ResourceLocation("minecraft", "on_ocean_monument_maps"),
                Collections.singletonList(new ResourceLocation("minecraft", "monument")));
        Map<ResourceLocation, Set<ResourceLocation>> structures = LegacyTags.resolveWorld(resources.layers(BeeSpawnRules.STRUCTURE_TAGS),
                structureDefaults, Collections.emptyMap(), id -> id, resource -> false);
        LegacyRecipeConditions.Context conditions = LegacyRecipeConditions.Context.candidate(
                tags.items, tags.blocks.spawnBlocks, tags.fluids, tags.entities);
        return BeeSpawnRules.prepare(resources.winners(BeeSpawnRules.MODIFIERS), biomeTags, biomes,
                new BeeSpawnRules.LocationTags(tags.blocks.spawnBlocks, tags.fluids, structures), conditions);
    }

    private static void apply(ServerSnapshot candidate) {
        // All decoding has finished. No server tick, command, or player login can observe a partial apply.
        candidate.recipes.publish();
        BeeNaturalSpawns.publish(candidate.server, candidate.spawnRules);
        serverData = candidate;
        log(candidate.traits);
    }

    private static final class ServerSnapshot {
        final MinecraftServer server;
        final BeeTraitData traits;
        final MachineRecipeRuntime.Snapshot recipes;
        final Map<ResourceLocation, Set<ResourceLocation>> flowerTags;
        final Predicate<IBlockState> sculkSubstrates;
        final Map<ResourceLocation, Set<ResourceLocation>> entityTags;
        final BeeDeathLoot deathLoot;
        @Nullable final BeekeeperProfession.WorldOffers beekeeperOffers;
        final BeeSpawnRules spawnRules;
        final byte[] packet;

        ServerSnapshot(MinecraftServer server, BeeTraitData traits, MachineRecipeRuntime.Snapshot recipes,
                       LegacyBeeIngredients.PreparedBlockTags blockTags, Map<ResourceLocation, Set<ResourceLocation>> entityTags,
                       BeeDeathLoot deathLoot, @Nullable BeekeeperProfession.WorldOffers beekeeperOffers,
                       BeeSpawnRules spawnRules) throws IOException {
            this.server = server;
            this.beekeeperOffers = beekeeperOffers;
            this.traits = traits;
            this.recipes = recipes;
            this.flowerTags = blockTags.flowers;
            this.sculkSubstrates = blockTags.sculk;
            this.entityTags = entityTags;
            this.deathLoot = deathLoot;
            this.spawnRules = spawnRules;
            Map<ResourceLocation, List<ItemStack>> foodTags = new LinkedHashMap<>();
            // Send only tags used by registered bee definitions, not the server's entire item-tag registry.
            for (BeeDefinition bee : BeeContent.definitions()) {
                bee.feedItems().tag().filter(recipes.itemTags::contains)
                        .ifPresent(tag -> foodTags.computeIfAbsent(tag, recipes.itemTags::displayStacks));
            }
            this.packet = WorldResourceView.encode(traits, flowerTags, entityTags, recipes.flowHives, recipes.hives(),
                    recipes.machines, recipes.mutationDisplays, foodTags, recipes.itemTags.workbenchDisplays(), recipes.brewing.view());
        }
    }

    @Nullable
    public static BeekeeperProfession.WorldOffers serverBeekeeperOffers(@Nullable MinecraftServer server) {
        ServerSnapshot active = serverData;
        return active != null && active.server == server ? active.beekeeperOffers : null;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void reload(CommandEvent event) {
        // Forge 1.12 dispatches this event after the vanilla permission check and before running the command.
        if (!(event.getCommand() instanceof CommandReload) || event.getParameters().length != 0) return;
        MinecraftServer server = event.getSender().getServer();
        if (server == null || !server.isCallingFromMinecraftThread()) return;
        final ServerSnapshot candidate;
        try {
            candidate = prepare(server);
        } catch (IOException | RuntimeException invalid) {
            LOGGER.warn("Resourceful Bees resource reload failed; keeping the previous server resources", invalid);
            TextComponentString message = new TextComponentString("Resourceful Bees kept the previous server resources: " + invalid.getMessage());
            message.getStyle().setColor(TextFormatting.RED);
            event.getSender().sendMessage(message);
            event.setCanceled(true);
            return;
        }
        apply(candidate);
        byte[] packet = candidate.packet;
        for (EntityPlayerMP player : server.getPlayerList().getPlayers()) {
            PortNetwork.worldResources(player, packet);
            refreshOpenCrafting(player.openContainer);
        }
        // Vanilla still reloads its own advancements, loot and functions.
    }

    static void refreshOpenCrafting(Container open) {
        // A 1.12 result slot is only computed when its matrix changes. Re-evaluate unchanged open
        // matrices on accepted reload as well, or the result from the previous tag stays takeable.
        if (open instanceof ContainerWorkbench) {
            open.onCraftMatrixChanged(((ContainerWorkbench) open).craftMatrix);
        } else if (open instanceof ContainerPlayer) {
            open.onCraftMatrixChanged(((ContainerPlayer) open).craftMatrix);
        }
    }

    @SubscribeEvent
    public static void login(PlayerEvent.PlayerLoggedInEvent event) {
        ServerSnapshot data = serverData;
        if (data != null && event.player instanceof EntityPlayerMP && !(event.player instanceof FakePlayer)) {
            PortNetwork.worldResources((EntityPlayerMP) event.player, data.packet);
        }
    }

    public static boolean applyClient(byte[] snapshot) {
        try {
            clientData = WorldResourceView.decode(snapshot);
            return true;
        } catch (IOException | RuntimeException invalid) {
            LOGGER.warn("Rejected Resourceful Bees server resource view", invalid);
            return false;
        }
    }

    public static void clearClient() { clientData = null; }

    public static BeeDeathLoot serverBeeDeathLoot() {
        ServerSnapshot active = serverData;
        return active == null ? BeeDeathLoot.EMPTY : active.deathLoot;
    }

    /** Null only when no server snapshot is published; a published empty tag rejects every state. */
    @Nullable public static Predicate<IBlockState> serverSculkSubstrates() {
        ServerSnapshot active = serverData;
        return active == null ? null : active.sculkSubstrates;
    }

    @Nullable public static BeeTraitData current(boolean client) {
        if (client) {
            WorldResourceView active = clientData;
            return active == null ? null : active.traits;
        }
        ServerSnapshot active = serverData;
        return active == null ? null : active.traits;
    }

    @Nullable static Map<ResourceLocation, Set<ResourceLocation>> blockTags(boolean client) {
        if (client) {
            WorldResourceView active = clientData;
            return active == null ? null : active.flowerTags;
        }
        ServerSnapshot active = serverData;
        return active == null ? null : active.flowerTags;
    }

    static RecipeItemTags clientCraftingTags() {
        WorldResourceView view = clientData;
        // An explicitly empty server tag is authoritative, not a request for bundled fallback.
        if (view != null && view.craftingTags != null) return view.craftingTags;
        RecipeItemTags bundled = MachineRecipeRuntime.bundledItemTags();
        return bundled == null ? RecipeItemTags.none() : bundled;
    }

    @Nullable static RecipeItemTags feedTags(boolean client) {
        if (client) {
            WorldResourceView active = clientData;
            if (active != null && active.foodTags != null) return active.foodTags;
        } else {
            ServerSnapshot active = serverData;
            if (active != null) return active.recipes.itemTags;
        }
        return MachineRecipeRuntime.bundledItemTags();
    }

    private static Map<ResourceLocation, Set<ResourceLocation>> serverEntityTypeTags() {
        ServerSnapshot active = serverData;
        return active == null ? MachineRecipeRuntime.bundledEntityTags() : active.entityTags;
    }

    public static Set<ResourceLocation> serverEntityTypeTag(ResourceLocation tag) {
        return serverEntityTypeTags().getOrDefault(tag, Collections.emptySet());
    }

    public static Set<ResourceLocation> clientEntityTypeTag(ResourceLocation tag) {
        WorldResourceView active = clientData;
        Map<ResourceLocation, Set<ResourceLocation>> tags = active == null ? MachineRecipeRuntime.bundledEntityTags() : active.entityTags;
        return tags.getOrDefault(tag, Collections.emptySet());
    }

    /** Displays follow the connected server and revert to bundled data when offline. */
    public static List<FlowHiveDisplay> clientFlowHives() {
        WorldResourceView active = clientData;
        return active == null ? MachineRecipeRuntime.bundledFlowHives() : active.flowHives;
    }

    public static List<HiveDisplay> clientHives() {
        WorldResourceView active = clientData;
        return active == null ? MachineRecipeRuntime.bundledHives() : active.hives;
    }

    public static List<MachineDisplays.Solidification> clientSolidifications() { return clientMachines().solidifications; }

    public static List<MachineDisplays.HoneyFuel> clientHoneyFuels() { return clientMachines().honeyFuels; }

    public static List<CentrifugeDisplay> clientCentrifuges() { return clientMachines().centrifuges; }

    public static List<BreederDisplay> clientBreeding() { return clientMachines().breeding; }

    /** Use the client section, never the integrated server's live brewing data. */
    public static BrewingRecipeView clientBrewing() {
        WorldResourceView view = clientData;
        return view == null || view.brewing == null ? MachineRecipeRuntime.bundledBrewing() : view.brewing;
    }

    public static Map<ResourceLocation, List<RuleView>> clientMutations() {
        WorldResourceView active = clientData;
        return active == null ? MachineRecipeRuntime.bundledMutations() : active.mutations;
    }

    private static MachineDisplays clientMachines() {
        WorldResourceView active = clientData;
        return active == null ? MachineRecipeRuntime.bundledMachines() : active.machines;
    }

    public static BeeTraits profile(BeeDefinition bee, boolean client) {
        BeeTraitData data = current(client);
        return data == null ? bee.traits() : data.profile(bee);
    }

    @Nullable public static BeeAbilityDefinition ability(ResourceLocation id, boolean client) {
        BeeTraitData data = current(client);
        return data == null ? BUILT_INS.get(id) : data.ability(id);
    }

    public static Set<ResourceLocation> traitIds(boolean client) {
        BeeTraitData data = current(client);
        return data == null ? ResourcefulBees.defaults().ids(BundledDefaults.Kind.TRAIT) : data.traitIds();
    }

    @Nullable public static JsonObject trait(ResourceLocation id, boolean client) {
        BeeTraitData data = current(client);
        return data == null ? ResourcefulBees.defaults().definition(BundledDefaults.Kind.TRAIT, id).orElse(null) : data.trait(id);
    }

    private static void log(BeeTraitData data) {
        LOGGER.info("Resourceful Bees loaded {} trait(s) and {} ability definition(s)", data.traitIds().size(), data.abilityCount());
    }
}
