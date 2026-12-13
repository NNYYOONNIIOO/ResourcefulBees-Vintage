package local.rb112.r72;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.beepedia.BeeDiscovery;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaContent;
import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.Container;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

/** Server-half witness. The fixture is a registered, unspawned bee; no slot or position changes. */
public final class R72BeepediaLane {
    static final ResourceLocation BEE = new ResourceLocation("resourcefulbees:wither_bee");
    private static final String DISCOVERY = "resourcefulbees:bee_discovery";
    private static final int NATIVE_END = 400, MAX_PLAYER_SAVE = 32 * 1024;

    private final WorldServer world;
    private final EntityPlayerMP player;
    private final JsonObject row = new JsonObject();
    private final ItemStack book;
    private final EntityLivingBase bee;
    private final long firstSeen, startWorldTime;
    private boolean done;

    public R72BeepediaLane(WorldServer world, EntityPlayerMP player, BlockPos origin) {
        this.world = world;
        this.player = player;
        // The runner constructs us at +0 but first calls tick at +1. Discover at +0
        // so the repeat really occurs 400 native world ticks later, before evidence is collected.
        startWorldTime = world.getTotalWorldTime();
        Item item = ForgeRegistries.ITEMS.getValue(BeepediaContent.SURVIVAL);
        Entity entity = EntityList.createEntityByIDFromName(BEE, world);
        require(item != null && entity instanceof EntityLivingBase && BEE.equals(EntityList.getKey(entity)),
                "R72 Beepedia requires the registered survival book and Wither Bee");
        book = new ItemStack(item);
        bee = (EntityLivingBase) entity;
        row.addProperty("book", item.getRegistryName().toString());
        row.addProperty("bee", BEE.toString());
        row.addProperty("player_uuid", player.getUniqueID().toString());
        row.addProperty("native_start_tick", startWorldTime);
        boolean known = BeepediaDiscovery.get(player).when(BEE).isPresent();
        require(!known, "R72 Beepedia requires a fresh Wither Bee discovery for this player");
        row.addProperty("known_before", known);
        row.addProperty("first_interaction_handled", interact());
        firstSeen = BeepediaDiscovery.get(player).when(BEE).orElseThrow(
                () -> new IllegalStateException("Survival book did not discover the Wither Bee"));
        row.addProperty("first_seen", firstSeen);
    }

    public void tick(int elapsed) throws IOException {
        if (done || elapsed < NATIVE_END) return;
        long end = world.getTotalWorldTime();
        require(elapsed == NATIVE_END && end - startWorldTime == NATIVE_END,
                "R72 Beepedia repeat ran outside the native tick window");
        row.addProperty("repeat_interaction_handled", interact());
        row.addProperty("after_repeat", BeepediaDiscovery.get(player).when(BEE).orElse(0L));
        row.addProperty("book_has_nbt", book.hasTagCompound());

        // Retain the native save bytes in the trace. A successful runner discards the private profile.
        ISaveHandler save = world.getSaveHandler();
        save.getPlayerNBTManager().writePlayerData(player);
        Path file = save.getWorldDirectory().toPath().resolve("playerdata").resolve(player.getUniqueID() + ".dat");
        long size = Files.size(file);
        require(size > 0 && size <= MAX_PLAYER_SAVE, "Unexpected R72 Beepedia player save size: " + size);
        byte[] compressed = Files.readAllBytes(file);
        NBTTagCompound saved = CompressedStreamTools.readCompressed(new ByteArrayInputStream(compressed));
        NBTTagCompound persisted = saved.getCompoundTag("ForgeData").getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG);
        NBTTagCompound discoveries = persisted.getCompoundTag(DISCOVERY);
        row.addProperty("persisted_long", discoveries.hasKey(BEE.toString(), NBT.TAG_LONG));
        row.addProperty("persisted_seen", BeeDiscovery.read(discoveries).when(BEE).orElse(0L));
        row.addProperty("player_nbt_gzip_base64", Base64.getEncoder().encodeToString(compressed));
        row.addProperty("native_end_tick", end);
        row.addProperty("position_unchanged", true);
        row.addProperty("dimension_unchanged", true);
        row.addProperty("container_unchanged", true);
        done = true;
    }

    public JsonObject evidence() {
        require(done, "R72 Beepedia evidence requires +400 native ticks");
        return row;
    }

    private boolean interact() {
        require(!world.isRemote && world.isCallingFromMinecraftThread() && player.world == world,
                "Expected the shared R72 Beepedia server context");
        double x = player.posX, y = player.posY, z = player.posZ;
        int dimension = player.dimension;
        Container container = player.openContainer;
        int window = container == null ? -1 : container.windowId;
        boolean handled = book.getItem().itemInteractionForEntity(book, player, bee, EnumHand.MAIN_HAND);
        require(player.posX == x && player.posY == y && player.posZ == z, "Beepedia interaction moved the player");
        require(player.world == world && player.dimension == dimension, "Beepedia interaction changed dimension");
        require(player.openContainer == container && (container == null || container.windowId == window),
                "Beepedia interaction changed the open container");
        return handled;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
