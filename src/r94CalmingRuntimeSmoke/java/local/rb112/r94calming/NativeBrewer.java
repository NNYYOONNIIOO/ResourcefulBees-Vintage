package local.rb112.r94calming;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.inventory.ContainerBrewingStand;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.potion.PotionType;
import net.minecraft.potion.PotionUtils;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBrewingStand;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.event.brewing.PotionBrewEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static local.rb112.r94calming.R94CalmingRuntime.require;

/** Owns one actual tile, on the integrated server thread. It seeds inputs, never sets the timer or brews. */
final class NativeBrewer {
    static final String HONEY = "farmers_future_delight:honey_bottle";
    static final String AWKWARD = "minecraft:awkward", CALM = "resourcefulbees:calming", LONG = "resourcefulbees:long_calming";
    static final ItemStack EMPTY = ItemStack.EMPTY;
    private static final int NEGATIVE_TICKS = 24;

    final IntegratedServer server;
    final WorldServer world;
    final BlockPos pos;
    final int window;
    final Item honey;
    final Trial[] trials;
    private final EntityPlayerMP player;
    private final TileEntityBrewingStand tile;
    private final ContainerBrewingStand container;
    private final AxisAlignedBB dropArea;
    private int next, ticks, previousTimer, maxTimer, posts;
    private Trial active;
    private JsonObject seeded, post;
    private ItemStack brewedSplash;
    volatile Outcome outcome;
    volatile RuntimeException failure;

    NativeBrewer(IntegratedServer server, UUID owner, Path save) throws IOException {
        this.server = server;
        world = server.getWorld(0);
        player = server.getPlayerList().getPlayerByUUID(owner);
        sameHost();
        require(player.openContainer == player.inventoryContainer && player.inventory.isEmpty()
                        && player.inventory.getItemStack().isEmpty()
                        && save.equals(world.getSaveHandler().getWorldDirectory().toPath().toRealPath()),
                "expected the designated disposable save and an empty player inventory/cursor");
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        honey = ForgeRegistries.ITEMS.getValue(new ResourceLocation(HONEY));
        require(honey != null && HONEY.equals(String.valueOf(honey.getRegistryName())), "missing real FFD honey item");
        trials = plan(honey);

        BlockPos site = null;
        for (EnumFacing direction : EnumFacing.HORIZONTALS) {
            BlockPos candidate = player.getPosition().offset(direction, 3);
            if (world.isBlockLoaded(candidate) && world.isAirBlock(candidate) && world.isAirBlock(candidate.up())
                    && world.getBlockState(candidate.down()).getMaterial().isSolid()) {
                site = candidate;
                break;
            }
        }
        require(site != null, "no unobstructed fixture site on the flat world");
        pos = site;
        dropArea = new AxisAlignedBB(pos).grow(2.5);
        require(drops().isEmpty(), "fixture area has pre-existing drops");
        IBlockState block = Blocks.BREWING_STAND.getDefaultState();
        require(world.setBlockState(pos, block, 3), "could not place the brewing stand");
        TileEntity placed = world.getTileEntity(pos);
        require(placed != null && placed.getClass() == TileEntityBrewingStand.class, "not a vanilla brewing tile");
        tile = (TileEntityBrewingStand) placed;
        // The real activation sends the vanilla open-window packet. The client constructs its own GUI.
        require(Blocks.BREWING_STAND.onBlockActivated(world, pos, block, player, EnumHand.MAIN_HAND,
                EnumFacing.UP, 0.5F, 0.5F, 0.5F), "vanilla stand did not open");
        require(player.openContainer.getClass() == ContainerBrewingStand.class, "wrong server container");
        container = (ContainerBrewingStand) player.openContainer;
        window = container.windowId;
        checkOpen();
        require(tile.isEmpty() && tile.getField(0) == 0 && tile.getField(1) == 0, "fixture stand was not empty");
    }

    private static Trial[] plan(Item honey) {
        ItemStack awkward = potion(Items.POTIONITEM, AWKWARD), splashAwkward = potion(Items.SPLASH_POTION, AWKWARD);
        ItemStack lingeringAwkward = potion(Items.LINGERING_POTION, AWKWARD), powder = new ItemStack(Items.GUNPOWDER);
        ItemStack breath = new ItemStack(Items.DRAGON_BREATH), oneHoney = new ItemStack(honey);
        ItemStack calm = potion(Items.POTIONITEM, CALM), splashCalm = potion(Items.SPLASH_POTION, CALM);
        ItemStack lingeringCalm = potion(Items.LINGERING_POTION, CALM), longCalm = potion(Items.POTIONITEM, LONG);
        return new Trial[]{
                new Trial("awkward_gunpowder", slots(EMPTY, EMPTY, awkward, powder), slots(EMPTY, EMPTY, splashAwkward, EMPTY), 19, 0),
                new Trial("awkward_dragon_breath", slots(EMPTY, EMPTY, splashAwkward, breath), slots(EMPTY, EMPTY, lingeringAwkward, EMPTY), 18, 0),
                new Trial("ffd_honey_stacked", slots(awkward, splashAwkward, lingeringAwkward, new ItemStack(honey, 2)),
                        slots(calm, splashCalm, lingeringCalm, oneHoney), 17, 1),
                new Trial("ffd_honey_last", slots(awkward, splashAwkward, lingeringAwkward, oneHoney),
                        slots(calm, splashCalm, lingeringCalm, new ItemStack(Items.GLASS_BOTTLE)), 16, 0),
                new Trial("calming_gunpowder", slots(calm, longCalm, EMPTY, powder), null, 16, 0),
                new Trial("calming_dragon_breath", slots(splashCalm, potion(Items.SPLASH_POTION, LONG), EMPTY, breath), null, 16, 0),
                new Trial("calming_redstone", slots(calm, longCalm, lingeringCalm, new ItemStack(Items.REDSTONE)), null, 16, 0),
        };
    }

    void seed(int index) {
        checkOpen();
        require(active == null && index == next && tile.getField(0) == 0, "wrong trial order or nonidle stand");
        if (index > 0) {
            Trial prior = trials[index - 1];
            require(matches(tile, prior.after, 0, prior.fuel), "stand changed between trials");
            for (EntityItem drop : checkedDrops(prior.glassDrops)) drop.setDead(); // Only the witnessed fixture glass.
        }
        if (index == 4) brewedSplash = tile.getStackInSlot(1).copy();
        Trial trial = trials[index];
        for (int i = 0; i <= 3; i++) {
            ItemStack expect = index == 5 && i == 0 ? brewedSplash : trial.before[i];
            require(expect.isEmpty() || container.getSlot(i).isItemValid(expect), "native input slot rejected " + trial.name + "/" + i);
            // Keep the result of the two stock conversions and the last honey in place when reused.
            if (!equal(tile.getStackInSlot(i), expect)) tile.setInventorySlotContents(i, expect.copy());
        }
        if (index == 0) tile.setInventorySlotContents(4, new ItemStack(Items.BLAZE_POWDER));
        tile.markDirty();
        seeded = state(tile);
        posts = ticks = previousTimer = maxTimer = 0;
        post = null;
        active = trial;
    }

    void onTick() {
        if (active == null || failure != null) return;
        checkOpen();
        Trial trial = active;
        int timer = tile.getField(0);
        ++ticks;
        if (trial.brews) {
            if (timer > 0) {
                require(timer == (maxTimer == 0 ? 400 : previousTimer - 1)
                                && matches(tile, trial.before, timer, trial.fuel) && posts == 0,
                        "wrong native countdown/input/fuel: " + trial.name);
                maxTimer = Math.max(maxTimer, timer);
                previousTimer = timer;
                return;
            }
            require(previousTimer == 1 && ticks == 401 && posts == 1,
                    "native brew failed to finish with one Post: " + trial.name + " (timer=" + timer + ", posts=" + posts + ")");
        } else {
            require(matches(tile, trial.before, 0, trial.fuel) && posts == 0, "stock follow-on brewed: " + trial.name);
            if (ticks < NEGATIVE_TICKS) return;
        }
        require(matches(tile, trial.after, 0, trial.fuel), "wrong final stand state for " + trial.name + ": " + state(tile));
        List<EntityItem> drops = checkedDrops(trial.glassDrops);
        JsonObject record = new JsonObject();
        record.addProperty("case", trial.name);
        record.addProperty("world_ticks", ticks);
        record.addProperty("peak_brew_time", maxTimer);
        record.addProperty("post_events", posts);
        record.addProperty("glass_drops", drops.size());
        if (!drops.isEmpty()) record.addProperty("drop_entity", drops.get(0).getUniqueID().toString());
        record.add("server_seed", seeded);
        JsonObject committed = state(tile);
        if (trial.brews) {
            require(committed.equals(post), "Post did not see committed bottles and remainder: " + trial.name);
            record.add("server_post", post);
        }
        record.add("server_final", committed);
        active = null;
        outcome = new Outcome(next++, record);
    }

    void onPost(PotionBrewEvent.Post event) {
        if (!server.isCallingFromMinecraftThread() || active == null || event.getLength() != 5) return;
        for (int i = 0; i < 5; i++) if (event.getItem(i) != tile.getStackInSlot(i)) return;
        ++posts;
        post = state(tile);
    }

    void empty() {
        checkOpen();
        Trial last = trials[trials.length - 1];
        require(active == null && next == trials.length && matches(tile, last.after, 0, last.fuel), "unexpected final inputs");
        checkedDrops(0);
        for (int i = 0; i < 5; i++) tile.setInventorySlotContents(i, EMPTY);
        tile.markDirty();
    }

    boolean removeAfterClose() {
        sameHost();
        if (player.openContainer == container) return false;
        require(player.openContainer == player.inventoryContainer && tile.isEmpty() && world.getTileEntity(pos) == tile,
                "native stand was not closed or emptied");
        require(world.setBlockToAir(pos) && world.isAirBlock(pos), "could not remove the fixture stand");
        checkedDrops(0);
        return true;
    }

    private List<EntityItem> drops() { return world.getEntitiesWithinAABB(EntityItem.class, dropArea, e -> !e.isDead); }

    private List<EntityItem> checkedDrops(int count) {
        List<EntityItem> actual = drops();
        require(actual.size() == count, "wrong number of dropped entities: " + actual.size() + " (expected " + count + ")");
        for (EntityItem e : actual) require(equal(e.getItem(), new ItemStack(Items.GLASS_BOTTLE)), "drop was not one glass bottle");
        return actual;
    }

    private void sameHost() {
        require(server.isCallingFromMinecraftThread() && !server.getPublic() && player != null
                        && server.getPlayerList().getPlayers().size() == 1 && player.getServerWorld() == world
                        && player.isEntityAlive() && !player.isCreative() && !player.isSpectator(), "not the same private survival host");
    }

    private void checkOpen() {
        sameHost();
        require(world.getTileEntity(pos) == tile && player.openContainer == container && window > 0 && container.windowId == window
                        && container.canInteractWith(player) && container.inventorySlots.size() == 41
                        && player.inventory.isEmpty() && player.inventory.getItemStack().isEmpty(), "native server window changed");
        for (int i = 0; i < 5; i++) require(container.getSlot(i).inventory == tile, "server slot is not backed by the tile");
    }

    static ItemStack potion(Item bottle, String id) {
        PotionType type = PotionType.REGISTRY.getObject(new ResourceLocation(id));
        require(id.equals(String.valueOf(type.getRegistryName())), "missing potion type " + id);
        return PotionUtils.addPotionToItemStack(new ItemStack(bottle), type);
    }

    private static ItemStack[] slots(ItemStack a, ItemStack b, ItemStack c, ItemStack reagent) {
        return new ItemStack[]{a, b, c, reagent, EMPTY};
    }

    static boolean equal(ItemStack a, ItemStack b) { return ItemStack.areItemStacksEqual(a, b); }

    static boolean matches(IInventory inventory, ItemStack[] stacks, int timer, int fuel) {
        if (inventory.getField(0) != timer || inventory.getField(1) != fuel) return false;
        for (int i = 0; i < stacks.length; i++) if (!equal(inventory.getStackInSlot(i), stacks[i])) return false;
        return true;
    }

    static JsonObject state(IInventory inventory) {
        JsonObject snapshot = new JsonObject();
        JsonArray slots = new JsonArray();
        for (int i = 0; i < 5; i++) slots.add(inventory.getStackInSlot(i).serializeNBT().toString());
        snapshot.add("slots_nbt", slots);
        snapshot.addProperty("brew_time", inventory.getField(0));
        snapshot.addProperty("fuel", inventory.getField(1));
        return snapshot;
    }

    static final class Trial {
        final String name;
        final ItemStack[] before, after;
        final boolean brews;
        final int fuel, glassDrops;

        Trial(String name, ItemStack[] before, ItemStack[] after, int fuel, int glassDrops) {
            this.name = name;
            this.before = before;
            this.brews = after != null;
            this.after = brews ? after : before;
            this.fuel = fuel;
            this.glassDrops = glassDrops;
        }
    }

    static final class Outcome {
        final int index;
        final JsonObject record;
        Outcome(int index, JsonObject record) { this.index = index; this.record = record; }
    }
}
