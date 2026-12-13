package com.teamresourceful.resourcefulbees.smoke;

import com.teamresourceful.resourcefulbees.beepedia.BeepediaDiscovery;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.hive.BlockResourcefulNest;
import com.teamresourceful.resourcefulbees.hive.HiveTier;
import com.teamresourceful.resourcefulbees.hive.NestMaterial;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute;
import com.teamresourceful.resourcefulbees.logistics.CourierRoute.Endpoint;
import com.teamresourceful.resourcefulbees.logistics.CourierTrip;
import com.teamresourceful.resourcefulbees.logistics.TileColonyController;
import com.teamresourceful.resourcefulbees.registry.ColonyContent;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import com.teamresourceful.resourcefulbees.registry.WaxContent;
import net.minecraft.block.BlockWallSign;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Keyboard;
import xy177.farmersfuturedelight.client.GuiSignEditor;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/** A writer and verifier run in separate JVMs. Only the vanilla save supplies gameplay state on read. */
final class WorldPersistenceChecks {
    static final String MODE = "resourcefulbees.smoke.persistence";
    private static final String WORLD = "ResourcefulBeesPersistence";
    private static final Path LEVEL = Paths.get("saves", WORLD, "level.dat");
    private static final Path EXPECTED = Paths.get("persistence-expected.txt");
    private static final ResourceLocation COAL = PortContent.id("coal_bee");
    private static final ResourceLocation COURIER = PortContent.id("courier_bee");
    private static final UUID OCCUPANT = UUID.fromString("d3f86496-0787-435d-ba2c-6e4a2071f783");
    private static final UUID WORKER = UUID.fromString("67d24dea-3cb6-436e-89f1-64c5b93a662f");
    private static final UUID ROUTE_ID = UUID.fromString("cde0d075-166f-456c-8a54-7637186d50ef");
    private static final BlockPos HOME = new BlockPos(8, 100, 8);
    private static final BlockPos NEST = HOME.west(4);
    private static final BlockPos SIGN = HOME.south(3);
    private static final Endpoint FROM = new Endpoint(HOME.east(4).south(4), EnumFacing.WEST);
    private static final Endpoint OLD_DESTINATION = new Endpoint(HOME.east(11).south(4), EnumFacing.WEST);
    private static final Endpoint NEW_DESTINATION = new Endpoint(HOME.east(11).north(4), EnumFacing.WEST);
    private static final int SAVED_COUNT = 16, NEXT_COUNT = 7;
    private static final String[] SIGN_LINES = {"Wax & bees", "Edit to save", "", "Line four"};
    private static final Method SIGN_KEY = ReflectionHelper.findMethod(GuiSignEditor.class, "keyTyped", "func_73869_a", char.class, int.class);

    private final boolean reading;
    private volatile Expected expected;
    private volatile boolean sawClientState;
    private boolean submittedSign;
    private boolean blockedDestination;
    private int ticks;
    private int step;

    WorldPersistenceChecks(String mode) { reading = "read".equals(mode); }

    void launch(Minecraft client) throws IOException {
        if (reading) {
            require(Files.isRegularFile(LEVEL), "No saved world to read");
            expected = Expected.load();
        } else {
            require(!Files.exists(LEVEL.getParent()) && !Files.exists(EXPECTED), "Write phase requires a new scratch directory");
        }
        client.launchIntegratedServer(WORLD, WORLD, reading ? null
                : new WorldSettings(9678659, GameType.CREATIVE, false, false, WorldType.FLAT).enableCommands());
    }

    void observe(Minecraft client) {
        if (client.world == null || client.player == null) return;
        if (!reading && !submittedSign && client.currentScreen instanceof GuiSignEditor) {
            // FFD 1.6.1 replaces the vanilla editor for every sign. Use its normal input and packet path.
            try {
                for (String line : SIGN_LINES) {
                    for (char letter : line.toCharArray()) SIGN_KEY.invoke(client.currentScreen, letter, Keyboard.KEY_NONE);
                    SIGN_KEY.invoke(client.currentScreen, '\0', Keyboard.KEY_RETURN);
                }
            } catch (ReflectiveOperationException ex) { throw new IllegalStateException("Could not type in the wall sign editor", ex); }
            submittedSign = true;
            client.displayGuiScreen(null);
            FMLLog.log.info("[persistence smoke] Submitted text through the wall sign editor");
        }
        Expected match = expected;
        if (reading && match != null && matchesSign(client.world.getTileEntity(SIGN))
                && BeepediaDiscovery.get(client.player).when(COAL).orElse(-1) == match.discoveredAt) sawClientState = true;
    }

    boolean tick(WorldServer world, EntityPlayerMP player) throws IOException {
        require(++ticks < 1800, (reading ? "Read" : "Write") + " phase timed out at step " + step);
        return reading ? verify(world, player) : seed(world, player);
    }

    private boolean seed(WorldServer world, EntityPlayerMP player) throws IOException {
        if (step != 0 && !blockedDestination && getWorker(world).courier().trip().hasCargo()) {
            // A courier checks capacity at pickup. Fill the destination only after it has extracted.
            TileEntityChest old = chest(world, OLD_DESTINATION.pos);
            for (int i = 0; i < old.getSizeInventory(); i++) old.setInventorySlotContents(i, new ItemStack(Blocks.COBBLESTONE, 64));
            blockedDestination = true;
            FMLLog.log.info("[persistence smoke] Filled destination chest after the courier's actual pickup");
        }
        if (step == 0) {
            world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
            world.getChunkFromBlockCoords(HOME);
            world.getChunkFromBlockCoords(OLD_DESTINATION.pos);
            world.getChunkFromBlockCoords(NEW_DESTINATION.pos);
            BlockPos stand = SIGN.east(2);
            world.setBlockState(stand.down(), Blocks.STONE.getDefaultState());
            player.connection.setPlayerLocation(stand.getX() + .5, stand.getY(), stand.getZ() + .5, 90, 0);
            setUpNest(world);
            setUpCourier(world);
            require(BeepediaDiscovery.discover(player, COAL), "Could not discover Coal Bee as the host");
            ++step;
        } else if (step == 1 && ticks >= 25) {
            world.setBlockState(SIGN.west(), Blocks.STONE.getDefaultState());
            Item sign = Item.getByNameOrId(PortContent.id("waxed_sign").toString());
            require(sign != null, "Missing waxed sign item");
            player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(sign));
            require(sign.onItemUse(player, world, SIGN.west(), EnumHand.MAIN_HAND, EnumFacing.EAST, .5F, .5F, .5F)
                    == EnumActionResult.SUCCESS, "Wall sign did not open the editor");
            ++step;
        } else if (step == 2 && matchesSign(world.getTileEntity(SIGN))) {
            EntityResourcefulBee worker = getWorker(world);
            CourierTrip trip = worker.courier().trip();
            if (!blockedDestination || trip.state() != CourierTrip.State.BLOCKED) return false;
            require(ItemStack.areItemStacksEqual(cargo(SAVED_COUNT), trip.cargo().items()), "Blocked shipment did not contain the source stack");
            require(chest(world, FROM.pos).isEmpty(), "Source still contains the blocked shipment");
            TileColonyController colony = colony(world);
            require(colony.queueEndpoint(ROUTE_ID, NEW_DESTINATION, false), "Could not queue new destination while carrying cargo");
            int ticksInNest = occupant(world).getInteger("TicksInHive");
            require(ticksInNest > 0, "Nest did not tick before saving");
            long discoveredAt = BeepediaDiscovery.get(player).when(COAL).orElse(-1);
            require(discoveredAt > 0, "Missing discovery timestamp before saving");
            // Only test identity/counters are captured here; this file is never read into entities or tiles.
            Files.write(EXPECTED, Arrays.asList(colony.colonyId().toString(), player.getUniqueID().toString(),
                    Long.toString(discoveredAt), Integer.toString(ticksInNest)), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            FMLLog.log.info("[persistence smoke] Prepared the saved world: occupied nest, edited sign, discovery, blocked {}-item shipment and pending destination", SAVED_COUNT);
            return true;
        }
        return false;
    }

    private boolean verify(WorldServer world, EntityPlayerMP player) {
        Expected match = expected;
        if (match == null || !world.isBlockLoaded(HOME) || !world.isBlockLoaded(OLD_DESTINATION.pos)) return false;
        TileColonyController colony = colony(world);
        EntityResourcefulBee worker = getWorker(world);
        require(match.player.equals(player.getUniqueID()), "Read phase logged in as a different host");
        require(match.colony.equals(colony.colonyId()) && colony.couriers().contains(WORKER) && worker.courier().belongsTo(colony),
                "Server reload lost the controller identity or its active member");
        CourierRoute current = colony.routes().get(ROUTE_ID);
        require(current != null && current.source.equals(FROM), "Server reload lost the original route/source");
        TileEntityChest old = chest(world, OLD_DESTINATION.pos);
        TileEntityChest next = chest(world, NEW_DESTINATION.pos);
        TileEntityChest source = chest(world, FROM.pos);
        if (step == 0) {
            require(current.destination.equals(OLD_DESTINATION) && colony.isPending(ROUTE_ID), "Pending edit applied before cargo was drained");
            require(ItemStack.areItemStacksEqual(cargo(SAVED_COUNT), worker.courier().trip().cargo().items()) && source.isEmpty() && next.isEmpty(),
                    "Original shipment was lost, duplicated or redirected on reload");
            for (int i = 0; i < old.getSizeInventory(); i++) {
                ItemStack filler = old.getStackInSlot(i);
                require(filler.getItem() == Item.getItemFromBlock(Blocks.COBBLESTONE) && filler.getCount() == 64,
                        "Blocked destination did not retain its inventory");
            }
            require(BeepediaDiscovery.get(player).when(COAL).orElse(-1) == match.discoveredAt, "Server lost the original Beepedia timestamp");
            NBTTagCompound stored = occupant(world);
            NBTTagCompound entity = stored.getCompoundTag("EntityData");
            require(OCCUPANT.equals(entity.getUniqueId("UUID")) && COAL.toString().equals(entity.getString("id"))
                    && entity.getBoolean("HasNectar") && stored.getInteger("TicksInHive") >= match.ticksInNest
                    && world.getEntityFromUuid(OCCUPANT) == null, "Server lost, reset or duplicated the saved nest occupant");
            require(world.getBlockState(SIGN).getBlock() == WaxContent.block("waxed_wall_sign")
                    && world.getBlockState(SIGN).getValue(BlockWallSign.FACING) == EnumFacing.EAST
                    && matchesSign(world.getTileEntity(SIGN)), "Server lost the wall sign's facing or submitted text");
            old.clear();
            ++step;
        } else if (step == 1 && current.destination.equals(NEW_DESTINATION) && !colony.isPending(ROUTE_ID)) {
            require(onlyStack(old, cargo(SAVED_COUNT)) && next.isEmpty() && source.isEmpty() && !worker.courier().trip().hasCargo(),
                    "Saved cargo was not delivered exactly once to the old endpoint before applying the edit");
            source.setInventorySlotContents(0, cargo(NEXT_COUNT));
            ++step;
        } else if (step == 2 && !next.isEmpty() && sawClientState) {
            require(onlyStack(next, cargo(NEXT_COUNT)) && onlyStack(old, cargo(SAVED_COUNT)) && source.isEmpty() && !worker.courier().trip().hasCargo(),
                    "A new shipment after reload did not use only the edited destination");
            FMLLog.log.info("[persistence smoke] Verified real world reopen, wall sign and discovery sync, saved occupant and cargo drained to old destination before new shipment");
            return true;
        }
        return false;
    }

    private static void setUpNest(WorldServer world) {
        world.setBlockState(NEST.north(), Blocks.GLASS.getDefaultState());
        world.setBlockState(NEST, PortContent.nest(NestMaterial.OAK, HiveTier.TWO).getDefaultState()
                .withProperty(BlockResourcefulNest.FACING, EnumFacing.NORTH));
        EntityResourcefulBee resident = makeBee(world, COAL, OCCUPANT, NEST.north());
        resident.setHasNectar(true);
        TileEntity tile = world.getTileEntity(NEST);
        require(tile instanceof TileResourcefulNest && ((TileResourcefulNest) tile).tryEnter(resident), "Bee did not enter the nest before saving");
    }

    private static void setUpCourier(WorldServer world) {
        world.setBlockState(HOME, ColonyContent.CONTROLLER.getDefaultState());
        for (Endpoint endpoint : Arrays.asList(FROM, OLD_DESTINATION, NEW_DESTINATION)) {
            world.setBlockState(endpoint.pos, Blocks.CHEST.getDefaultState());
        }
        chest(world, FROM.pos).setInventorySlotContents(0, cargo(SAVED_COUNT));
        TileColonyController colony = colony(world);
        CourierRoute.Filter filter = new CourierRoute.Filter(CourierRoute.FilterMode.WHITELIST, Collections.singletonList(Items.COAL.getRegistryName()));
        require(colony.addRoute(new CourierRoute(ROUTE_ID, CourierRoute.Resource.ITEM, FROM, OLD_DESTINATION, true, 0,
                CourierRoute.Execution.COURIER, filter)), "Controller did not accept the fixture route");
        EntityResourcefulBee worker = makeBee(world, COURIER, WORKER, HOME.east().south(2));
        require(world.spawnEntity(worker) && colony.couriers().recruitOrTransfer(worker), "Could not recruit the actual flying courier");
    }

    private static EntityResourcefulBee makeBee(WorldServer world, ResourceLocation species, UUID id, BlockPos pos) {
        Entity entity = EntityList.createEntityByIDFromName(species, world);
        require(entity instanceof EntityResourcefulBee, "Missing fixture species " + species);
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        bee.setUniqueId(id);
        bee.setPosition(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5);
        bee.setNoGravity(true);
        return bee;
    }

    private static EntityResourcefulBee getWorker(WorldServer world) {
        Entity worker = world.getEntityFromUuid(WORKER);
        require(worker instanceof EntityResourcefulBee && ((EntityResourcefulBee) worker).definition().id().equals(COURIER),
                "Expected the original courier to be loaded in the world");
        return (EntityResourcefulBee) worker;
    }

    private static NBTTagCompound occupant(WorldServer world) {
        TileEntity tile = world.getTileEntity(NEST);
        require(tile instanceof TileResourcefulNest, "Missing saved nest");
        NBTTagList occupants = tile.writeToNBT(new NBTTagCompound()).getTagList("Bees", Constants.NBT.TAG_COMPOUND);
        require(occupants.tagCount() == 1, "Saved nest does not contain exactly one bee");
        return occupants.getCompoundTagAt(0);
    }

    private static TileColonyController colony(WorldServer world) {
        TileEntity tile = world.getTileEntity(HOME);
        require(tile instanceof TileColonyController, "Missing saved colony controller");
        return (TileColonyController) tile;
    }

    private static TileEntityChest chest(WorldServer world, BlockPos pos) {
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileEntityChest, "Missing real chest at " + pos);
        return (TileEntityChest) tile;
    }

    private static boolean matchesSign(TileEntity tile) {
        if (!(tile instanceof TileEntitySign)) return false;
        for (int i = 0; i < SIGN_LINES.length; i++) {
            if (!SIGN_LINES[i].equals(((TileEntitySign) tile).signText[i].getUnformattedText())) return false;
        }
        return true;
    }

    private static ItemStack cargo(int count) {
        ItemStack cargo = new ItemStack(Items.COAL, count, 1);
        NBTTagCompound data = new NBTTagCompound();
        data.setString("Fixture", "saved courier shipment");
        cargo.setTagCompound(data);
        return cargo;
    }

    private static boolean onlyStack(TileEntityChest chest, ItemStack expected) {
        int matching = 0;
        for (int i = 0; i < chest.getSizeInventory(); i++) {
            ItemStack stack = chest.getStackInSlot(i);
            if (stack.isEmpty()) continue;
            if (!ItemStack.areItemStacksEqual(stack, expected) || ++matching != 1) return false;
        }
        return matching == 1;
    }

    private static void require(boolean value, String message) { CoalSmokeMod.require(value, "Persistence: " + message); }

    private static final class Expected {
        private final UUID colony, player;
        private final long discoveredAt;
        private final int ticksInNest;

        private Expected(List<String> lines) {
            require(lines.size() == 4, "Malformed write phase expectations");
            colony = UUID.fromString(lines.get(0));
            player = UUID.fromString(lines.get(1));
            discoveredAt = Long.parseLong(lines.get(2));
            ticksInNest = Integer.parseInt(lines.get(3));
        }

        static Expected load() throws IOException { return new Expected(Files.readAllLines(EXPECTED, StandardCharsets.UTF_8)); }
    }
}
