package local.rb112.jarTooltip;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.item.ItemBeeJar;
import com.teamresourceful.resourcefulbees.registry.BeeContainers;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.IItemPropertyGetter;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import static local.rb112.jarTooltip.BeeJarTooltipProbe.require;

/** The seed task only supplies untagged jars and real, stationary entities. The native interaction does the capture. */
final class BeeJarCaptureZhCn {
    static final int EMPTY_SLOT = 8, COAL_TINT = 0x303030, NATIVE_TINT = 0xedc343;
    private static final float HEALTH = 6.0F;
    private static final ResourceLocation FILLED = new ResourceLocation("filled");

    enum Sample {
        COAL("coal", "resourcefulbees:coal_bee", "煤炭蜜蜂", 1, COAL_TINT, false, 2, 0),
        RAINBOW("rainbow", "resourcefulbees:rgbee_bee", "RGBee", 2, -1, false, 0, 2),
        NATIVE("native", "farmers_future_delight:bee", "蜜蜂", 3, NATIVE_TINT, false, -2, 0),
        NAMED("named", "resourcefulbees:coal_bee", "Coal Bee", 0, COAL_TINT, true, 0, -2);

        final String lane, label;
        final ResourceLocation species;
        final UUID uuid;
        final int output, tint, x, z;
        final boolean named;

        Sample(String lane, String species, String label, int output, int tint, boolean named, int x, int z) {
            this.lane = lane;
            this.species = new ResourceLocation(species);
            this.label = label;
            this.output = output;
            this.tint = tint;
            this.named = named;
            this.x = x;
            this.z = z;
            this.uuid = UUID.nameUUIDFromBytes(("rb112-jar-capture-" + lane).getBytes(StandardCharsets.UTF_8));
        }

        int startingCount() { return SAMPLES.length - ordinal(); }
    }

    private static final Sample[] SAMPLES = Sample.values();
    private final Attempt[] attempts = new Attempt[SAMPLES.length]; // Accessed on the logical server thread only.
    private UUID serverPlayer;
    private final JsonArray receipts = new JsonArray();
    private final ItemStack[] jars = new ItemStack[EMPTY_SLOT + 1];
    private FutureTask<int[]> seed;
    private FutureTask<ServerCapture> confirm;
    private ServerCapture capture;
    private int next;
    private long sentAt;

    String stage() { return next < SAMPLES.length ? "capture " + SAMPLES[next].lane : "capture complete"; }
    JsonArray receipts() { return receipts; }
    ItemStack[] jars() { return jars; }

    boolean prepare(Minecraft mc, MinecraftServer server) throws Exception {
        require(mc.getConnection() != null && mc.getConnection().getNetworkManager().isLocalChannel()
                && !mc.player.isCreative() && !mc.player.isSpectator(), "expected a stock integrated survival connection");
        if (seed == null) {
            UUID player = mc.player.getUniqueID();
            seed = onServer(server, () -> seed(server, player));
            return false;
        }
        if (!seed.isDone()) return false;
        Sample sample = SAMPLES[next];
        int id = seed.get()[next];
        Entity tracked = mc.world.getEntityByID(id);
        ItemStack held = mc.player.getHeldItemMainhand();
        if (sentAt == 0L) {
            if (tracked == null || !emptyJar(held, sample.startingCount())) return false;
            require(sample.uuid.equals(tracked.getUniqueID()) && sample.species.equals(EntityList.getKey(tracked))
                    && tracked.isEntityAlive() && mc.player.inventory.currentItem == 0
                    && mc.player.getDistanceSq(tracked) < 9, "wrong tracked target or hand for " + sample.lane);
            sentAt = System.nanoTime();
            require(mc.playerController.interactWithEntity(mc.player, tracked, EnumHand.MAIN_HAND) == EnumActionResult.SUCCESS,
                    "client interaction did not accept " + sample.lane);
            return false;
        }
        ItemStack synced = mc.player.inventory.getStackInSlot(sample.output);
        require(System.nanoTime() - sentAt < TimeUnit.SECONDS.toNanos(20), "waiting for " + sample.lane
                + " capture: server=" + (capture == null ? "no verified interaction" : capture.jar.serializeNBT())
                + ", client=" + synced.serializeNBT() + ", tracked=" + tracked);
        if (capture == null) {
            if (confirm == null) {
                confirm = onServer(server, () -> confirm(server, sample, id));
                return false;
            }
            if (!confirm.isDone()) return false;
            capture = confirm.get();
            confirm = null;
            if (capture == null) return false;
        }
        if (tracked != null || !ItemStack.areItemStacksEqual(capture.jar, synced)
                || !ItemStack.areItemStacksEqual(capture.held, held)) return false;
        jars[sample.output] = synced.copy();
        float model = model(mc, synced);
        require(model == 1F, "captured jar did not select the filled model: " + sample.lane);
        JsonObject row = capture.row;
        row.addProperty("client_stack", synced.serializeNBT().toString());
        row.addProperty("client_removed", true);
        row.addProperty("same_stack", true);
        row.addProperty("filled_model", model);
        receipts.add(row);
        ++next;
        sentAt = 0L;
        capture = null;
        if (next < SAMPLES.length) return false;
        ItemStack empty = mc.player.inventory.getStackInSlot(EMPTY_SLOT);
        require(emptyJar(empty, 1) && model(mc, empty) == 0F, "untouched empty jar lost its empty state/model");
        jars[EMPTY_SLOT] = empty.copy();
        return true;
    }

    void beforeInteraction(PlayerInteractEvent.EntityInteract event) {
        if (event.getWorld().isRemote || event.getHand() != EnumHand.MAIN_HAND
                || !event.getEntityPlayer().getUniqueID().equals(serverPlayer)) return;
        Entity target = event.getTarget();
        for (Sample sample : SAMPLES) {
            if (sample.uuid.equals(target.getUniqueID())) {
                attempts[sample.ordinal()] = new Attempt(event.getItemStack().copy(), target.getEntityId(),
                        event.getWorld().getTotalWorldTime(), ((EntityLivingBase) target).getHealth(),
                        target.isEntityAlive() && !event.isCanceled());
                return;
            }
        }
    }

    private int[] seed(MinecraftServer server, UUID id) {
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(id);
        require(player != null && player.interactionManager.getGameType() == GameType.SURVIVAL, "missing server survival player");
        serverPlayer = id;
        WorldServer world = player.getServerWorld();
        BlockPos spawn = player.getPosition();
        BlockPos room = new BlockPos(spawn.getX(), 80, spawn.getZ());
        for (int x = -3; x <= 3; ++x) for (int z = -3; z <= 3; ++z) {
            world.setBlockState(room.add(x, -1, z), Blocks.GRASS.getDefaultState());
        }
        player.connection.setPlayerLocation(room.getX() + 0.5, room.getY(), room.getZ() + 0.5, 0, 0);
        int[] ids = new int[SAMPLES.length];
        for (Sample sample : SAMPLES) {
            Entity entity = EntityList.createEntityByIDFromName(sample.species, world);
            require(sample == Sample.NATIVE ? entity != null && entity.getClass() == EntityBee.class
                    : entity instanceof EntityResourcefulBee, "missing registered bee " + sample.species);
            EntityLiving bee = (EntityLiving) entity;
            bee.setUniqueId(sample.uuid);
            bee.setNoAI(true);
            bee.setNoGravity(true);
            bee.setHealth(HEALTH);
            if (sample.named) bee.setCustomNameTag(sample.label);
            bee.setPosition(room.getX() + 0.5 + sample.x, room.getY() + 0.25, room.getZ() + 0.5 + sample.z);
            require(world.spawnEntity(bee), "could not spawn " + sample.species);
            ids[sample.ordinal()] = bee.getEntityId();
        }
        player.inventory.currentItem = 0;
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(BeeContainers.jar(), SAMPLES.length));
        player.inventory.setInventorySlotContents(EMPTY_SLOT, new ItemStack(BeeContainers.jar()));
        player.inventoryContainer.detectAndSendChanges();
        return ids;
    }

    private ServerCapture confirm(MinecraftServer server, Sample sample, int id) {
        // The scheduled task runs only after the server thread has returned from the player's interaction.
        Attempt attempt = attempts[sample.ordinal()];
        if (attempt == null) return null;
        EntityPlayerMP player = server.getPlayerList().getPlayerByUUID(serverPlayer);
        require(player != null && player.interactionManager.getGameType() == GameType.SURVIVAL,
                "server player left survival during " + sample.lane);
        Entity tracked = player.getServerWorld().getEntityByID(id);
        ItemStack jar = player.inventory.getStackInSlot(sample.output).copy(), held = player.getHeldItemMainhand().copy();
        require(attempt.id == id && attempt.allowed && attempt.health == HEALTH && emptyJar(attempt.hand, sample.startingCount())
                && (tracked == null || !tracked.isEntityAlive()), "server did not consume fixture entity in " + sample.lane);
        require(jar.getCount() == 1 && ItemBeeJar.isFilled(jar) && ItemBeeJar.hasCapturedBee(jar) && sample.species.equals(ItemBeeJar.species(jar)),
                "server did not produce captured " + sample.lane + " in slot " + sample.output + ": " + jar.serializeNBT());
        int remaining = sample.startingCount() - 1;
        require(remaining > 0 ? emptyJar(held, remaining) : ItemStack.areItemStacksEqual(jar, held), "wrong held jar after " + sample.lane);
        require(emptyJar(player.inventory.getStackInSlot(EMPTY_SLOT), 1), "server changed the untouched empty jar");
        NBTTagCompound occupant = jar.getSubCompound("JarBee"), data = occupant.getCompoundTag("EntityData");
        require(data.getString("id").equals(sample.species.toString()) && data.hasUniqueId("UUID")
                && data.getUniqueId("UUID").equals(sample.uuid) && data.getFloat("Health") == attempt.health
                && data.getBoolean("NoAI") && !data.hasKey("Pos") && !data.hasKey("Motion") && !data.hasKey("NoGravity")
                && data.getString("CustomName").equals(sample.named ? sample.label : ""), "wrong preserved entity state: " + data);
        require(occupant.hasKey("InsertionTime", Constants.NBT.TAG_LONG) && attempt.time > 0 && occupant.getLong("InsertionTime") == attempt.time,
                "wrong capture time: " + occupant);
        boolean rainbow = sample == Sample.RAINBOW;
        require(rainbow ? occupant.getBoolean("Rainbow") && !occupant.hasKey("Color")
                : !occupant.hasKey("Rainbow") && occupant.hasKey("Color", Constants.NBT.TAG_INT) && occupant.getInteger("Color") == sample.tint,
                "wrong captured tint: " + occupant);
        String component = occupant.getString("DisplayName");
        ITextComponent name = ITextComponent.Serializer.jsonToComponent(component);
        require(sample.named ? name instanceof TextComponentString && ((TextComponentString) name).getText().equals(sample.label)
                : name instanceof TextComponentTranslation && ((TextComponentTranslation) name).getKey()
                        .equals("entity." + sample.species.toString().replace(':', '.') + ".name"), "wrong captured component: " + component);
        JsonObject row = new JsonObject();
        row.addProperty("case", sample.lane);
        row.addProperty("entity_type", data.getString("id"));
        row.addProperty("uuid", data.getUniqueId("UUID").toString());
        row.addProperty("game_type", player.interactionManager.getGameType().getName());
        row.addProperty("output_slot", sample.output);
        row.addProperty("empty_before", attempt.hand.getCount());
        row.addProperty("empty_after", remaining == 0 ? 0 : held.getCount());
        row.addProperty("held_stack", held.serializeNBT().toString());
        row.addProperty("insertion_time", occupant.getLong("InsertionTime"));
        row.addProperty("interaction_time", attempt.time);
        row.addProperty("component", component);
        row.addProperty("tint", rainbow ? -1 : occupant.getInteger("Color"));
        row.addProperty("health", data.getFloat("Health"));
        row.addProperty("no_ai", data.getBoolean("NoAI"));
        row.addProperty("server_consumed", true);
        row.addProperty("server_stack", jar.serializeNBT().toString());
        return new ServerCapture(jar, held, row);
    }

    private static boolean emptyJar(ItemStack stack, int count) {
        return !stack.isEmpty() && stack.getItem() == BeeContainers.jar() && stack.getCount() == count && !stack.hasTagCompound();
    }

    static float model(Minecraft mc, ItemStack stack) {
        IItemPropertyGetter variant = stack.getItem().getPropertyGetter(FILLED);
        require(variant != null, "missing jar filled predicate");
        return variant.apply(stack, mc.world, mc.player);
    }

    private static <T> FutureTask<T> onServer(MinecraftServer server, Callable<T> action) {
        FutureTask<T> task = new FutureTask<>(action);
        server.addScheduledTask(task);
        return task;
    }

    private static final class Attempt {
        final ItemStack hand;
        final int id;
        final long time;
        final float health;
        final boolean allowed;

        Attempt(ItemStack hand, int id, long time, float health, boolean allowed) {
            this.hand = hand;
            this.id = id;
            this.time = time;
            this.health = health;
            this.allowed = allowed;
        }
    }

    private static final class ServerCapture {
        final ItemStack jar, held;
        final JsonObject row;

        ServerCapture(ItemStack jar, ItemStack held, JsonObject row) {
            this.jar = jar;
            this.held = held;
            this.row = row;
        }
    }
}
