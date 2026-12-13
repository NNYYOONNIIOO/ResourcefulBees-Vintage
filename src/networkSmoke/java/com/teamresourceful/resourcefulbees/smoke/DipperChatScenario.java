package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.item.ItemHoneyDipper;
import com.teamresourceful.resourcefulbees.registry.HoneyPotContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.ChatType;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.event.HoverEvent;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.fml.common.FMLLog;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.RemoteTraitSmokeMod.require;
import static com.teamresourceful.resourcefulbees.smoke.RemoteTraitSmokeMod.write;

/** Seeds reach/name controls on the server; all six Dipper actions originate on the TCP guest. */
final class DipperChatScenario {
    static final String ID = "dipper-chat";
    static final String HOST_TRACE = "host-dipper-state.tsv", GUEST_TRACE = "guest-dipper-chat.tsv";
    private static final String PREFIX = "items.resourcefulbees.honey_dipper.";
    private static final ResourceLocation COAL = PortContent.COAL_BEE, FFD = new ResourceLocation("farmers_future_delight", "bee");
    private static final String COAL_ZH = "\u7164\u70ad\u871c\u8702", FFD_ZH = "\u871c\u8702";
    private static final BlockPos PAD = new BlockPos(8, 64, 8);
    private static final Sample[] SAMPLES = Sample.values();
    private static final int STEPS = 2 * SAMPLES.length;

    private enum Sample {
        COAL_DEFAULT("coal_default", COAL, "Coal Bee", COAL_ZH, false, PAD.west(2), PAD.south(2), "hive_set"),
        FFD_DEFAULT("ffd_default", FFD, "Bee", FFD_ZH, false, PAD.north(2), PAD.west().south(), "flower_set"),
        COAL_CUSTOM("coal_custom", COAL, "Coal Bee", "Coal Bee", true, PAD.east(2), PAD.east().south(), "flower_set");

        final String id, en, zh, assignment;
        final ResourceLocation species;
        final boolean custom;
        final BlockPos spawn, target;
        final UUID uuid = new UUID(0xd1c2L, ordinal() + 1L);

        Sample(String id, ResourceLocation species, String en, String zh, boolean custom,
               BlockPos spawn, BlockPos target, String assignment) {
            this.id = id;
            this.species = species;
            this.en = en;
            this.zh = zh;
            this.custom = custom;
            this.spawn = spawn;
            this.target = target;
            this.assignment = assignment;
        }

        String key() { return "entity." + species.toString().replace(':', '.') + ".name"; }
        String coords() { return coordinates(target); }
        Block targetBlock() {
            if (this == COAL_DEFAULT) return PortContent.nest(NestMaterial.OAK, HiveTier.ONE);
            return this == FFD_DEFAULT ? Blocks.RED_FLOWER : Blocks.COAL_BLOCK;
        }
    }

    private final Path shared;
    // The world tick uses only server fields; client tick and decoded chat use only client fields.
    private final EntityBee[] serverBees = new EntityBee[SAMPLES.length];
    private boolean serverReady, serverChecked;
    private int sent, received;
    private boolean guestChecked;
    private final StringBuilder transcript = new StringBuilder("case\taction\ttype\tkey\tname_kind\tname_arg\tuuid\ttext\n");

    DipperChatScenario(Path shared) { this.shared = shared; }

    void checkLocale(Minecraft client, boolean host) throws IOException {
        String locale = host ? "en_us" : "zh_cn";
        require(locale.equals(client.gameSettings.language)
                && locale.equals(client.getLanguageManager().getCurrentLanguage().getLanguageCode()), "Not using stock language " + locale);
        for (Sample sample : SAMPLES) {
            if (!sample.custom) require((host ? sample.en : sample.zh).equals(I18n.format(sample.key())),
                    locale + " missing installed entity translation " + sample.key());
        }
    }

    boolean tickServer(WorldServer world, EntityPlayerMP guest) throws IOException {
        require(world.getMinecraftServer() instanceof IntegratedServer, "Chat witness must use an integrated host");
        if (serverChecked) return guest == null; // Let the client receive/chat and quit first.
        if (guest == null) {
            require(!serverReady, "Guest left before chat/state checks finished");
            return false;
        }
        require(isLoopbackTcp(guest.connection.netManager.isLocalChannel(), guest.connection.netManager.getRemoteAddress()),
                "Guest isn't on the server's IPv4 loopback TCP channel");
        if (!serverReady) {
            seed(world, guest);
            serverReady = true;
            return false;
        }
        // Use only completion, never guest text, as the cue to inspect authoritative post-click state.
        if (Files.isRegularFile(shared.resolve(GUEST_TRACE))) {
            require(guest.getHeldItemMainhand().getItem() == HoneyPotContent.DIPPER
                    && ItemHoneyDipper.selectedId(guest.getHeldItemMainhand()) == null, "Server Dipper did not clear the final selection");
            StringBuilder state = new StringBuilder("case\tlocale\tspecies\tname_kind\tname\tuuid\tassignment\tposition\n");
            for (Sample sample : SAMPLES) {
                EntityBee bee = serverBees[sample.ordinal()];
                ResourceLocation species = EntityList.getKey(bee);
                String name = bee.getName();
                require(bee.isEntityAlive() && sample.species.equals(species) && sample.uuid.equals(bee.getUniqueID())
                        && sample.custom == bee.hasCustomName() && sample.en.equals(name), "Host English name or entity changed: " + sample.id);
                BlockPos pos = sample == Sample.COAL_DEFAULT ? bee.getHivePos() : bee.getFlowerPos();
                require(sample.target.equals(pos), "Server never applied " + sample.assignment + " for " + sample.id);
                state.append(String.join("\t", sample.id, "en_us", species.toString(), bee.hasCustomName() ? "custom" : "default",
                        name, bee.getUniqueID().toString(), sample.assignment, coordinates(pos))).append('\n');
            }
            write(shared.resolve(HOST_TRACE), state.toString());
            serverChecked = true;
        }
        return false;
    }

    private void seed(WorldServer world, EntityPlayerMP guest) throws IOException {
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
            world.setBlockState(PAD.add(x, -1, z), Blocks.GRASS.getDefaultState());
        }
        for (Sample sample : SAMPLES) {
            require(world.setBlockState(sample.target, sample.targetBlock().getDefaultState()), "Could not place target for " + sample.id);
            Entity entity = EntityList.createEntityByIDFromName(sample.species, world);
            require(sample == Sample.FFD_DEFAULT ? entity != null && entity.getClass() == EntityBee.class
                    : entity instanceof EntityResourcefulBee, "Missing registered bee " + sample.species);
            EntityBee bee = (EntityBee) entity;
            bee.setUniqueId(sample.uuid);
            bee.setNoAI(true);
            bee.setNoGravity(true);
            if (sample.custom) bee.setCustomNameTag(sample.en); // Exactly the English default, but literal.
            bee.setPosition(sample.spawn.getX() + 0.5, sample.spawn.getY(), sample.spawn.getZ() + 0.5);
            require(bee.getHivePos() == null && bee.getFlowerPos() == null && world.spawnEntity(bee), "Bee already assigned or spawn failed: " + sample.id);
            serverBees[sample.ordinal()] = bee;
        }
        guest.connection.setPlayerLocation(PAD.getX() + 0.5, PAD.getY(), PAD.getZ() + 0.5, 0, 0);
        guest.inventory.currentItem = 0;
        guest.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(HoneyPotContent.DIPPER));
        guest.inventoryContainer.detectAndSendChanges();
    }

    boolean tickGuest(Minecraft client) throws IOException {
        require(isLoopbackTcp(client.getConnection().getNetworkManager().isLocalChannel(),
                client.getConnection().getNetworkManager().getRemoteAddress()), "Guest is not connected to IPv4 loopback TCP");
        if (client.player.getDistanceSq(PAD.getX() + 0.5, PAD.getY(), PAD.getZ() + 0.5) > 0.25
                || client.player.getHeldItemMainhand().getItem() != HoneyPotContent.DIPPER) return false;
        UUID selected = ItemHoneyDipper.selectedId(client.player.getHeldItemMainhand());
        if (received == STEPS) {
            if (!guestChecked && selected == null) {
                write(shared.resolve(GUEST_TRACE), transcript.toString());
                guestChecked = true;
            }
            return guestChecked && Files.isRegularFile(shared.resolve(HOST_TRACE));
        }
        if (sent != received) return false; // No second input before the first received chat is checked.
        Sample sample = SAMPLES[sent / 2];
        if (sent % 2 == 0) {
            if (selected != null) return false; // Wait for the normal server slot sync after assigning.
            Entity target = client.world.loadedEntityList.stream().filter(entity -> sample.uuid.equals(entity.getUniqueID()))
                    .findFirst().orElse(null);
            if (target == null) return false;
            require(sample.species.equals(EntityList.getKey(target)), "Wrong tracked bee for " + sample.id);
            sent++;
            client.playerController.interactWithEntity(client.player, target, EnumHand.MAIN_HAND);
        } else {
            if (!sample.uuid.equals(selected) || client.world.getBlockState(sample.target).getBlock() != sample.targetBlock()) return false;
            sent++;
            client.playerController.processRightClickBlock(client.player, client.world, sample.target, EnumFacing.UP,
                    new Vec3d(sample.target).addVector(0.5, 1, 0.5), EnumHand.MAIN_HAND);
        }
        // A prediction return value does not prove server acceptance.
        FMLLog.log.info("[dipper chat] guest sent step {}/{} ({})", sent, STEPS, sample.id);
        return false;
    }

    void chat(Minecraft client, ClientChatReceivedEvent event) throws IOException {
        ITextComponent message = event.getMessage();
        if (!(message instanceof TextComponentTranslation)) return;
        TextComponentTranslation translation = (TextComponentTranslation) message;
        if (!translation.getKey().startsWith(PREFIX)) return;
        require(received < sent && received < STEPS, "Unexpected extra Dipper message " + translation.getKey());
        checkLocale(client, false);
        Sample sample = SAMPLES[received / 2];
        boolean selection = received % 2 == 0;
        String action = selection ? "bee_set" : sample.assignment;
        Object[] args = translation.getFormatArgs();
        require(event.getType() == ChatType.SYSTEM && (PREFIX + action).equals(translation.getKey())
                && args.length == (selection ? 1 : 2) && args[0] instanceof ITextComponent
                && (selection || sample.coords().equals(args[1])), "Wrong decoded Dipper message for " + sample.id + "/" + action);
        ITextComponent name = (ITextComponent) args[0];
        String nameArg = name instanceof TextComponentTranslation ? ((TextComponentTranslation) name).getKey()
                : name instanceof TextComponentString ? ((TextComponentString) name).getText() : null;
        require(sample.custom ? name instanceof TextComponentString && sample.en.equals(nameArg)
                : name instanceof TextComponentTranslation && sample.key().equals(nameArg), "Wrong nested/literal name for " + sample.id + ": " + nameArg);
        String uuid = name.getStyle().getInsertion();
        HoverEvent hover = name.getStyle().getHoverEvent();
        require(Objects.equals(sample.uuid.toString(), uuid) && hover != null && hover.getAction() == HoverEvent.Action.SHOW_ENTITY,
                "Lost entity chat style for " + sample.id);
        String expected = selection ? "\u5df2\u9009\u4e2d[" + sample.zh + "]\uff01"
                : "\u5df2\u5c06[" + sample.zh + "]" + (sample == Sample.COAL_DEFAULT ? "\u7684\u8702\u5de2" : "\u7684\u6388\u7c89")
                  + "\u4f4d\u7f6e\u8bbe\u4e3a " + sample.coords() + "\u3002";
        String text = message.getUnformattedText();
        require(expected.equals(text), "Wrong visible zh_cn text for " + sample.id + "/" + action + ": " + text);
        transcript.append(String.join("\t", sample.id, action, event.getType().name(), translation.getKey(),
                sample.custom ? "literal" : "translation", nameArg, uuid, text)).append('\n');
        received++;
        // Do not replace/cancel the event: the normal GuiNewChat [CHAT] log is checked independently.
    }

    String progress() { return " (guest sent=" + sent + ", received=" + received + ")"; }

    private static boolean isLoopbackTcp(boolean local, SocketAddress address) {
        if (local || !(address instanceof InetSocketAddress)) return false;
        InetSocketAddress endpoint = (InetSocketAddress) address;
        return endpoint.getAddress() != null && "127.0.0.1".equals(endpoint.getAddress().getHostAddress());
    }

    private static String coordinates(BlockPos pos) { return pos.getX() + ", " + pos.getY() + ", " + pos.getZ(); }
}
