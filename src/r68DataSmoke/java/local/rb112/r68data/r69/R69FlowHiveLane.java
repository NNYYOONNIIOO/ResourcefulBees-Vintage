package local.rb112.r68data.r69;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.beehouse.ApiaryOccupant;
import com.teamresourceful.resourcefulbees.beehouse.BeeHousePart;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.flowhive.BlockFlowHive;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import com.teamresourceful.resourcefulbees.registry.BeeHouseContent;
import com.teamresourceful.resourcefulbees.registry.FlowHiveContent;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDEntities;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;

/** Checks a placed Flow Hive on the shared world's normal tile ticks, with fixture-aged occupants. */
public final class R69FlowHiveLane {
    private static final ResourceLocation WINNER = new ResourceLocation("resourcefulbees", "flowhive/honey");
    private static final ResourceLocation FALLBACK = new ResourceLocation("orchard", "flowhive/zz_fallback");
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees", "coal_bee");
    private static final ResourceLocation HONEY = new ResourceLocation("resourcefulbees", "honey_fluid_source");
    private static final String CUSTOM_DATA = "minecraft:custom_data";
    private static final long SERIAL = 9007199254740993L;
    private static final int AMBER = 375, GOLD = 431, FALLBACK_AMBER = 99;
    private static final int STAGE = 10, BEFORE_RELOAD = 12, AFTER_RELOAD = 13, FINISH = 60;

    private final WorldServer world;
    private final BlockPos pos;
    private final Path pack;
    private final TileFlowHive hive;
    private final Fluid honey;
    private final List<FlowHiveRecipes.Recipe> amberRecipes;
    private final JsonObject proof = new JsonObject();
    private final JsonArray initial = new JsonArray();
    private UUID pending;
    private JsonObject drained;
    private int lastOffset;

    public static void writeFixtures(Path pack) throws Exception {
        Path winner = recipePath(pack, WINNER), fallback = recipePath(pack, FALLBACK);
        Files.createDirectories(winner.getParent());
        Files.createDirectories(fallback.getParent());
        Files.write(winner, recipe("amber", AMBER), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        Files.write(fallback, recipe("amber", FALLBACK_AMBER), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    public R69FlowHiveLane(WorldServer world, EntityPlayerMP player, BlockPos base, Path pack) throws Exception {
        this.world = world;
        this.pos = base.toImmutable();
        this.pack = pack;
        require(player.world == world, "Wrong lane world");
        honey = HoneyContent.fromUpstream(HONEY);
        require(honey != null, "Missing registered normal honey fluid");
        amberRecipes = FlowHiveRecipes.all();
        selected(AMBER, "amber");

        BlockFlowHive block = FlowHiveContent.FLOW_HIVE;
        for (BlockPos at : new BlockPos[]{pos, pos.up(), pos.north(), pos.north().up()}) {
            require(world.isBlockLoaded(at) && world.isAirBlock(at), "Blocked or unloaded Flow Hive site: " + at);
        }
        IBlockState state = block.getDefaultState().withProperty(BeeHousePart.FACING, EnumFacing.NORTH);
        require(block.canPlaceBlockAt(world, pos) && world.setBlockState(pos, state, 3), "Could not place the Flow Hive");
        block.onBlockPlacedBy(world, pos, state, player, new ItemStack(block));
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileFlowHive && !tile.isInvalid()
                && world.getBlockState(pos.up()).getBlock() == BeeHouseContent.ROOF, "Missing Flow Hive tile or roof");
        hive = (TileFlowHive) tile;
        require(contents() == null, "Expected an empty Flow Hive");

        proof.addProperty("delivery_boundary", "preaged_occupants_world_tick");
        proof.add("initial", initial);
        admit(FFDEntities.BEE_ID);
    }

    public void tick(int offset) throws Exception {
        lastOffset = offset;
        switch (offset) {
            case 1:
                initial.add(delivery(offset, FFDEntities.BEE_ID, AMBER, "amber"));
                admit(COAL);
                break;
            case 2:
                initial.add(delivery(offset, COAL, 2 * AMBER, "amber"));
                break;
            case STAGE:
                require(FlowHiveRecipes.all() == amberRecipes, "Unexpected publication before staging");
                Files.write(recipePath(pack, WINNER), recipe("gold", GOLD), StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
                break;
            case BEFORE_RELOAD - 1:
                fluid(contents(), 2 * AMBER, "amber");
                fluid(hive.tank().drain(AMBER, true), AMBER, "amber");
                // Make room to prove the old recipe still produces after the file edit, before the main reload.
                admit(FFDEntities.BEE_ID);
                break;
            case BEFORE_RELOAD: {
                require(FlowHiveRecipes.all() == amberRecipes, "Recipe changed before native reload #2");
                JsonObject row = delivery(offset, FFDEntities.BEE_ID, 2 * AMBER, "amber");
                row.addProperty("staged_at", STAGE);
                row.add("selected", selected(AMBER, "amber"));
                proof.add("before_reload", row);
                break;
            }
            case AFTER_RELOAD: {
                require(FlowHiveRecipes.all() != amberRecipes, "Native reload #2 did not publish Flow Hive recipes");
                JsonObject row = sample(offset);
                row.add("selected", selected(GOLD, "gold"));
                FluidStack existing = contents();
                row.add("tank", fluid(existing, 2 * AMBER, "amber"));
                List<FlowHiveRecipes.Recipe> recipes = FlowHiveRecipes.all();
                FlowHiveRecipes.Recipe winner = find(recipes, WINNER), fallback = find(recipes, FALLBACK);
                FluidStack alternate = fallback.outputStack();
                row.add("fallback", fluid(alternate, FALLBACK_AMBER, "amber"));
                require(recipes.indexOf(winner) < recipes.indexOf(fallback)
                        && fallback.bees.contains(FFDEntities.BEE_ID) && fallback.bees.contains(COAL)
                        && existing.isFluidEqual(alternate) && existing.amount + alternate.amount <= TileFlowHive.CAPACITY,
                        "Fallback must be lower priority and fit the existing amber tank");
                row.addProperty("winner", WINNER.toString());
                row.addProperty("fallback_id", FALLBACK.toString());
                proof.add("after_reload", row);
                admit(FFDEntities.BEE_ID);
                break;
            }
            case AFTER_RELOAD + 1:
                proof.add("incompatible", delivery(offset, FFDEntities.BEE_ID, 2 * AMBER, "amber"));
                drained = fluid(hive.tank().drain(Integer.MAX_VALUE, true), 2 * AMBER, "amber");
                require(contents() == null, "Amber tank did not empty");
                admit(COAL);
                break;
            case AFTER_RELOAD + 2: {
                JsonObject row = delivery(offset, COAL, GOLD, "gold");
                row.add("drained", drained);
                proof.add("after_drain", row);
                break;
            }
            default:
                break;
        }
    }

    public JsonObject evidence() throws Exception {
        require(lastOffset == FINISH && pending == null && initial.size() == 2 && proof.has("before_reload")
                && proof.has("after_reload") && proof.has("incompatible") && proof.has("after_drain"), "Incomplete Flow Hive lane");
        require(world.getTileEntity(pos) == hive && !hive.isInvalid() && hive.bees().isEmpty(), "Flow Hive replaced or still occupied");
        fluid(contents(), GOLD, "gold");
        NBTTagCompound tile = hive.writeToNBT(new NBTTagCompound());
        require(tile.hasKey("Nectar", NBT.TAG_COMPOUND), "Flow Hive tile did not write Nectar");
        NBTTagCompound nectar = tile.getCompoundTag("Nectar");
        require(nectar.hasKey("FluidName", NBT.TAG_STRING) && FluidRegistry.getFluidName(honey).equals(nectar.getString("FluidName"))
                && nectar.hasKey("Amount", NBT.TAG_INT) && nectar.getInteger("Amount") == GOLD
                && nectar.hasKey("Tag", NBT.TAG_COMPOUND), "Wrong saved Flow Hive fluid/amount/tag");
        JsonObject row = batch(nectar.getString("FluidName"), nectar.getInteger("Amount"), nectar.getCompoundTag("Tag"), "gold");
        row.addProperty("offset", FINISH);
        row.addProperty("snbt", nectar.toString());
        proof.add("tile_nbt", row);
        return proof;
    }

    private void admit(ResourceLocation species) {
        require(pending == null && hive.bees().isEmpty(), "Previous fixture bee is still pending");
        Entity entity = EntityList.createEntityByIDFromName(species, world);
        require(isBee(entity, species), "Missing registered bee " + species);
        EntityBee bee = (EntityBee) entity;
        bee.setNoAI(true);
        bee.setHasNectar(true);
        UUID id = bee.getUniqueID();
        require(hive.tryEnter(bee) && hive.bees().size() == 1, "Could not admit wet " + species);
        ApiaryOccupant occupant = hive.bees().get(0);
        require(id.equals(occupant.id()) && occupant.ticks() == 0 && occupant.ticksLeft() == 300,
                "Wrong fresh wet occupant: " + species);
        // Keep the normal duration; only pre-age the fixture. The next native tile tick owns release and delivery.
        occupant.syncTicks(occupant.ticksLeft() - 1);
        pending = id;
    }

    private JsonObject delivery(int offset, ResourceLocation species, int amount, String batch) {
        require(pending != null && world.getTileEntity(pos) == hive && hive.bees().isEmpty(), "Fixture bee did not exit at +" + offset);
        Entity entity = world.getEntityFromUuid(pending);
        require(isBee(entity, species) && entity.isEntityAlive() && pending.equals(entity.getUniqueID())
                && pos.north().equals(entity.getPosition()) && !((EntityBee) entity).hasNectar(), "Wrong or still wet release at +" + offset);
        JsonObject release = new JsonObject();
        release.addProperty("uuid", pending.toString());
        release.addProperty("species", EntityList.getKey(entity).toString());
        release.addProperty("has_nectar", ((EntityBee) entity).hasNectar());
        entity.setDead(); // Retire only our fixture bee; nothing may fly or re-enter between samples.
        pending = null;

        JsonObject row = sample(offset);
        row.add("release", release);
        row.add("tank", fluid(contents(), amount, batch));
        return row;
    }

    private JsonObject selected(int amount, String batch) {
        JsonObject row = fluid(FlowHiveRecipes.output(FFDEntities.BEE_ID), amount, batch);
        fluid(FlowHiveRecipes.output(COAL), amount, batch);
        return row;
    }

    private FluidStack contents() { return hive.tank().drain(Integer.MAX_VALUE, false); }

    private JsonObject fluid(FluidStack stack, int amount, String expected) {
        require(stack != null && stack.getFluid() == honey && stack.amount == amount,
                "Expected " + amount + " mB of " + expected + " honey, got " + (stack == null ? "empty" : stack.amount + " mB " + stack.getFluid().getName()));
        return batch(stack.getFluid().getName(), stack.amount, stack.tag, expected);
    }

    private static JsonObject batch(String name, int amount, NBTTagCompound tag, String expected) {
        require(tag != null && tag.hasKey(CUSTOM_DATA, NBT.TAG_COMPOUND), "Missing " + CUSTOM_DATA + " in " + expected + " honey");
        NBTTagCompound data = tag.getCompoundTag(CUSTOM_DATA);
        require(data.hasKey("batch", NBT.TAG_STRING) && expected.equals(data.getString("batch"))
                && data.hasKey("serial", NBT.TAG_LONG) && data.getLong("serial") == SERIAL, "Wrong " + expected + " fluid custom data: " + data);
        JsonObject row = new JsonObject();
        row.addProperty("fluid", name);
        row.addProperty("amount", amount);
        row.addProperty("batch", data.getString("batch"));
        row.addProperty("serial", data.getLong("serial"));
        row.addProperty("serial_type", "TAG_Long");
        return row;
    }

    private static JsonObject sample(int offset) {
        JsonObject row = new JsonObject();
        row.addProperty("offset", offset);
        return row;
    }

    private static boolean isBee(Entity entity, ResourceLocation species) {
        if (entity == null || !species.equals(EntityList.getKey(entity))) return false;
        return FFDEntities.BEE_ID.equals(species) ? entity.getClass() == EntityBee.class : entity instanceof EntityResourcefulBee;
    }

    private static FlowHiveRecipes.Recipe find(List<FlowHiveRecipes.Recipe> recipes, ResourceLocation id) {
        return recipes.stream().filter(recipe -> id.equals(recipe.id)).findFirst()
                .orElseThrow(() -> new IllegalStateException("Missing Flow Hive recipe " + id));
    }

    private static Path recipePath(Path pack, ResourceLocation id) {
        return pack.resolve("data").resolve(id.getResourceDomain()).resolve("recipe").resolve(id.getResourcePath() + ".json");
    }

    private static byte[] recipe(String batch, int amount) {
        return ("{\"type\":\"resourcefulbees:flow_hive\",\"bees\":[\"minecraft:bee\",\"resourcefulbees:coal_bee\"],"
                + "\"fluid\":{\"id\":\"" + HONEY + "\",\"amount\":" + amount + ",\"components\":{\"" + CUSTOM_DATA
                + "\":\"{batch:" + batch + ",serial:" + SERIAL + "L}\"}}}\n").getBytes(StandardCharsets.UTF_8);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
