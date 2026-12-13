package com.teamresourceful.resourcefulbees.smoke;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations.WorkstationMapping;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Release-only opt-in fixture. The game, not the probe, discovers and claims the default workstation. */
@Mod(modid = "rb112_beekeeper_workstation_probe", name = "Beekeeper Workstation Release Probe", version = "1.0",
        clientSideOnly = true, acceptableRemoteVersions = "*", dependencies = "required-after:resourcefulbees")
public final class BeekeeperWorkstationProbe {
    private static final String MODE = "resourcefulbees.smoke.beekeeperWorkstation";
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees:beekeeper");
    private static final ResourceLocation OAK = new ResourceLocation("resourcefulbees:nest/oak/1");
    private static final ResourceLocation OVERRIDE = new ResourceLocation("minecraft:gold_block");
    private final String phase = System.getProperty(MODE + ".phase", "fresh");
    private final BeekeeperTradeChecks trades = new BeekeeperTradeChecks(
            "explicit".equals(phase) ? OVERRIDE : OAK, !"fresh".equals(phase), "fresh".equals(phase));
    private volatile boolean launched;
    private volatile boolean passed;
    private boolean reported;

    @Mod.EventHandler public void init(FMLInitializationEvent ignored) {
        if (Boolean.getBoolean(MODE)) MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent public void clientTick(TickEvent.ClientTickEvent event) throws IOException {
        if (event.phase != TickEvent.Phase.END || reported) return;
        Minecraft client = Minecraft.getMinecraft();
        if (!launched && client.currentScreen instanceof GuiMainMenu) {
            checkMappings(phase);
            if (!"baseline".equals(phase) && !"disabled".equals(phase)) {
                client.gameSettings.pauseOnLostFocus = false;
                launched = true;
                trades.launch(client);
            } else {
                passed = true;
            }
        }
        if (passed) {
            String result;
            switch (phase) {
                case "baseline": result = "STOCK CHEST"; break;
                case "disabled": result = "WILDCARD DISABLED"; break;
                case "explicit": result = "EXPLICIT CLAIM ONE SALE"; break;
                case "old-fallback": result = "OLD FALLBACK CLAIM ONE SALE"; break;
                case "fresh": result = "FULL LIFECYCLE AND WORKSITE PARITY"; break;
                default: throw new IllegalArgumentException("Unknown workstation smoke phase " + phase);
            }
            String sentinel = "PASS RB112 BEEKEEPER WORKSTATION " + result;
            Files.write(client.mcDataDir.toPath().resolve("beekeeper-workstation.txt"), sentinel.getBytes(StandardCharsets.UTF_8));
            reported = true;
            client.shutdown();
        } else if (launched) {
            trades.observe(client);
        }
    }

    @SubscribeEvent public void worldTick(TickEvent.WorldTickEvent event) {
        if (!launched || passed || event.phase != TickEvent.Phase.END || !(event.world instanceof WorldServer)
                || event.world.provider.getDimension() != 0) return;
        WorldServer world = (WorldServer) event.world;
        EntityPlayerMP player = world.getMinecraftServer().getPlayerList().getPlayerByUsername("RBBeekeeperProbe");
        if (player != null && player.world == world) passed = trades.tick(world, player);
    }

    private static void checkMappings(String phase) {
        require(matches("minecraft:librarian", "librarian", "farmers_future_delight:lectern"), "Lost native librarian");
        require(matches("farmers_future_delight:mason", "mason", "farmers_future_delight:stonecutter"), "Lost FFD mason");
        List<WorkstationMapping> mappings = FFDProfessionWorkstations.getMappings(BEEKEEPER, "beekeeper");
        if ("disabled".equals(phase)) {
            require(mappings.isEmpty(), "Explicit disabled wildcard must suppress both default and old chest mappings");
            return;
        }
        require(mappings.size() == 1, "Expected one FFD mapping for the registered Beekeeper career");
        WorkstationMapping mapping = mappings.get(0);
        Set<ResourceLocation> ids = mapping.getMatchingStates().stream().map(IBlockState::getBlock)
                .map(Block::getRegistryName).collect(Collectors.toSet());
        if ("baseline".equals(phase)) {
            require(ids.size() == 1 && ids.contains(Blocks.CHEST.getRegistryName()) && mapping.usesOrdinaryChestFallback(),
                    "Stock FFD did not reproduce the chest fallback");
            return;
        }
        if ("explicit".equals(phase)) {
            require(ids.size() == 1 && ids.contains(OVERRIDE) && !mapping.usesOrdinaryChestFallback(),
                    "The exact override must win over both the default and the old chest row");
            return;
        }
        require(ids.size() == 74 && ids.stream().allMatch(id -> "resourcefulbees".equals(id.getResourceDomain())),
                "Expected 74 RB-only workstation blocks, found " + ids);
        require(!mapping.usesOrdinaryChestFallback() && !mapping.matches(Blocks.CHEST.getDefaultState()), "Chest fallback is still active");
        for (String id : new String[]{"resourcefulbees:nest/oak/1", "resourcefulbees:apiary/4", "resourcefulbees:flow_hive",
                "resourcefulbees:colony_controller"}) {
            require(block(id).getBlockState().getValidStates().stream().allMatch(mapping::matches), "Missing states for " + id);
        }
    }

    private static boolean matches(String profession, String career, String station) {
        return FFDProfessionWorkstations.getMappings(new ResourceLocation(profession), career).stream()
                .anyMatch(mapping -> mapping.matches(block(station).getDefaultState()));
    }

    private static Block block(String name) {
        ResourceLocation id = new ResourceLocation(name);
        Block block = ForgeRegistries.BLOCKS.getValue(id);
        require(block != null && id.equals(block.getRegistryName()), "Missing block " + id);
        return block;
    }

    private static void require(boolean condition, String detail) {
        if (!condition) throw new IllegalStateException(detail);
    }
}
