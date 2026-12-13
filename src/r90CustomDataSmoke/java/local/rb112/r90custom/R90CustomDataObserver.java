package local.rb112.r90custom;

import net.minecraft.command.CommandReload;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.inventory.ContainerMerchant;
import net.minecraft.inventory.InventoryMerchant;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.CommandEvent;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDropsEvent;
import net.minecraftforge.event.entity.player.PlayerContainerEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/** QA only. Watches actual server events; never drives the client, server, or merchant. */
@Mod(modid = R90CustomDataObserver.MOD_ID, name = "R90 Custom Data Observer (QA only)", version = "1",
        acceptedMinecraftVersions = "[1.12.2]",
        dependencies = "required-after:resourcefulbees;required-after:farmers_future_delight@[1.7.1]")
@Mod.EventBusSubscriber(modid = R90CustomDataObserver.MOD_ID)
public final class R90CustomDataObserver {
    static final String MOD_ID = "rb_r90_custom_data_observer";
    private static final Logger LOG = LogManager.getLogger(MOD_ID);
    private static final String RUN = System.getProperty("rb.r90.customData.run", "");
    private static final String FOLDER = System.getProperty("rb.r90.customData.world", "");
    private static final boolean ENABLED = RUN.matches("[0-9a-f]{32}") && FOLDER.matches("[A-Za-z0-9_-]{1,64}");
    private static final String PROFESSION = "resourcefulbees:beekeeper";
    private static final String FFD_OFFER = "farmers_future_delight:offer";
    private static final ResourceLocation BEE = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation POLLEN = new ResourceLocation("resourcefulbees", "pollen");
    private static Session session;

    private enum Role {
        BASE_KEEPER(false, true, false), BASE_WET(false, false, true),
        OPT_KEEPER(true, true, false), OPT_WET(true, false, true), OPT_DRY(true, false, false);

        final boolean opt, keeper, wet;
        final String key = name().toLowerCase(Locale.ROOT);
        final String label = "r90_" + RUN + "_" + key;

        Role(boolean opt, boolean keeper, boolean wet) {
            this.opt = opt;
            this.keeper = keeper;
            this.wet = wet;
        }
    }

    @SubscribeEvent
    public static void tick(TickEvent.WorldTickEvent event) {
        if (!ENABLED || event.phase != TickEvent.Phase.END || !(event.world instanceof WorldServer)) return;
        WorldServer world = (WorldServer) event.world;
        if (!(world.getMinecraftServer() instanceof IntegratedServer)) return;
        IntegratedServer server = (IntegratedServer) world.getMinecraftServer();
        if (!server.isCallingFromMinecraftThread() || world != server.getWorld(0)) return;
        List<EntityPlayerMP> players = server.getPlayerList().getPlayers();
        if (session == null) {
            if (server.getPublic() || !FOLDER.equals(server.getFolderName()) || players.size() != 1) return;
            EntityPlayerMP host = players.get(0);
            if (host.world != world || !host.getName().equals(server.getServerOwner())) return;
            session = new Session(world, host);
            session.log("ARM world=" + FOLDER + " host=" + host.getUniqueID());
        }
        Session s = active(world);
        if (s == null) return;
        if (server.getPublic() || players.size() != 1 || players.get(0) != s.host || s.host.world != world) {
            s.fail("integrated host/world scope changed");
            return;
        }
        s.observe();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void join(EntityJoinWorldEvent event) {
        Session s = active(event.getWorld());
        Entity entity = event.getEntity();
        if (s == null || !entity.hasCustomName()) return;
        for (Role role : Role.values()) {
            if (!role.label.equals(entity.getCustomNameTag())) continue;
            boolean type = role.keeper ? entity.getClass() == EntityVillager.class : BEE.equals(EntityList.getKey(entity));
            if (!type || role.opt != s.opt || s.subjects.containsKey(role)) {
                s.fail("unexpected/duplicate subject " + role.key);
                return;
            }
            NBTTagCompound data = save(entity);
            boolean fresh = role.keeper ? PROFESSION.equals(data.getString("ProfessionName"))
                    && data.getInteger("CareerLevel") == 0 && !data.hasKey("Offers") : beeData(data, role);
            if (!fresh || !data.getBoolean("NoAI") || data.getInteger("Age") != 0) {
                s.fail("subject not a fresh frozen adult with expected data: " + role.key);
                return;
            }
            s.subjects.put(role, entity);
            s.log("SUBJECT role=" + role.key + " uuid=" + entity.getUniqueID());
            return;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void interact(PlayerInteractEvent.EntityInteract event) {
        Session s = active(event.getWorld());
        if (s == null || event.getEntityPlayer() != s.host || event.getHand() != EnumHand.MAIN_HAND) return;
        Role role = s.opt ? Role.OPT_KEEPER : Role.BASE_KEEPER;
        Entity keeper = s.subjects.get(role);
        if (keeper != event.getTarget()) return;
        if (s.trade != null || s.done.contains(role)) {
            s.fail("repeat keeper interaction " + role.key);
            return;
        }
        s.trade = new Trade(role, (EntityVillager) keeper, event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void open(PlayerContainerEvent.Open event) {
        Session s = active(event.getEntityPlayer().world);
        if (s == null || event.getEntityPlayer() != s.host || s.trade == null
                || !(event.getContainer() instanceof ContainerMerchant)) return;
        Trade trade = s.trade;
        ContainerMerchant container = (ContainerMerchant) event.getContainer();
        // Read the actual native merchant, not getRecipes(), which may itself create the offers.
        try {
            if (trade.window != null || trade.keeper.getCustomer() != s.host
                    || ObfuscationReflectionHelper.getPrivateValue(ContainerMerchant.class, container, "field_75178_e") != trade.keeper) {
                s.fail("native merchant window did not match the clicked villager");
                return;
            }
        } catch (RuntimeException ex) {
            s.fail("unable to identify native merchant: " + ex.getClass().getSimpleName());
            return;
        }
        trade.window = container;
        trade.before = totals(s.host, container);
        // Forge posts Open before vanilla finishes sending the list; observe the ledger at END.
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void dying(LivingDeathEvent event) {
        Session s = active(event.getEntityLiving().world);
        if (s == null) return;
        Role role = s.beeRole(event.getEntityLiving());
        if (role == null) return;
        if (role.opt != s.opt || s.done.contains(role) || s.deaths.containsKey(role)
                || event.getEntityLiving().isChild() || event.getSource().getTrueSource() != s.host
                || !"player".equals(event.getSource().getDamageType())
                || !s.world.getGameRules().getBoolean("doMobLoot") || !beeData(save(event.getEntityLiving()), role)) {
            s.fail("uncontrolled bee death " + role.key);
            return;
        }
        s.deaths.put(role, new Death(event));
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void drops(LivingDropsEvent event) {
        Session s = active(event.getEntityLiving().world);
        if (s == null) return;
        Role role = s.beeRole(event.getEntityLiving());
        if (role == null) return;
        Death death = s.deaths.get(role);
        if (death == null || death.drops != null || event.getSource() != death.event.getSource()) {
            s.fail("unpaired drops " + role.key);
            return;
        }
        death.drops = event;
        for (EntityItem item : event.getDrops()) {
            int count = pollen(item);
            if (count == 0) continue;
            if (death.pollen.contains(item)) {
                s.fail("duplicate pollen entity " + role.key);
                return;
            }
            death.pollen.add(item);
            death.captured += count;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST, receiveCanceled = true)
    public static void reload(CommandEvent event) {
        Session s = active(event.getSender().getEntityWorld());
        if (s == null || event.getSender() != s.host || !(event.getCommand() instanceof CommandReload)
                || event.getParameters().length != 0) return;
        if (s.opt || s.reload != null || s.trade != null || s.host.openContainer != s.host.inventoryContainer
                || !s.done.contains(Role.BASE_KEEPER) || !s.done.contains(Role.BASE_WET)) {
            s.fail("reload was not after both baseline observations and a closed merchant window");
            return;
        }
        s.reload = event;
    }

    private static Session active(World world) {
        Session s = session;
        return s != null && !s.closed && s.world == world && s.world.getMinecraftServer().isCallingFromMinecraftThread() ? s : null;
    }

    private static NBTTagCompound save(Entity entity) { return entity.writeToNBT(new NBTTagCompound()); }

    private static boolean beeData(NBTTagCompound data, Role role) {
        return !data.hasKey("DeathLootTable") && data.hasKey("HasNectar", 1) && data.getBoolean("HasNectar") == role.wet;
    }

    private static int pollen(EntityItem entity) {
        ItemStack stack = entity.getItem();
        return !stack.isEmpty() && POLLEN.equals(stack.getItem().getRegistryName()) ? stack.getCount() : 0;
    }

    private static int[] totals(EntityPlayerMP host, ContainerMerchant window) {
        int[] result = new int[3]; // emerald, wheat, cookie
        for (ItemStack stack : host.inventory.mainInventory) count(result, stack);
        count(result, host.inventory.getItemStack());
        InventoryMerchant inputs = window.getMerchantInventory();
        count(result, inputs.getStackInSlot(0));
        count(result, inputs.getStackInSlot(1));
        return result;
    }

    private static void count(int[] result, ItemStack stack) {
        if (stack.isEmpty()) return;
        if (stack.getItem() == Items.EMERALD) result[0] += stack.getCount();
        if (stack.getItem() == Items.WHEAT) result[1] += stack.getCount();
        if (stack.getItem() == Items.COOKIE) result[2] += stack.getCount();
    }

    private static boolean stack(NBTTagCompound row, String field, String id, int min, int max) {
        NBTTagCompound data = row.getCompoundTag(field);
        int count = data.getByte("Count");
        return id.equals(data.getString("id")) && data.getShort("Damage") == 0 && count >= min && count <= max;
    }

    private static boolean offer(NBTTagCompound row, int max, int xp, int used) {
        NBTTagCompound data = row.getCompoundTag(FFD_OFFER);
        return row.hasKey("uses", 3) && row.getInteger("uses") == used && row.getInteger("maxUses") == max
                && data.hasKey("priceMultiplier", 5) && data.hasKey("demand", 3)
                && (used != 0 || data.getInteger("demand") == 0) && data.getInteger("experience") == xp;
    }

    private static float multiplier(NBTTagCompound row) { return row.getCompoundTag(FFD_OFFER).getFloat("priceMultiplier"); }

    private static boolean stock(NBTTagList rows) {
        if (rows.tagCount() != 2) return false;
        boolean wax = false, jar = false;
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            if (row.getCompoundTag("buyB").getByte("Count") != 0 || multiplier(row) != 0.05F) return false;
            boolean roseForWax = stack(row, "buy", "resourcefulbees:gold_rose_bush", 1, 2)
                    && stack(row, "sell", "resourcefulbees:wax", 1, 1) && offer(row, 12, 3, 0);
            boolean roseForJar = stack(row, "buy", "resourcefulbees:gold_rose_bush", 2, 4)
                    && stack(row, "sell", "resourcefulbees:bee_jar", 1, 1) && offer(row, 8, 3, 0);
            wax |= roseForWax;
            jar |= roseForJar;
        }
        return wax && jar;
    }

    private static boolean cookies(NBTTagCompound row, int used) {
        float p = multiplier(row);
        return (p == 0.25F || (p >= 0.5F && p <= 1.5F) || p == 4.0F) && offer(row, 6, 4, used)
                && stack(row, "buy", "minecraft:emerald", 3, 3)
                && stack(row, "buyB", "minecraft:wheat", 1, 1) && stack(row, "sell", "minecraft:cookie", 8, 8);
    }

    private static final class Session {
        final WorldServer world;
        final EntityPlayerMP host;
        final EnumMap<Role, Entity> subjects = new EnumMap<>(Role.class);
        final EnumSet<Role> done = EnumSet.noneOf(Role.class);
        final EnumMap<Role, Death> deaths = new EnumMap<>(Role.class);
        boolean opt, closed;
        Trade trade;
        CommandEvent reload;

        Session(WorldServer world, EntityPlayerMP host) { this.world = world; this.host = host; }

        Role beeRole(Entity entity) {
            for (Role role : Role.values()) if (!role.keeper && subjects.get(role) == entity) return role;
            return null;
        }

        void observe() {
            if (trade != null) observeTrade(trade);
            for (Role role : deaths.keySet()) if (!closed) observeDeath(role, deaths.get(role));
            deaths.clear();
            if (!closed && reload != null) {
                if (reload.isCanceled() || reload.getException() != null) { fail("production rejected /reload"); return; }
                reload = null;
                opt = true;
                log("RELOAD command=reload finalCanceled=false");
            }
            if (!closed && done.size() == Role.values().length) {
                log("COMPLETE baseline=stock,wet0 optIn=cookieTake,wet2to3,dry0");
                closed = true;
            }
        }

        private void observeTrade(Trade t) {
            if (t.interaction.isCanceled() || t.window == null || t.window != host.openContainer
                    || t.keeper.getCustomer() != host) { fail("missing matching native merchant window " + t.role.key); return; }
            NBTTagCompound saved = save(t.keeper);
            NBTTagList rows = saved.getCompoundTag("Offers").getTagList("Recipes", 10);
            String target = " role=" + t.role.key + " uuid=" + t.keeper.getUniqueID() + " window=" + t.window.windowId;
            if (!t.checked) {
                log("OFFER" + target + " level=" + saved.getInteger("CareerLevel") + " ledger=" + rows);
                if (!PROFESSION.equals(saved.getString("ProfessionName")) || saved.getInteger("CareerLevel") != 1) {
                    fail("expected fresh level-one beekeeper"); return;
                }
                if (t.role == Role.BASE_KEEPER) {
                    if (!stock(rows)) { fail("unexpected stock ledger"); return; }
                    done.add(t.role);
                    trade = null;
                    return;
                }
                if (rows.tagCount() != 1 || !cookies(rows.getCompoundTagAt(0), 0)) {
                    fail("unexpected opt-in ledger"); return;
                }
                t.price = multiplier(rows.getCompoundTagAt(0));
                t.checked = true;
                return;
            }
            NBTTagCompound row = rows.getCompoundTagAt(0);
            if (rows.tagCount() != 1 || multiplier(row) != t.price) { fail("opt-in offer changed in the window"); return; }
            if (row.getInteger("uses") == 0) return;
            int[] after = totals(host, t.window);
            int emerald = after[0] - t.before[0], wheat = after[1] - t.before[1], cookie = after[2] - t.before[2];
            log("TAKE" + target + " emeraldDelta=" + emerald + " wheatDelta=" + wheat + " cookieDelta=" + cookie + " row=" + row);
            if (!cookies(row, 1) || emerald != -3 || wheat != -1 || cookie != 8) {
                fail("did not observe exactly one native cookie take"); return;
            }
            done.add(t.role);
            trade = null;
        }

        private void observeDeath(Role role, Death d) {
            if (d.drops == null || d.event.isCanceled() || d.drops.isCanceled()) {
                fail("missing/blocked native death and drops pair " + role.key); return;
            }
            int inWorld = 0;
            // Inspect the final event list, not just the entries present during our callback.
            for (EntityItem item : d.drops.getDrops()) {
                if (!item.isDead && world.getEntityFromUuid(item.getUniqueID()) == item) inWorld += pollen(item);
            }
            log("DEATH role=" + role.key + " uuid=" + d.event.getEntityLiving().getUniqueID() + " source="
                    + d.event.getSource().getDamageType() + " nectar=" + role.wet
                    + " mobLoot=true nativeTable=false deathCanceled=false dropsCanceled=false"
                    + " captured=" + d.captured + " inWorld=" + inWorld);
            boolean expected = role == Role.OPT_WET ? d.captured >= 2 && d.captured <= 3 : d.captured == 0;
            if (!expected || inWorld != d.captured) { fail("unexpected pollen from " + role.key); return; }
            done.add(role);
        }

        void log(String row) { LOG.info("[R90_CUSTOM_DATA] run={} tick={} {}", RUN, world.getTotalWorldTime(), row); }
        void fail(String reason) { log("INVALID " + reason); closed = true; }
    }

    private static final class Trade {
        final Role role;
        final EntityVillager keeper;
        final PlayerInteractEvent.EntityInteract interaction;
        ContainerMerchant window;
        int[] before;
        boolean checked;
        float price;

        Trade(Role role, EntityVillager keeper, PlayerInteractEvent.EntityInteract interaction) {
            this.role = role;
            this.keeper = keeper;
            this.interaction = interaction;
        }
    }

    private static final class Death {
        final LivingDeathEvent event;
        final List<EntityItem> pollen = new ArrayList<>();
        LivingDropsEvent drops;
        int captured;

        Death(LivingDeathEvent event) { this.event = event; }
    }
}
