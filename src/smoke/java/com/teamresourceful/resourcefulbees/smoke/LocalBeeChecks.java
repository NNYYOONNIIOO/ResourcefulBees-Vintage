package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.client.RenderResourcefulBee;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.item.ItemBeeEgg;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.renderer.ItemModelMesher;
import net.minecraft.client.resources.IResource;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class LocalBeeChecks {
    static final String MODE = "resourcefulbees.smoke.localBees";
    private static final String WORLD = "ResourcefulBeesLocalBee";
    private static final Path LEVEL = Paths.get("saves", WORLD, "level.dat");
    private static final Path UUIDS = Paths.get("local-bee-uuids.txt");
    private static final ResourceLocation[] IDS = {
            PortContent.id("archive_test_bee"), PortContent.id("nectar_test_bee"),
            new ResourceLocation("smokepack", "orchard/third_party_bee")
    };
    private static final int[] HIVE_TIME = {1321, 923, 1467};

    private final boolean read;
    private final TraitReloadChecks reload;
    private volatile boolean finishedChecks;
    private boolean leftWorld;
    private volatile List<UUID> bees;
    private volatile boolean clientTrackedAll;

    LocalBeeChecks(String mode) {
        read = "read".equals(mode);
        reload = read ? null : new TraitReloadChecks();
    }

    void launch(Minecraft client) throws IOException {
        require(Files.isRegularFile(Paths.get("config", "resourcefulbees", "bees", "Coal.json")), "Bundled bee file was not generated");
        require(Files.isRegularFile(Paths.get("config", "resourcefulbees", "bee_traits", "sculk.json")), "Default trait file was not generated");
        ModContainer fixture = Loader.instance().getIndexedModList().get("rbexternalfixture");
        require(fixture != null && fixture.getSource().isFile()
                        && fixture.getSource().getName().equals("external-bee-test-fixture.jar"),
                "FML did not load the external fixture as a mod JAR");
        ItemModelMesher models = client.getRenderItem().getItemModelMesher();
        for (int i = 0; i < IDS.length; i++) {
            ResourceLocation id = IDS[i];
            ItemBeeEgg egg = BeeContent.egg(id);
            ResourceLocation eggId = new ResourceLocation(id.getResourceDomain(), id.getResourcePath() + "_spawn_egg");
            require(egg != null && eggId.equals(egg.getRegistryName()) && ForgeRegistries.ITEMS.getValue(eggId) == egg,
                    "Wrong custom egg: " + id);
            require(models.getItemModel(new ItemStack(egg)) != models.getModelManager().getMissingModel(), "Unbaked custom egg: " + id);
            require(BeeContent.definition(id).hiveTime() == HIVE_TIME[i], "Wrong custom data: " + id);
            ResourceLocation texture = PortContent.id("textures/entity/" + BeeContent.definition(id).texture() + ".png");
            try (IResource asset = client.getResourceManager().getResource(texture)) {
                require(asset.getInputStream().read() == 137, "Custom bee texture is not the packaged PNG: " + texture);
            }
        }
        CustomHoneyChecks.models(client);
        PotteryChecks.models(client);
        CustomCombChecks.verify(client);
        if (read) {
            require(Files.isRegularFile(LEVEL), "Read phase requires an existing Minecraft save");
            bees = Files.readAllLines(UUIDS, StandardCharsets.UTF_8).stream().map(UUID::fromString).collect(Collectors.toList());
            require(bees.size() == IDS.length, "Unexpected number of saved custom bees");
        }
        client.launchIntegratedServer(WORLD, WORLD, read ? null
                : new WorldSettings(9678659, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
    }

    void observe(Minecraft client) {
        List<UUID> expected = bees;
        if (reload != null && clientTrackedAll) {
            if (client.world != null && finishedChecks && reload.readyToLeave() && !leftWorld) {
                leftWorld = true;
                client.world.sendQuittingDisconnectingPacket();
                client.loadWorld(null);
                client.displayGuiScreen(new GuiMainMenu());
            }
            if (client.world == null) reload.observe(null);
            else if (expected != null) {
                UUID bee = expected.get(1);
                client.world.getLoadedEntityList().stream().filter(e -> bee.equals(e.getUniqueID())).findFirst().ifPresent(reload::observe);
            }
        }
        if (client.world == null || expected == null || clientTrackedAll) return;
        for (int i = 0; i < IDS.length; i++) {
            UUID uuid = expected.get(i);
            Entity entity = client.world.getLoadedEntityList().stream().filter(e -> uuid.equals(e.getUniqueID())).findFirst().orElse(null);
            if (entity == null) return;
            require(entity instanceof EntityResourcefulBee && IDS[i].equals(EntityList.getKey(entity))
                            && RenderResourcefulBee.class.isInstance(client.getRenderManager().getEntityRenderObject(entity)),
                    "Wrong client spawn discriminator or renderer for " + IDS[i]);
        }
        clientTrackedAll = true;
        FMLLog.log.info("[local bee smoke] Client tracked all {} configured species with their own renderers", IDS.length);
    }

    boolean tick(WorldServer world, EntityPlayerMP player) throws IOException {
        if (bees == null) {
            List<UUID> spawned = new ArrayList<>();
            BlockPos origin = player.getPosition().down();
            for (int i = 0; i < IDS.length; i++) {
                ResourceLocation id = IDS[i];
                BlockPos base = origin.add(2 + i * 3, 0, 1);
                world.setBlockState(base, Blocks.COBBLESTONE.getDefaultState());
                ItemBeeEgg egg = BeeContent.egg(id);
                player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(egg));
                require(egg.onItemUse(player, world, base, EnumHand.MAIN_HAND, EnumFacing.UP, 0.5F, 1, 0.5F) == EnumActionResult.SUCCESS,
                        "Egg did not spawn " + id);
                List<EntityResourcefulBee> found = world.getEntitiesWithinAABB(EntityResourcefulBee.class,
                        new AxisAlignedBB(base.up()).grow(1), bee -> id.equals(EntityList.getKey(bee)));
                require(found.size() == 1, "No registered entity for " + id);
                EntityResourcefulBee bee = found.get(0);
                bee.enablePersistence();
                bee.setNoAI(true);
                bee.setHasNectar(true);
                spawned.add(bee.getUniqueID());
            }
            Files.write(UUIDS, spawned.stream().map(UUID::toString).collect(Collectors.toList()), StandardCharsets.UTF_8);
            bees = Collections.unmodifiableList(spawned);
        }
        if (!clientTrackedAll) return false;
        if (finishedChecks) {
            if (reload != null) reload.serverTick(world, player, (EntityResourcefulBee) world.getEntityFromUuid(bees.get(1)));
            return false;
        }
        Set<Class<?>> classes = new HashSet<>();
        for (int i = 0; i < IDS.length; i++) {
            Entity entity = world.getEntityFromUuid(bees.get(i));
            require(entity instanceof EntityResourcefulBee && IDS[i].equals(EntityList.getKey(entity)), "Lost saved entity " + IDS[i]);
            EntityResourcefulBee bee = (EntityResourcefulBee) entity;
            require(classes.add(bee.getClass()) && bee.hasNectar(), "Lost species class or nectar for " + IDS[i]);
            if (IDS[i].equals(PortContent.id("nectar_test_bee"))) {
                require(bee.isEntityInvulnerable(DamageSource.CACTUS) && bee.isEntityInvulnerable(DamageSource.MAGIC)
                        && !bee.isEntityInvulnerable(DamageSource.GENERIC), "Loose and ZIP startup trait damage immunities were not applied");
            }
            NBTTagCompound nbt = new NBTTagCompound();
            require(bee.writeToNBTAtomically(nbt) && IDS[i].toString().equals(nbt.getString("id")), "Wrong serialized entity ID");
        }
        FMLLog.log.info("[local trait smoke] Verified both damage immunities on the real configured bee");
        CustomHoneyChecks.world(world, player, read);
        PotteryChecks.world(world, player, read);
        if (!read) {
            Path exports = GenerateCommandChecks.verify(world, player);
            MachineReloadChecks.verify(world, player, exports);
            BreederOverlapChecks.verify(world, player);
            RecipePriorityChecks.verify(world, player);
            FlowerTagChecks.verify(world, player);
        } else {
            MachineReloadChecks.reopenJar(world, player);
        }
        FMLLog.log.info("[local bee smoke] {} all {} configured entities, exact Forge IDs, UUIDs and nectar",
                read ? "Reopened" : "Spawned", IDS.length);
        finishedChecks = true;
        return read;
    }

    boolean passedAfterDisconnect() { return reload != null && reload.done(); }
}
