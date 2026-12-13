package com.teamresourceful.resourcefulbees.smoke.beeboxrelease;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.yggdrasil.YggdrasilAuthenticationService;
import com.teamresourceful.resourcefulbees.beebox.BeeBoxOccupants;
import com.teamresourceful.resourcefulbees.beebox.BlockBeeBox;
import com.teamresourceful.resourcefulbees.beebox.TileBeeBox;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.RecipeEntityTags;
import com.teamresourceful.resourcefulbees.registry.BeeBoxContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.profiler.Profiler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedPlayerList;
import net.minecraft.server.dedicated.DedicatedServer;
import net.minecraft.server.dedicated.PropertyManager;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerProfileCache;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.datafix.DataFixesManager;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.storage.AnvilSaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.ForgeVersion;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.thread.SidedThreadGroups;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import net.minecraftforge.fml.relauncher.Side;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Only the standing survival path: real command dispatch, block harvest, world entities and drops. */
public final class BeeBoxReleaseProbe {
    private static final FMLCommonHandler FML = FMLCommonHandler.instance();
    private static final String WORLD = "bee-box-release-world";
    private static final String PORT = "resourcefulbees-port.jar";
    private static final String FFD = "farmers-future-delight-9983436.jar";
    private static final String OVERRIDE = "{\"replace\":true,\"values\":[\"minecraft:bee\"]}";
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation NATIVE = FFDEntities.BEE_ID;

    public static void main(String[] args) {
        new Thread(SidedThreadGroups.SERVER, BeeBoxReleaseProbe::run, "Server thread").start();
    }

    private static void run() {
        String mode = System.getProperty("rb.beeBoxRelease.mode", "");
        String runId = System.getProperty("rb.beeBoxRelease.id", "");
        JsonObject evidence = new JsonObject();
        evidence.addProperty("mode", mode);
        evidence.addProperty("run_id", runId);
        evidence.addProperty("jvm", ManagementFactory.getRuntimeMXBean().getName());
        int exit = 1;
        try {
            UUID.fromString(runId);
            require("fixed".equals(mode) || "pre-fix".equals(mode), "Use the private Bee Box release runner");
            require(Boolean.getBoolean("java.awt.headless") && FML.getEffectiveSide() == Side.SERVER, "Expected logical server");
            require(noDedicatedFiles() && Files.notExists(Paths.get(WORLD)), "Expected a fresh probe profile");
            verifyInWorld("pre-fix".equals(mode), evidence);
            require(noDedicatedFiles(), "Normal dedicated startup files appeared");
            exit = 0;
        } catch (Throwable failure) {
            evidence.addProperty("error", failure.toString());
            FMLLog.log.error("[bee box release] FAIL", failure);
        }
        try {
            evidence.addProperty("status", exit == 0 ? "PASS" : "FAIL");
            write(Paths.get("bee-box-release.json"), new GsonBuilder().setPrettyPrinting().create().toJson(evidence));
        } catch (Exception failure) {
            FMLLog.log.error("[bee box release] Failed to write evidence", failure);
            exit = 1;
        }
        FML.exitJava(exit, false);
    }

    // Same private stock lifecycle as ResolveHarvestProbe and the existing Anvil probes.
    private static void verifyInWorld(boolean old, JsonObject evidence) throws IOException {
        Bootstrap.register();
        File here = new File(".");
        YggdrasilAuthenticationService auth = new YggdrasilAuthenticationService(Proxy.NO_PROXY, WORLD);
        DedicatedServer server = new DedicatedServer(here, DataFixesManager.createFixer(), auth,
                auth.createMinecraftSessionService(), auth.createProfileRepository(),
                new PlayerProfileCache(auth.createProfileRepository(), new File(here, "bee-box-usercache.json"))) {
            @Override public boolean init() { throw new AssertionError("Do not start a normal dedicated server"); }
        };
        ReflectionHelper.setPrivateValue(DedicatedServer.class, server,
                new PropertyManager(new File(here, "bee-box-fixture.properties")), "settings", "field_71340_o");
        ReflectionHelper.setPrivateValue(MinecraftServer.class, server, Thread.currentThread(), "serverThread", "field_175590_aa");
        server.setPlayerList(new DedicatedPlayerList(server));
        server.setCanSpawnAnimals(true);
        FML.onServerStart(server);
        FML.onServerStarted();
        require("14.23.5.2859".equals(ForgeVersion.getVersion()), "Wrong Forge build");
        checkSource("resourcefulbees", PORT, null);
        checkSource("farmers_future_delight", FFD, "1.7.1");
        evidence.addProperty("forge", ForgeVersion.getVersion());
        evidence.addProperty("ffd", "1.7.1:9983436");
        evidence.addProperty("port", PORT);
        require(FML.handleServerAboutToStart(server), "Forge rejected headless setup");

        WorldSettings flat = new WorldSettings(9983436L, GameType.SURVIVAL, false, false, WorldType.FLAT);
        AnvilSaveHandler save = new AnvilSaveHandler(here, WORLD, false, server.getDataFixer());
        WorldServer world = (WorldServer) new WorldServer(server, save, new WorldInfo(flat, WORLD), 0, new Profiler()).init();
        MinecraftForge.EVENT_BUS.post(new WorldEvent.Load(world));
        require(FML.handleServerStarting(server), "Forge rejected world start");
        FML.handleServerStarted();
        try {
            for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) world.getChunkProvider().provideChunk(x, z);
            EntityPlayerMP player = new EntityPlayerMP(server, world, new GameProfile(new UUID(0L, 1L), "RBBeeBoxProbe"),
                    new PlayerInteractionManager(world));
            new NetHandlerPlayServer(server, new NetworkManager(EnumPacketDirection.SERVERBOUND), player);
            player.setGameType(GameType.SURVIVAL);
            player.setSneaking(false);
            verifyReload(server, world, player, old, evidence);
        } finally {
            FML.handleServerStopping();
            MinecraftForge.EVENT_BUS.post(new WorldEvent.Unload(world));
            world.flush();
            DimensionManager.setWorld(0, null, server);
            FML.handleServerStopped();
        }
    }

    private static void verifyReload(MinecraftServer server, WorldServer world, EntityPlayerMP player,
                                     boolean old, JsonObject evidence) throws IOException {
        require(server.getWorld(0) == world && server.isCallingFromMinecraftThread(), "Wrong command world/thread");
        Set<ResourceLocation> defaults = tag();
        require(defaults.contains(NATIVE) && defaults.contains(COAL), "Default tag must admit both bees: " + defaults);
        String[] names = {"default", "ffd-only", "restored"};
        Box[][] fixtures = new Box[names.length][2];
        // Stock capture on placed Tiles, including the temporary variant. None is a live duplicate.
        // Prepare all boxes BEFORE the first reload to rule out a capture-time membership decision.
        for (int i = 0; i < names.length; i++) {
            fixtures[i][0] = new Box(world, new BlockPos(3 + 5 * i, 64, 3), BeeBoxContent.REUSABLE);
            fixtures[i][1] = new Box(world, new BlockPos(3 + 5 * i, 64, 10), BeeBoxContent.TEMPORARY);
        }
        JsonObject phases = new JsonObject();
        evidence.add("phases", phases);
        checkPhase(phases, names[0], 0, world, player, fixtures[0], true);

        Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/beebox-release");
        Path override = pack.resolve("data/minecraft/tags/entity_type/beehive_inhabitors.json");
        Files.createDirectories(override.getParent());
        write(pack.resolve("pack.mcmeta"), "{\"pack\":{\"pack_format\":3,\"description\":\"Portable Bee Box release fixture\"}}");
        write(override, OVERRIDE);
        int applied = server.getCommandManager().executeCommand(server, "/reload");
        require(applied == 1 && tag().equals(Collections.singleton(NATIVE)),
                "Real /reload must publish exactly the FFD alias of minecraft:bee; got " + applied + ": " + tag());
        evidence.addProperty("world_override", OVERRIDE);
        checkPhase(phases, names[1], applied, world, player, fixtures[1], old);

        Files.delete(override);
        int restored = server.getCommandManager().executeCommand(server, "/reload");
        require(restored == 1 && tag().equals(defaults), "Real /reload must restore the original default tag");
        checkPhase(phases, names[2], restored, world, player, fixtures[2], true);
    }

    private static void checkPhase(JsonObject phases, String name, int reloaded, WorldServer world, EntityPlayerMP player,
                                   Box[] boxes, boolean allowCoal) {
        JsonObject proof = new JsonObject();
        phases.add(name, proof);
        proof.addProperty("reload_result", reloaded);
        JsonArray tags = new JsonArray();
        tag().stream().map(ResourceLocation::toString).sorted().forEach(tags::add);
        proof.add("tag", tags);
        JsonArray checks = new JsonArray();
        proof.add("boxes", checks);
        for (Box box : boxes) {
            JsonObject row = new JsonObject();
            checks.add(row);
            box.harvest(world, player, allowCoal, row);
        }
    }

    private static Set<ResourceLocation> tag() {
        return BeeTraitRuntime.serverEntityTypeTag(RecipeEntityTags.INHABITANTS);
    }

    private static final class Box {
        final BlockPos pos;
        final BlockBeeBox block;
        final TileBeeBox tile;
        final NBTTagList stored;
        final Map<ResourceLocation, UUID> original = new LinkedHashMap<>();

        Box(WorldServer world, BlockPos pos, BlockBeeBox block) {
            this.pos = pos;
            this.block = block;
            require(world.isAirBlock(pos) && world.setBlockState(pos, block.getDefaultState(), 3)
                    && world.getTileEntity(pos) instanceof TileBeeBox, "Cannot place " + block.getRegistryName());
            tile = (TileBeeBox) world.getTileEntity(pos);
            for (ResourceLocation type : new ResourceLocation[]{NATIVE, COAL}) {
                Entity bee = EntityList.createEntityByIDFromName(type, world);
                require(bee instanceof EntityBee && type.equals(EntityList.getKey(bee))
                        && (bee.getClass() == EntityBee.class) == NATIVE.equals(type), "Missing real bee " + type);
                bee.setPosition(pos.getX() + .5D, pos.getY(), pos.getZ() + .5D);
                require(tile.storeBee((EntityBee) bee), "Tile refused " + type);
                original.put(type, bee.getUniqueID());
            }
            stored = occupants(tile);
            require(stored.tagCount() == 2 && tile.beeCount() == 2, "Malformed capture fixture");
            for (int i = 0; i < stored.tagCount(); i++) {
                NBTTagCompound entry = stored.getCompoundTagAt(i);
                NBTTagCompound data = entry.getCompoundTag("EntityData");
                ResourceLocation type = new ResourceLocation(entry.getString("EntityType"));
                require(data.hasUniqueId("UUID") && data.getUniqueId("UUID").equals(original.get(type)), "Saved UUID differs for " + type);
            }
        }

        void harvest(WorldServer world, EntityPlayerMP player, boolean allowCoal, JsonObject row) {
            String name = block.getRegistryName().toString();
            row.addProperty("block", name);
            row.add("stored", ids(original));
            require(world.getTileEntity(pos) == tile && stored.equals(occupants(tile)), name + ": changed before harvest");
            for (UUID id : original.values()) require(world.getEntityFromUuid(id) == null, name + ": live duplicate " + id);
            require(!player.isSneaking() && player.interactionManager.getGameType() == GameType.SURVIVAL
                    && world.getGameRules().getBoolean("doTileDrops"), "Expected standing survival with drops enabled");
            Set<Entity> before = Collections.newSetFromMap(new IdentityHashMap<>());
            before.addAll(world.loadedEntityList);
            player.setPosition(pos.getX() + .5D, pos.getY(), pos.getZ() + 2.5D);
            require(player.interactionManager.tryHarvestBlock(pos) && world.isAirBlock(pos)
                    && world.getTileEntity(pos) == null, name + ": not harvested by the real player manager");
            row.addProperty("removed", true);

            Map<ResourceLocation, UUID> released = new LinkedHashMap<>();
            List<ItemStack> drops = new ArrayList<>();
            for (Entity entity : world.loadedEntityList) {
                if (before.contains(entity)) continue;
                require(!entity.isDead, "Unexpected dead entity during harvest");
                if (entity instanceof EntityItem) {
                    drops.add(((EntityItem) entity).getItem());
                } else {
                    ResourceLocation type = EntityList.getKey(entity);
                    UUID id = entity.getUniqueID();
                    require(entity instanceof EntityBee && id.equals(original.get(type)) && world.getEntityFromUuid(id) == entity
                            && released.put(type, id) == null, name + ": unexpected entity or UUID " + type + " " + id);
                }
            }
            row.add("released", ids(released));
            JsonArray actualDrops = new JsonArray();
            row.add("drops", actualDrops);
            for (ItemStack stack : drops) {
                JsonObject item = new JsonObject();
                item.addProperty("item", String.valueOf(stack.getItem().getRegistryName()));
                item.addProperty("count", stack.getCount());
                item.addProperty("occupants", BeeBoxOccupants.read(stack).tagCount());
                item.addProperty("has_tag", stack.hasTagCompound());
                actualDrops.add(item);
            }
            if (block == BeeBoxContent.REUSABLE) {
                require(drops.size() == 1 && drops.get(0).getItem() == Item.getItemFromBlock(block)
                        && drops.get(0).getCount() == 1 && !drops.get(0).hasTagCompound(), name + ": expected only one empty box");
            } else {
                require(drops.isEmpty(), name + ": temporary box must drop nothing");
            }
            Map<ResourceLocation, UUID> expected = new LinkedHashMap<>(original);
            if (!allowCoal) expected.remove(COAL);
            require(released.equals(expected), name + ": expected " + expected + " but actually released " + released);
            require(allowCoal || world.getEntityFromUuid(original.get(COAL)) == null, name + ": disallowed UUID exists in world");
        }
    }

    private static NBTTagList occupants(TileBeeBox tile) {
        return tile.writeToNBT(new NBTTagCompound()).getTagList("occupants", NBT.TAG_COMPOUND);
    }

    private static JsonObject ids(Map<ResourceLocation, UUID> values) {
        JsonObject result = new JsonObject();
        values.forEach((type, id) -> result.addProperty(type.toString(), id.toString()));
        return result;
    }

    private static void checkSource(String id, String name, String version) throws IOException {
        ModContainer mod = Loader.instance().getIndexedModList().get(id);
        require(mod != null && (version == null || version.equals(mod.getVersion()))
                && mod.getSource().getCanonicalFile().equals(new File("mods", name).getCanonicalFile()), "Wrong loaded " + id);
    }

    private static boolean noDedicatedFiles() {
        return Files.notExists(Paths.get("eula.txt")) && Files.notExists(Paths.get("server.properties"));
    }

    private static void write(Path path, String text) throws IOException {
        Files.write(path, (text + "\n").getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    private static void require(boolean condition, String error) {
        if (!condition) throw new AssertionError(error);
    }
}
