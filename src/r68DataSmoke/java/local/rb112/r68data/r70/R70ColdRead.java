package local.rb112.r68data.r70;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.data.RecipeItemTags;
import com.teamresourceful.resourcefulbees.flowhive.FlowHiveRecipes;
import com.teamresourceful.resourcefulbees.flowhive.TileFlowHive;
import com.teamresourceful.resourcefulbees.registry.HoneyContent;
import net.minecraft.advancements.Advancement;
import net.minecraft.entity.Entity;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.CraftingManager;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fluids.FluidStack;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.UUID;

/** Observes only native data already deserialized by a fresh Forge JVM. */
public final class R70ColdRead {
    private static final ResourceLocation HONEY = id("honey_fluid_source"), RECIPE = id("waxed_planks"),
            UNLOCK = id("recipes/building_blocks/waxed_planks"), WAX = new ResourceLocation("c", "wax"),
            OTHER_WAX = new ResourceLocation("minecraft", "wax"), FFD_BEE = new ResourceLocation("farmers_future_delight", "bee");
    private static final long SERIAL = 9007199254740993L;

    private R70ColdRead() {}

    public static JsonObject observe(WorldServer world, EntityPlayerMP player, JsonObject writer) throws Exception {
        check(world.isCallingFromMinecraftThread() && !world.isRemote && player.world == world
                && text(writer, "player_uuid").equals(player.getUniqueID().toString()), "Wrong saved server/player");
        JsonArray pos = writer.getAsJsonArray("flow_pos");
        BlockPos at = new BlockPos(pos.get(0).getAsInt(), pos.get(1).getAsInt(), pos.get(2).getAsInt());
        if (!world.isBlockLoaded(at)) return null;
        JsonObject oldExpected = writer.getAsJsonObject("old_villager"), freshExpected = writer.getAsJsonObject("fresh_villager");
        Entity old = byUuid(world, oldExpected), fresh = byUuid(world, freshExpected);
        if (old == null || fresh == null) return null; // The original villagers may not have been loaded yet.
        check(old != fresh && old instanceof EntityVillager && fresh instanceof EntityVillager, "Wrong saved merchant entities");
        TileEntity tile = world.getTileEntity(at);
        check(tile instanceof TileFlowHive && !tile.isInvalid(), "Missing the saved native Flow Hive tile");
        TileFlowHive hive = (TileFlowHive) tile;
        FluidStack loaded = hive.tank().drain(Integer.MAX_VALUE, false);
        JsonObject stored = fluid(loaded);
        JsonObject published = fluid(FlowHiveRecipes.output(FFD_BEE));
        check(loaded.isFluidStackIdentical(FlowHiveRecipes.output(id("coal_bee"))), "World-startup coal recipe does not match the saved fluid");
        NBTTagCompound saved = hive.writeToNBT(new NBTTagCompound());
        check(saved.hasKey("Nectar", NBT.TAG_COMPOUND), "Expected loaded Flow Hive to serialize Nectar");
        NBTTagCompound nectar = saved.getCompoundTag("Nectar");
        check(nectar.equals(loaded.writeToNBT(new NBTTagCompound())), "Native Nectar differs from the loaded tank");
        stored.add("pos", R70Phase.position(at));
        stored.addProperty("nbt_matches_tank", true);

        IRecipe recipe = CraftingManager.getRecipe(RECIPE);
        Advancement unlock = world.getAdvancementManager().getAdvancement(UNLOCK);
        boolean recipeBook = recipe != null && player.getRecipeBook().isUnlocked(recipe);
        boolean advancement = unlock != null && player.getAdvancements().getProgress(unlock).isDone();
        boolean charcoal = RecipeItemTags.matchesActive(WAX, new ItemStack(Items.COAL, 1, 1));
        boolean coal = RecipeItemTags.matchesActive(WAX, new ItemStack(Items.COAL, 1, 0));
        boolean stick = RecipeItemTags.matchesActive(WAX, new ItemStack(Items.STICK));
        boolean otherStick = RecipeItemTags.matchesActive(OTHER_WAX, new ItemStack(Items.STICK));
        check(recipeBook && advancement && charcoal && !coal && !stick && otherStick, "Expected persisted recipe book, advancement, and startup tags");
        JsonObject progress = new JsonObject();
        progress.addProperty("player_uuid", player.getUniqueID().toString());
        progress.addProperty("recipe_book", recipeBook);
        progress.addProperty("advancement_done", advancement);
        progress.addProperty("charcoal_in_c_wax", charcoal);
        progress.addProperty("coal_in_c_wax", coal);
        progress.addProperty("stick_in_c_wax", stick);
        progress.addProperty("stick_in_minecraft_wax", otherStick);

        JsonObject out = new JsonObject();
        out.add("player", progress);
        out.add("loaded_flow", stored);
        out.add("startup_flow", published);
        out.add("old_villager", quote((EntityVillager) old, oldExpected));
        out.add("fresh_villager", quote((EntityVillager) fresh, freshExpected));
        return out;
    }

    private static JsonObject fluid(FluidStack stack) {
        check(stack != null && stack.getFluid() == HoneyContent.fromUpstream(HONEY) && stack.amount == 431
                && stack.tag != null && stack.tag.hasKey("minecraft:custom_data", NBT.TAG_COMPOUND), "Missing gold Flow Hive stack");
        NBTTagCompound data = stack.tag.getCompoundTag("minecraft:custom_data");
        check("gold".equals(data.getString("batch")) && data.hasKey("serial", NBT.TAG_LONG) && data.getLong("serial") == SERIAL,
                "Reopened Flow Hive lost exact typed batch custom data");
        JsonObject row = new JsonObject();
        row.addProperty("amount", stack.amount);
        row.addProperty("batch", data.getString("batch"));
        row.addProperty("serial", data.getLong("serial"));
        row.addProperty("serial_type", "TAG_Long");
        row.addProperty("fluid", stack.getFluid().getName());
        return row;
    }

    private static Entity byUuid(WorldServer world, JsonObject writer) {
        return world.getEntityFromUuid(UUID.fromString(text(writer, "uuid")));
    }

    private static JsonObject quote(EntityVillager villager, JsonObject expected) throws Exception {
        check(villager.isEntityAlive() && villager.getCustomer() == null, "Reader requires an unchanged loaded villager");
        NBTTagCompound saved = new NBTTagCompound();
        villager.writeEntityToNBT(saved); // Read its native serialized Offers without calling getRecipes or generating a quote.
        check(saved.hasKey("Offers", NBT.TAG_COMPOUND), "Missing original loaded offers for " + villager.getUniqueID());
        NBTTagCompound ledger = saved.getCompoundTag("Offers");
        NBTTagList recipes = ledger.getTagList("Recipes", NBT.TAG_COMPOUND);
        check(recipes.tagCount() == 1, "Cold merchant offer count differs");
        NBTTagCompound recipe = recipes.getCompoundTagAt(0);
        NBTTagCompound data = recipe.getCompoundTag(FFDModernMerchantRecipe.DATA_TAG);
        JsonObject row = new JsonObject();
        row.addProperty("uuid", villager.getUniqueID().toString());
        row.addProperty("profession", saved.getString("ProfessionName"));
        row.addProperty("career_level", saved.getInteger("CareerLevel"));
        row.addProperty("ffd_level", FFDVillagerRestocking.getLevel(villager));
        row.addProperty("experience", FFDVillagerRestocking.getExperience(villager));
        row.addProperty("offer_count", recipes.tagCount());
        stack(row, recipe, "buy", "buy");
        stack(row, recipe, "buyB", "buy_b");
        stack(row, recipe, "sell", "sell");
        row.addProperty("uses", recipe.getInteger("uses"));
        row.addProperty("max_uses", recipe.getInteger("maxUses"));
        row.addProperty("offer_xp", data.getInteger("experience"));
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(ledger.toString().getBytes(StandardCharsets.UTF_8));
        StringBuilder sha = new StringBuilder();
        for (byte b : digest) sha.append(Character.forDigit((b >> 4) & 15, 16)).append(Character.forDigit(b & 15, 16));
        row.addProperty("offers_snbt_sha256", sha.toString());
        for (Map.Entry<String, JsonElement> entry : row.entrySet()) {
            check(entry.getValue().equals(expected.get(entry.getKey())), "Cold merchant changed " + entry.getKey() + ": " + row);
        }
        return row;
    }

    private static void stack(JsonObject row, NBTTagCompound offer, String field, String key) {
        NBTTagCompound item = offer.getCompoundTag(field);
        check(item.hasKey("id", NBT.TAG_STRING) && item.hasKey("Count", NBT.TAG_BYTE), "Missing native quote item " + field);
        row.addProperty(key, item.getString("id"));
        row.addProperty(key + "_count", item.getByte("Count"));
    }

    private static ResourceLocation id(String path) { return new ResourceLocation("resourcefulbees", path); }

    private static String text(JsonObject raw, String key) { return raw.get(key).getAsString(); }

    private static void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("[R70 Anvil] " + message);
    }
}
