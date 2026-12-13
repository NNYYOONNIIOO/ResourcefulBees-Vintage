package local.rb112.r71;

import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.entity.EntityThrownPollen;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityThrowable;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.entity.ProjectileImpactEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** The server moves the pollen and performs the mutation; this lane observes the collision and chest. */
public final class R71MutationLane {
    private static final ResourceLocation SEEDED = new ResourceLocation("r71_mutation:chest/seeded");
    private static final ResourceLocation UNSEEDED = new ResourceLocation("r71_mutation:chest/unseeded");
    private static final String TABLE = "minecraft:chests/simple_dungeon";
    private static final String SEED_TAG = "LootTableSeed";
    private static final long SEED = 9007199254740993L;
    private static final int LAST_OFFSET = 120;

    private final World world;
    private final Shot seeded;
    private final Shot unseeded;
    private boolean listening;

    public static void writeFixtures(Path pack) throws Exception {
        require(MutationRecipes.get(SEEDED) == null && MutationRecipes.get(UNSEEDED) == null,
                "R71 mutation fixtures already published before /reload");
        Path dir = pack.resolve("data/r71_mutation/recipe/chest");
        Path positive = dir.resolve("seeded.json"), control = dir.resolve("unseeded.json");
        require(Files.notExists(positive) && Files.notExists(control), "R71 mutation fixture path already exists");
        Files.createDirectories(dir);
        writeFixture(positive, ",\"seed\":" + SEED);
        writeFixture(control, "");
    }

    private static void writeFixture(Path file, String seedField) throws Exception {
        String json = "{\"type\":\"resourcefulbees:mutation\",\"mutations\":[{"
                + "\"input\":{\"type\":\"block\",\"block\":{\"id\":\"stone\"}},"
                + "\"outputs\":[{\"type\":\"block\",\"block\":{\"id\":\"chest\","
                + "\"components\":{\"minecraft:container_loot\":{\"loot_table\":\"" + TABLE + "\"" + seedField
                + "}}}}]}]}\n";
        Files.write(file, json.getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    public R71MutationLane(WorldServer world, EntityPlayerMP player, BlockPos site) throws Exception {
        require(player.getServerWorld() == world, "R71 mutation lane is not in the player's server world");
        this.world = world;
        seeded = new Shot(SEEDED, site.add(-3, 0, -3), SEED);
        unseeded = new Shot(UNSEEDED, site.add(3, 0, 3), 0L);
    }

    public void tick(int offset) throws Exception {
        try {
            if (offset == 1) {
                checkColumn(seeded);
                checkColumn(unseeded);
                listening = true;
                MinecraftForge.EVENT_BUS.register(this);
                launch(seeded);
                launch(unseeded);
            } else if (listening) {
                observe(seeded, offset);
                observe(unseeded, offset);
                if ((seeded.chest != null && unseeded.chest != null) || offset >= LAST_OFFSET) stopListening();
            }
        } catch (RuntimeException | Error failure) {
            stopListening();
            throw failure;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onProjectileImpact(ProjectileImpactEvent.Throwable event) {
        Entity projectile = event.getThrowable();
        if (projectile.world != world) return;
        Shot shot = projectile == seeded.projectile ? seeded : projectile == unseeded.projectile ? unseeded : null;
        if (shot == null) return;
        shot.impact = event.getRayTraceResult();
        shot.impactCount++;
        shot.projectileTicks = projectile.ticksExisted;
        shot.hitStone = world.isBlockLoaded(shot.pos)
                && Blocks.STONE.getDefaultState().equals(world.getBlockState(shot.pos));
    }

    private void stopListening() {
        if (!listening) return;
        listening = false;
        MinecraftForge.EVENT_BUS.unregister(this);
    }

    private void checkColumn(Shot shot) {
        for (int y = 0; y <= 4; y++) {
            BlockPos at = shot.pos.up(y);
            require(world.isBlockLoaded(at) && world.isAirBlock(at), "Need a loaded air column for R71 pollen at " + at);
        }
        require(world.getEntitiesWithinAABB(Entity.class, new AxisAlignedBB(shot.pos).expand(0, 4, 0),
                entity -> entity instanceof EntityPlayerMP || entity.canBeCollidedWith()).isEmpty(),
                "R71 pollen column is occupied at " + shot.pos);
    }

    private void launch(Shot shot) {
        require(world.setBlockState(shot.pos, Blocks.STONE.getDefaultState(), 3)
                && Blocks.STONE.getDefaultState().equals(world.getBlockState(shot.pos)), "Could not place R71 stone at " + shot.pos);
        EntityThrownPollen pollen = new EntityThrownPollen(world);
        pollen.setPollen(ItemPollen.create(shot.recipe));
        require(ItemPollen.recipe(pollen.pollen()) == shot.recipe, "Pollen does not carry " + shot.recipe.id);
        EntityThrowable throwable = pollen;
        shot.projectile = throwable;
        shot.projectile.setPosition(shot.pos.getX() + .5, shot.pos.getY() + 3.5, shot.pos.getZ() + .5);
        throwable.shoot(0, -1, 0, .8F, 0F);
        require(world.spawnEntity(shot.projectile), "Could not spawn R71 pollen for " + shot.recipe.id);
    }

    private void observe(Shot shot, int offset) {
        if (shot.chest != null) return;
        RayTraceResult hit = shot.impact;
        if (hit == null) {
            require(!shot.projectile.isDead && world.isBlockLoaded(shot.pos)
                    && Blocks.STONE.getDefaultState().equals(world.getBlockState(shot.pos)),
                    "R71 stone or pollen disappeared without a stock impact for " + shot.recipe.id);
            return;
        }
        require(shot.impactCount == 1 && shot.projectileTicks > 0 && hit.typeOfHit == RayTraceResult.Type.BLOCK
                && hit.sideHit == EnumFacing.UP && shot.pos.equals(hit.getBlockPos()) && shot.hitStone,
                "Wrong stock impact for " + shot.recipe.id + ": " + hit);
        require(shot.projectile.isDead, "R71 pollen survived the block impact for " + shot.recipe.id);
        shot.chest = chestAt(shot.pos);
        shot.impactOffset = offset;
    }

    private TileEntity chestAt(BlockPos pos) {
        require(world.isBlockLoaded(pos) && world.getBlockState(pos).getBlock() == Blocks.CHEST,
                "No live vanilla chest at R71 target " + pos);
        TileEntity tile = world.getTileEntity(pos);
        require(tile instanceof TileEntityChest && !tile.isInvalid(), "No native chest tile at R71 target " + pos);
        return tile;
    }

    public JsonObject evidence() throws Exception {
        stopListening();
        JsonObject result = new JsonObject();
        result.addProperty("trigger", "entity_thrown_pollen_block_impact");
        result.add("seeded", sample(seeded));
        result.add("unseeded", sample(unseeded));
        return result;
    }

    private JsonObject sample(Shot shot) {
        require(shot.chest != null, "No stock block impact and chest observed for " + shot.recipe.id
                + " (projectile age: " + (shot.projectile == null ? "not launched" : Integer.toString(shot.projectile.ticksExisted))
                + "; if zero, check the loaded entity-tick area)");
        require(MutationRecipes.get(shot.recipe.id) == shot.recipe, "R71 recipe was republished: " + shot.recipe.id);
        require(chestAt(shot.pos) == shot.chest, "R71 mutation chest was replaced at " + shot.pos);
        NBTTagCompound written = shot.chest.writeToNBT(new NBTTagCompound());
        checkLoot(shot, written, "live write");
        // Read the genuine tile's tag via the native tile factory, without inserting the copy into the world.
        TileEntity decoded = TileEntity.create(world, written.copy());
        require(decoded instanceof TileEntityChest && decoded != shot.chest && shot.pos.equals(decoded.getPos()),
                "R71 chest could not be read by the native tile factory for " + shot.recipe.id);
        NBTTagCompound rewritten = decoded.writeToNBT(new NBTTagCompound());
        checkLoot(shot, rewritten, "round trip");

        JsonObject result = new JsonObject();
        result.addProperty("recipe_id", shot.recipe.id.toString());
        result.addProperty("impact_offset", shot.impactOffset);
        result.addProperty("projectile_ticks", shot.projectileTicks);
        result.addProperty("loot_table", written.getString("LootTable"));
        result.addProperty("loot_table_seed_present", written.hasKey(SEED_TAG));
        result.addProperty("loot_table_seed", Long.toString(written.getLong(SEED_TAG)));
        result.addProperty("round_trip_loot_table_seed_present", rewritten.hasKey(SEED_TAG));
        result.addProperty("round_trip_loot_table_seed", Long.toString(rewritten.getLong(SEED_TAG)));
        return result;
    }

    private static void checkLoot(Shot shot, NBTTagCompound tag, String phase) {
        boolean hasSeed = tag.hasKey(SEED_TAG);
        require(tag.hasKey("LootTable", Constants.NBT.TAG_STRING) && TABLE.equals(tag.getString("LootTable"))
                && hasSeed == (shot.expectedSeed != 0L) && (!hasSeed || tag.hasKey(SEED_TAG, Constants.NBT.TAG_LONG))
                && tag.getLong(SEED_TAG) == shot.expectedSeed, "Wrong R71 chest data for " + shot.recipe.id + " (" + phase + "): " + tag);
    }

    private static final class Shot {
        final MutationRecipes.Recipe recipe;
        final BlockPos pos;
        final long expectedSeed;
        Entity projectile;
        RayTraceResult impact;
        int impactCount;
        int projectileTicks;
        int impactOffset;
        boolean hitStone;
        TileEntity chest;

        Shot(ResourceLocation id, BlockPos pos, long expectedSeed) {
            recipe = MutationRecipes.get(id);
            require(recipe != null && recipe.active() && id.equals(recipe.id), "Missing active R71 mutation recipe after /reload: " + id);
            this.pos = pos;
            this.expectedSeed = expectedSeed;
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
