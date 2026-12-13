package com.teamresourceful.resourcefulbees.smoke.beekeepersave;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.hive.TileResourcefulNest;
import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import xy177.farmersfuturedelight.common.registry.FFDProfessionWorkstations;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationData;
import xy177.farmersfuturedelight.common.registry.FFDWorkstationLifecycle;

import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.position;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.readCompressed;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.require;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.registerLoadWitness;
import static com.teamresourceful.resourcefulbees.smoke.beekeepersave.BeekeeperSaveProbe.step;

/** Writes the old chest schema through FFD itself. The explicit chest row exists only in the writer. */
public final class LegacyStationWitness {
    static final BlockPos FLOOR = new BlockPos(8, 96, 8);
    private static final BlockPos CHEST = FLOOR.up().east(4);
    private static final ResourceLocation BEEKEEPER = new ResourceLocation("resourcefulbees", "beekeeper");
    private static final ResourceLocation NEST_ID = new ResourceLocation("resourcefulbees", "nest/oak/1");
    private static final String WORKSITE = "farmers_future_delight.workstation";
    private static final String BINDING = "farmers_future_delight:workstation_binding";
    private static final String TRADE_STATE = "farmers_future_delight:modern_trades";
    private static final String TRADED = "farmers_future_delight:has_traded";
    private static final String WORKED = FFDVillagerRestocking.LAST_WORKED_TAG;
    private static final String CLAIMS = "farmers_future_delight_workstations";
    private static final int SEARCH_TICKS = 1200;
    private static final int NO_SITE_TICKS = 340;

    private LegacyStationWitness() {}

    static NBTTagCompound write(WorldServer world, JsonObject proof) {
        buildRoom(world);
        require(world.setBlockState(CHEST, Blocks.CHEST.getDefaultState()), "Cannot place writer chest");
        require(FFDProfessionWorkstations.findMappings(world.getBlockState(CHEST)).stream()
                .anyMatch(mapping -> BEEKEEPER.equals(mapping.getProfession()) && mapping.usesOrdinaryChestFallback()),
                "No effective writer chest mapping");
        EntityVillager villager = new EntityVillager(world);
        villager.setLocationAndAngles(FLOOR.getX() + 0.5, FLOOR.getY() + 1.0, FLOOR.getZ() + 0.5, 0, 0);
        villager.enablePersistence();
        FFDProfessionWorkstations.markProfessionUnassigned(villager);
        require(world.spawnEntity(villager), "Cannot spawn writer villager");

        for (int i = 0; i < SEARCH_TICKS && lastWork(villager) == 0; i++) step(world, villager);
        require(lastWork(villager) > 0 && lastWork(villager) == world.getTotalWorldTime(), "No real writer work tick");
        site(world, villager, CHEST, false, true);
        require(FFDProfessionWorkstations.findMapping(villager, world.getBlockState(CHEST)) != null,
                "Writer chest was not an effective site");
        MerchantRecipeList recipes = villager.getRecipes(null);
        require(recipes != null && !recipes.isEmpty(), "No writer offers");
        MerchantRecipe offer = recipes.get(0);
        int uses = offer.getToolUses();
        int xp = FFDVillagerRestocking.getExperience(villager);
        // Use the EntityVillager/FFD trade hook, not a synthetic XP or Offers NBT edit. No payment/GUI claim.
        villager.useRecipe(offer);
        require(offer.getToolUses() == uses + 1 && FFDVillagerRestocking.getExperience(villager) > xp
                && villager.getEntityData().getBoolean(TRADED), "Trade hook did not write uses and XP");
        proof.add("legacy", summary(villager));
        return villager.writeToNBT(new NBTTagCompound());
    }

    static void reopen(WorldServer world, NBTTagCompound saved, JsonObject proof) throws Exception {
        require(saved.hasUniqueId("UUID"), "Missing writer villager UUID");
        UUID id = saved.getUniqueId("UUID");
        checkDiskTicket(world, saved);
        AnvilEntity witness = new AnvilEntity(world, id);
        registerLoadWitness(witness);
        try {
            loadRoom(world, false);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(witness);
        }
        require(witness.raw != null, "Old villager did not come from a ChunkDataEvent.Load Anvil payload");
        NBTTagCompound raw = witness.raw;
        checkLegacyFields(saved, raw);
        require(saved.getCompoundTag("Offers").equals(raw.getCompoundTag("Offers")), "Saved Offers differ in Anvil");
        Entity entity = world.getEntityFromUuid(id);
        require(entity instanceof EntityVillager && entity.ticksExisted == 0, "No un-ticked loaded villager with writer UUID");
        EntityVillager villager = (EntityVillager) entity;
        checkLegacyFields(saved, villager.writeToNBT(new NBTTagCompound()));
        checkTrade(villager, saved, true);
        site(world, villager, CHEST, false, true);
        require(world.getBlockState(CHEST).getBlock() == Blocks.CHEST && world.getTileEntity(CHEST) instanceof TileEntityChest,
                "Old chest did not load");
        require(FFDProfessionWorkstations.findMapping(villager, world.getBlockState(CHEST)) == null,
                "Reader still allows the old generated chest mapping");
        proof.add("legacy", summary(villager));
        proof.addProperty("cold_entity_ticks", villager.ticksExisted);
        proof.addProperty("anvil_entity_and_ticket", true);
        proof.addProperty("reader_chest_mapping", false);
        long start = world.getTotalWorldTime();
        long oldWork = lastWork(villager);

        for (int i = 0; i < NO_SITE_TICKS; i++) {
            step(world, villager);
            noChest(world, villager);
            require(FFDWorkstationLifecycle.getWorkstation(villager) == null
                    && FFDWorkstationLifecycle.getPotentialWorkstation(villager) == null
                    && !villager.getEntityData().hasKey(WORKSITE) && !villager.getEntityData().hasKey(BINDING)
                    && lastWork(villager) == oldWork, "Invalidated chest left a site, binding, or work stamp");
            if (i == 0) proof.addProperty("released_tick", world.getTotalWorldTime());
        }
        checkTrade(villager, saved, true);
        long noSiteUntil = world.getTotalWorldTime();
        require(noSiteUntil - start == NO_SITE_TICKS, "Clock did not advance once per tick");
        proof.addProperty("no_site_until", noSiteUntil);

        BlockPos east = FLOOR.up().east(5), west = FLOOR.up().west(5);
        BlockPos nest = villager.getDistanceSqToCenter(east) > villager.getDistanceSqToCenter(west) ? east : west;
        require(villager.getDistanceSqToCenter(nest) >= 4.0 && world.isAirBlock(nest), "Bad approach fixture");
        Block block = ForgeRegistries.BLOCKS.getValue(NEST_ID);
        require(block != null && NEST_ID.equals(block.getRegistryName()) && world.setBlockState(nest, block.getDefaultState())
                && world.getTileEntity(nest) instanceof TileResourcefulNest
                && ((TileResourcefulNest) world.getTileEntity(nest)).honeyLevel() == 0, "Cannot place empty tiered station");
        require(FFDProfessionWorkstations.findMapping(villager, world.getBlockState(nest)) != null,
                "No reader default mapping for tier-1 oak");
        boolean pending = false;
        boolean confirmed = false;
        for (int i = 0; i < SEARCH_TICKS; i++) {
            step(world, villager);
            noChest(world, villager);
            double distance = villager.getDistanceSqToCenter(nest);
            if (!pending && nest.equals(FFDWorkstationLifecycle.getPotentialWorkstation(villager))) {
                site(world, villager, nest, true, false);
                require(distance >= 4.0 && lastWork(villager) == oldWork, "Pending stage was not a distant reservation");
                proof.add("pending", observation(world, villager, nest));
                pending = true;
            }
            if (!confirmed && nest.equals(FFDWorkstationLifecycle.getWorkstation(villager))) {
                site(world, villager, nest, false, false);
                require(pending && distance < 4.0 && lastWork(villager) == oldWork,
                        "New site confirmed without a distant pending reservation and arrival");
                checkTrade(villager, saved, true);
                proof.add("confirmed", observation(world, villager, nest));
                confirmed = true;
            }
            if (lastWork(villager) != oldWork) {
                site(world, villager, nest, false, false);
                require(confirmed && lastWork(villager) == world.getTotalWorldTime() && distance < 1.73 * 1.73,
                        "New work did not follow arrival in the FFD work radius");
                checkTrade(villager, saved, false); // Legitimate work may refresh uses, but may not reroll the offers.
                proof.add("worked", observation(world, villager, nest));
                proof.addProperty("old_chest_still_unclaimed", true);
                return;
            }
        }
        throw new AssertionError("No new work: pending=" + pending + ", confirmed=" + confirmed
                + ", pos=" + villager.getPosition() + ", site=" + FFDWorkstationLifecycle.getWorkstation(villager));
    }

    static void checkDiskTicket(WorldServer world, NBTTagCompound saved) throws Exception {
        checkDiskTicket(world, saved, CHEST);
    }

    static void checkDiskTicket(WorldServer world, NBTTagCompound saved, BlockPos station) throws Exception {
        UUID id = saved.getUniqueId("UUID");
        NBTTagCompound data = readCompressed(world.getSaveHandler().getMapFileFromName(CLAIMS).toPath()).getCompoundTag("data");
        NBTTagList claims = data.getTagList("Claims", 10);
        int hits = 0;
        for (int i = 0; i < claims.tagCount(); i++) {
            NBTTagCompound row = claims.getCompoundTagAt(i);
            if (station.equals(new BlockPos(row.getInteger("X"), row.getInteger("Y"), row.getInteger("Z")))) {
                require(id.equals(new UUID(row.getLong("Most"), row.getLong("Least"))), "Disk ticket owner differs at " + station);
                hits++;
            }
        }
        require(hits == 1, "Expected one FFD disk ticket at " + station + ", found " + hits);
    }

    static void buildRoom(WorldServer world) {
        loadRoom(world, true);
        for (int x = -7; x <= 7; x++) for (int z = -5; z <= 5; z++) {
            BlockPos pos = FLOOR.add(x, 0, z);
            require(world.setBlockState(pos, Blocks.STONE.getDefaultState()), "Could not place fixture floor");
            if (Math.abs(x) == 7 || Math.abs(z) == 5) {
                world.setBlockState(pos.up(), Blocks.STONE.getDefaultState());
                world.setBlockState(pos.up(2), Blocks.STONE.getDefaultState());
            }
        }
    }

    static void loadRoom(WorldServer world, boolean generate) {
        // Cover the entire walking room plus the vanilla 32-block entity-update margin.
        for (int x = (FLOOR.getX() - 7 - 32) >> 4; x <= (FLOOR.getX() + 7 + 32) >> 4; x++) {
            for (int z = (FLOOR.getZ() - 5 - 32) >> 4; z <= (FLOOR.getZ() + 5 + 32) >> 4; z++) {
                Chunk chunk = generate ? world.getChunkProvider().provideChunk(x, z) : world.getChunkProvider().loadChunk(x, z);
                require(chunk != null, "Missing room chunk from Anvil " + x + "," + z);
            }
        }
    }

    private static void checkLegacyFields(NBTTagCompound before, NBTTagCompound after) {
        NBTTagCompound beforeForge = before.getCompoundTag("ForgeData"), afterForge = after.getCompoundTag("ForgeData");
        require(before.getUniqueId("UUID").equals(after.getUniqueId("UUID"))
                && BEEKEEPER.toString().equals(after.getString("ProfessionName"))
                && before.getInteger("Career") == after.getInteger("Career")
                && before.getInteger("CareerLevel") == after.getInteger("CareerLevel")
                && beforeForge.getCompoundTag(WORKSITE).equals(afterForge.getCompoundTag(WORKSITE))
                && beforeForge.getCompoundTag(BINDING).equals(afterForge.getCompoundTag(BINDING))
                && afterForge.getBoolean(TRADED) && beforeForge.getLong(WORKED) == afterForge.getLong(WORKED)
                && beforeForge.getCompoundTag(TRADE_STATE).getInteger("experience") == afterForge.getCompoundTag(TRADE_STATE).getInteger("experience")
                && beforeForge.getCompoundTag(TRADE_STATE).getInteger("level") == afterForge.getCompoundTag(TRADE_STATE).getInteger("level"),
                "Old ForgeData binding/work/trade identity did not round-trip");
    }

    private static void checkTrade(EntityVillager villager, NBTTagCompound before, boolean compareUses) {
        NBTTagCompound after = villager.writeToNBT(new NBTTagCompound());
        NBTTagCompound state = before.getCompoundTag("ForgeData").getCompoundTag(TRADE_STATE);
        require(BEEKEEPER.equals(villager.getProfessionForge().getRegistryName())
                && "beekeeper".equals(FFDProfessionWorkstations.getCareerName(villager))
                && before.getInteger("Career") == after.getInteger("Career")
                && before.getInteger("CareerLevel") == after.getInteger("CareerLevel")
                && FFDVillagerRestocking.getExperience(villager) == state.getInteger("experience")
                && FFDVillagerRestocking.getLevel(villager) == Math.max(1, state.getInteger("level"))
                && villager.getEntityData().getBoolean(TRADED), "Traded villager lost profession, career, XP or rank");
        NBTTagList original = offers(before), current = offers(after);
        require(original.tagCount() > 0 && original.tagCount() == current.tagCount(), "Lost or rerolled offers");
        for (int i = 0; i < original.tagCount(); i++) {
            NBTTagCompound a = original.getCompoundTagAt(i), b = current.getCompoundTagAt(i);
            for (String key : new String[]{"buy", "buyB", "sell", "maxUses", "rewardExp"}) {
                require(java.util.Objects.equals(a.getTag(key), b.getTag(key)), "Offer " + i + " changed " + key);
            }
            if (compareUses) require(a.getInteger("uses") == b.getInteger("uses"), "Trading uses changed before work");
        }
    }

    static void site(WorldServer world, EntityVillager villager, BlockPos pos, boolean pending, boolean chest) {
        BlockPos current = FFDWorkstationLifecycle.getWorkstation(villager);
        BlockPos potential = FFDWorkstationLifecycle.getPotentialWorkstation(villager);
        NBTTagCompound data = villager.getEntityData();
        NBTTagCompound site = data.getCompoundTag(WORKSITE), binding = data.getCompoundTag(BINDING);
        FFDWorkstationData tickets = FFDWorkstationData.get(world);
        require(pos.equals(pending ? potential : current) && (pending ? current : potential) == null
                && ticket(world, villager, pos) && site.getBoolean("pending") == pending
                && site.hasKey("chestFallback", 1) && site.getBoolean("chestFallback") == chest
                && describes(site, villager, pos) && describes(binding, villager, pos)
                && BEEKEEPER.toString().equals(binding.getString("profession")) && "beekeeper".equals(binding.getString("career")),
                "Missing confirmed/pending binding or owner at " + pos + " (claimed=" + tickets.isClaimed(pos) + ")");
    }

    private static boolean describes(NBTTagCompound nbt, EntityVillager villager, BlockPos pos) {
        return nbt.hasKey("dimension", 99) && nbt.hasKey("x", 99) && nbt.hasKey("y", 99) && nbt.hasKey("z", 99)
                && nbt.getInteger("dimension") == villager.dimension && nbt.getInteger("x") == pos.getX()
                && nbt.getInteger("y") == pos.getY() && nbt.getInteger("z") == pos.getZ();
    }

    private static boolean ticket(WorldServer world, EntityVillager villager, BlockPos pos) {
        FFDWorkstationData data = FFDWorkstationData.get(world);
        return data.isClaimed(pos) && !data.isClaimedByOther(pos, villager.getUniqueID());
    }

    private static void noChest(WorldServer world, EntityVillager villager) {
        require(!FFDWorkstationData.get(world).isClaimed(CHEST) && world.getBlockState(CHEST).getBlock() == Blocks.CHEST
                && !CHEST.equals(FFDWorkstationLifecycle.getWorkstation(villager))
                && !CHEST.equals(FFDWorkstationLifecycle.getPotentialWorkstation(villager)), "Chest was reclaimed or replaced");
    }

    private static NBTTagList offers(NBTTagCompound nbt) { return nbt.getCompoundTag("Offers").getTagList("Recipes", 10); }
    private static long lastWork(EntityVillager villager) { return villager.getEntityData().getLong(WORKED); }

    private static JsonObject summary(EntityVillager villager) {
        JsonObject row = new JsonObject();
        row.addProperty("uuid", villager.getUniqueID().toString());
        row.addProperty("profession", villager.getProfessionForge().getRegistryName().toString());
        row.addProperty("career", FFDProfessionWorkstations.getCareerName(villager));
        row.addProperty("xp", FFDVillagerRestocking.getExperience(villager));
        row.addProperty("rank", FFDVillagerRestocking.getLevel(villager));
        row.addProperty("last_worked", lastWork(villager));
        row.add("chest", position(CHEST));
        NBTTagList offers = offers(villager.writeToNBT(new NBTTagCompound()));
        row.addProperty("offers", offers.tagCount());
        int uses = 0;
        for (int i = 0; i < offers.tagCount(); i++) uses += offers.getCompoundTagAt(i).getInteger("uses");
        row.addProperty("uses", uses);
        return row;
    }

    private static JsonObject observation(WorldServer world, EntityVillager villager, BlockPos pos) {
        require(NEST_ID.equals(world.getBlockState(pos).getBlock().getRegistryName())
                && FFDProfessionWorkstations.findMapping(villager, world.getBlockState(pos)) != null,
                "Work observation did not use an eligible oak nest");
        JsonObject row = new JsonObject();
        row.addProperty("tick", world.getTotalWorldTime());
        row.addProperty("distance_sq", villager.getDistanceSqToCenter(pos));
        row.addProperty("owner", villager.getUniqueID().toString());
        row.add("pos", position(pos));
        row.addProperty("last_worked", lastWork(villager));
        return row;
    }

    /** Tap the real cold chunk load; never hydrate entities from the comparison sidecar. */
    public static final class AnvilEntity {
        private final WorldServer world;
        private final UUID id;
        NBTTagCompound raw;

        AnvilEntity(WorldServer world, UUID id) { this.world = world; this.id = id; }

        @SubscribeEvent
        public void loaded(ChunkDataEvent.Load event) {
            if (event.getWorld() != world) return;
            NBTTagList entities = event.getData().getCompoundTag("Level").getTagList("Entities", 10);
            for (int i = 0; i < entities.tagCount(); i++) {
                NBTTagCompound nbt = entities.getCompoundTagAt(i);
                if (!nbt.hasUniqueId("UUID") || !id.equals(nbt.getUniqueId("UUID"))) continue;
                require(raw == null && "minecraft:villager".equals(nbt.getString("id")), "Duplicate or wrong saved entity " + id);
                raw = nbt.copy();
            }
        }
    }
}
