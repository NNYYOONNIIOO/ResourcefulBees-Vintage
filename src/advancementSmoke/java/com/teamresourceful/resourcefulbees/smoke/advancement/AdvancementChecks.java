package com.teamresourceful.resourcefulbees.smoke.advancement;

import com.google.gson.JsonObject;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.LegacyColor;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.advancements.Advancement;
import net.minecraft.advancements.AdvancementManager;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.CriterionProgress;
import net.minecraft.advancements.FrameType;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.EnumConnectionState;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.server.management.PlayerList;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.network.handshake.NetworkDispatcher;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.advancement.AdvancementSmokeProbe.SPAWN;
import static com.teamresourceful.resourcefulbees.smoke.advancement.AdvancementSmokeProbe.require;

/** Drive the ordinary ContainerPlayer listener; never trigger a criterion or grant progress directly. */
final class AdvancementChecks {
    private static final String ROSE = "resourcefulbees:gold_rose_bush", BOX = "resourcefulbees:bee_box";
    private static final ResourceLocation UNKNOWN = new ResourceLocation("resourcefulbees:advancement_smoke_unregistered");
    private static final int ROSE_SLOT = 8, BOX_SLOT = 7;

    private enum Node {
        ROOT("root", "inventory_changed"), JAR("bee_jar", "has_bee_jar"), FILLED("collect_bee", "has_filled_jar"),
        KITTEN("kitten_bee", "has_kitten_jar"), OREO("oreo_bee", "has_oreo_jar"),
        BOX("bee_box", "has_bee_box"), LOST("crafting_bee_box", "has_crafting_bee_box"),
        NEST("obtain_bee_nest", "has_nest");

        final String id, criterion;
        Node(String id, String criterion) { this.id = id; this.criterion = criterion; }
    }

    private enum Witness {
        KITTEN("Kitten", "resourcefulbees:kitten_bee", 1), OREO("Oreo", "resourcefulbees:oreo_bee", 2),
        COMMON("Common", "farmers_future_delight:bee", 1), WAITING("Waiting", null, 1),
        FFD_NEST("FfdNest", "farmers_future_delight:bee_nest", 0), FFD_HIVE("FfdHive", "farmers_future_delight:beehive", 0),
        RB_NEST("RbNest", "resourcefulbees:nest/oak/1", 0), RB_TIER4("RbTier4", "resourcefulbees:nest/oak/4", 0);

        final GameProfile profile;
        final String input;
        final int empties;
        Witness(String label, String input, int empties) {
            this.input = input;
            this.empties = empties;
            profile = new GameProfile(UUID.nameUUIDFromBytes(("rb-advancement:" + label).getBytes(StandardCharsets.UTF_8)), "Rba" + label);
        }
        boolean nest() { return empties == 0; }
        EnumSet<Node> awards() {
            if (nest()) return EnumSet.of(Node.ROOT, Node.NEST);
            if (this == WAITING) return EnumSet.of(Node.ROOT, Node.JAR);
            return EnumSet.of(Node.ROOT, Node.JAR, Node.FILLED,
                    this == KITTEN ? Node.KITTEN : this == OREO ? Node.OREO : Node.BOX);
        }
    }

    private final EnumMap<Node, Advancement> tree = new EnumMap<>(Node.class);

    AdvancementChecks(AdvancementManager manager) {
        for (Node node : Node.values()) {
            Advancement advancement = manager.getAdvancement(new ResourceLocation("resourcefulbees", "resourcefulbees/" + node.id));
            require(advancement != null && advancement.getCriteria().size() == 1
                    && advancement.getCriteria().containsKey(node.criterion), "Missing release criterion: " + node.id);
            tree.put(node, advancement);
        }
        hiddenChild(Node.KITTEN, Node.FILLED);
        hiddenChild(Node.OREO, Node.FILLED);
        hiddenChild(Node.LOST, Node.BOX);
    }

    private void hiddenChild(Node node, Node parent) {
        Advancement advancement = tree.get(node);
        require(advancement.getParent() == tree.get(parent) && advancement.getDisplay() != null
                && advancement.getDisplay().isHidden() && advancement.getDisplay().getFrame() == FrameType.CHALLENGE,
                "Wrong hidden challenge display or parent: " + node.id);
    }

    JsonObject exercise(WorldServer world, boolean write) throws IOException {
        List<EmbeddedChannel> channels = new ArrayList<>();
        try {
            return exercise(world, write, channels);
        } finally {
            for (EmbeddedChannel channel : channels) channel.finishAndReleaseAll();
        }
    }

    private JsonObject exercise(WorldServer world, boolean write, List<EmbeddedChannel> channels) throws IOException {
        MinecraftServer server = world.getMinecraftServer();
        PlayerList list = server.getPlayerList();
        JsonObject players = new JsonObject(), proof = new JsonObject();
        for (Witness witness : Witness.values()) {
            EntityPlayerMP player = new EntityPlayerMP(server, world, witness.profile, new PlayerInteractionManager(world));
            // Native advancement rewards (including FFD's recipe unlocks) use Forge's dispatcher.
            // Keep the real play connection in memory; no socket or login handshake is needed.
            NetworkManager net = new NetworkManager(EnumPacketDirection.SERVERBOUND);
            EmbeddedChannel channel = new EmbeddedChannel(net);
            channels.add(channel);
            net.setConnectionState(EnumConnectionState.PLAY);
            NetworkDispatcher dispatcher = NetworkDispatcher.allocAndSet(net, list);
            channel.pipeline().addBefore(channel.pipeline().context(net).name(), "forge:packet_handler", dispatcher);
            new NetHandlerPlayServer(server, net, player);
            // Check persisted progress before reading inventory or attaching the listener. Regranting cannot mask a bad save.
            require(player.inventory.isEmpty(), "New player already has inventory: " + player.getName());
            if (write) {
                initialPlay(world, player, witness);
                list.getPlayers().add(player); // Only enroll for the native save pass; there is no network login.
            } else {
                expect(player, witness.awards());
                require(list.readPlayerDataFromFile(player) != null, "Missing playerdata: " + player.getName());
            }
            players.add(witness.name(), checkpoint(player, witness));
            if (!write && witness == Witness.WAITING) {
                player.addSelfToInternalCraftingInventory();
                expect(player, witness.awards());
                // The type-only form used by machine output is also eligible, without captured EntityData.
                ItemStack typeOnly = BeeContainers.jar().displayJar(new ResourceLocation(Witness.COMMON.input), LegacyColor.solid(0xEDC343));
                require(ItemBeeJar.isFilled(typeOnly) && !ItemBeeJar.hasCapturedBee(typeOnly), "Expected a type-only jar");
                put(player, 0, typeOnly);
                expect(player, EnumSet.of(Node.ROOT, Node.JAR, Node.FILLED));
                proof.addProperty("cold_trigger", true);
            }
        }
        if (write) list.saveAllPlayerData();
        Path directory = world.getSaveHandler().getWorldDirectory().toPath();
        for (Witness witness : Witness.values()) {
            String uuid = witness.profile.getId().toString();
            for (Path file : new Path[]{directory.resolve("advancements").resolve(uuid + ".json"),
                    directory.resolve("playerdata").resolve(uuid + ".dat")}) {
                require(Files.isRegularFile(file) && Files.size(file) > 0, "Missing native save: " + file);
            }
        }
        proof.add("players", players);
        return proof;
    }

    private void initialPlay(WorldServer world, EntityPlayerMP player, Witness witness) {
        expect(player, EnumSet.noneOf(Node.class));
        player.setGameType(GameType.SURVIVAL);
        player.setPosition(SPAWN.getX() + 0.5D, SPAWN.getY(), SPAWN.getZ() + 0.5D);
        player.addSelfToInternalCraftingInventory();
        expect(player, EnumSet.noneOf(Node.class));
        put(player, ROSE_SLOT, stack(ROSE));
        expect(player, EnumSet.of(Node.ROOT));
        if (witness.nest()) {
            for (String nonNest : new String[]{"minecraft:log", "resourcefulbees:flow_hive"}) {
                put(player, 0, stack(nonNest));
                expect(player, EnumSet.of(Node.ROOT));
            }
            put(player, 0, stack(witness.input));
            return;
        }

        put(player, 0, new ItemStack(BeeContainers.jar(), witness.empties));
        expect(player, EnumSet.of(Node.ROOT, Node.JAR));
        if (witness == Witness.WAITING) {
            require(!EntityList.isRegistered(UNKNOWN), "Unknown-type negative is unexpectedly registered");
            put(player, 0, BeeContainers.jar().displayJar(UNKNOWN, LegacyColor.solid(0xEDC343)));
            return;
        }
        if (witness == Witness.COMMON) {
            put(player, BOX_SLOT, stack(BOX));
            expect(player, EnumSet.of(Node.ROOT, Node.JAR, Node.BOX));
        }
        ResourceLocation species = new ResourceLocation(witness.input);
        Entity bee = EntityList.createEntityByIDFromName(species, world);
        require(bee != null && species.equals(EntityList.getKey(bee)), "Missing registered bee: " + species);
        bee.setPosition(player.posX + 1D, player.posY, player.posZ);
        require(world.spawnEntity(bee), "Could not spawn capture target: " + species);
        require(player.interactOn(bee, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS && bee.isDead,
                "Actual jar interaction did not capture " + species);
        player.inventoryContainer.detectAndSendChanges();
        require(bee.getUniqueID().equals(occupantId(filledJar(player, species))), "Capture changed the bee UUID: " + species);
    }

    private JsonObject checkpoint(EntityPlayerMP player, Witness witness) {
        JsonObject proof = new JsonObject();
        require(witness.profile.getId().equals(player.getUniqueID()) && player.interactionManager.getGameType() == GameType.SURVIVAL,
                "Wrong saved player identity or mode: " + witness.profile.getName());
        proof.addProperty("uuid", player.getUniqueID().toString());
        proof.add("criteria", expect(player, witness.awards()));
        requireStack(player, ROSE_SLOT, ROSE);
        if (witness.nest()) {
            requireStack(player, 0, witness.input);
            proof.addProperty("nest_item", witness.input);
        } else if (witness == Witness.WAITING) {
            ItemStack held = player.getHeldItemMainhand();
            require(UNKNOWN.equals(ItemBeeJar.species(held)) && !ItemBeeJar.hasCapturedBee(held), "Lost unknown-type control");
            proof.addProperty("unregistered_jar", UNKNOWN.toString());
        } else {
            ResourceLocation species = new ResourceLocation(witness.input);
            ItemStack filled = filledJar(player, species);
            ItemStack held = player.getHeldItemMainhand();
            require(witness.empties == 1 ? held == filled
                    : held.getItem() == BeeContainers.jar() && held.getCount() == 1 && !ItemBeeJar.isFilled(held),
                    "Wrong jar remainder after capture/save: " + species);
            if (witness == Witness.COMMON) requireStack(player, BOX_SLOT, BOX);
            proof.addProperty("jar_type", species.toString());
            proof.addProperty("captured_uuid", occupantId(filled).toString());
        }
        return proof;
    }

    private JsonObject expect(EntityPlayerMP player, EnumSet<Node> expected) {
        JsonObject criteria = new JsonObject();
        for (Node node : Node.values()) {
            AdvancementProgress progress = player.getAdvancements().getProgress(tree.get(node));
            CriterionProgress criterion = progress.getCriterionProgress(node.criterion);
            boolean done = expected.contains(node);
            require(criterion != null && progress.isDone() == done && criterion.isObtained() == done,
                    player.getName() + ": expected " + node.id + " done=" + done + ", got " + progress);
            // Vanilla's player progression JSON saves criterion times at second precision.
            if (done) criteria.addProperty(node.id + "/" + node.criterion, criterion.getObtained().getTime() / 1000L);
        }
        return criteria;
    }

    private static ItemStack filledJar(EntityPlayerMP player, ResourceLocation species) {
        ItemStack result = ItemStack.EMPTY;
        for (ItemStack stack : player.inventory.mainInventory) {
            if (!ItemBeeJar.isFilled(stack)) continue;
            require(result.isEmpty() && species.equals(ItemBeeJar.species(stack)) && ItemBeeJar.hasCapturedBee(stack)
                    && stack.getCount() == 1, "Wrong captured-jar inventory for " + player.getName());
            result = stack;
        }
        require(!result.isEmpty(), "Missing captured jar for " + player.getName());
        return result;
    }

    private static UUID occupantId(ItemStack jar) {
        NBTTagCompound bee = jar.getTagCompound().getCompoundTag("JarBee").getCompoundTag("EntityData");
        require(bee.hasUniqueId("UUID") && ItemBeeJar.species(jar).toString().equals(bee.getString("id")), "Wrong saved bee identity");
        return bee.getUniqueId("UUID");
    }

    private static void put(EntityPlayerMP player, int slot, ItemStack stack) {
        player.inventory.setInventorySlotContents(slot, stack);
        player.inventoryContainer.detectAndSendChanges();
    }

    private static void requireStack(EntityPlayerMP player, int slot, String id) {
        ItemStack value = player.inventory.getStackInSlot(slot);
        require(value.getCount() == 1 && new ResourceLocation(id).equals(value.getItem().getRegistryName()),
                "Wrong saved item slot " + slot + ": " + id);
    }

    private static ItemStack stack(String name) {
        ResourceLocation id = new ResourceLocation(name);
        Item item = ForgeRegistries.ITEMS.getValue(id);
        require(item != null && id.equals(item.getRegistryName()), "Missing registered item: " + id);
        return new ItemStack(item);
    }
}
