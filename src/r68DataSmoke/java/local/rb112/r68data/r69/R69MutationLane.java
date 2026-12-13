package local.rb112.r68data.r69;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.teamresourceful.resourcefulbees.item.ItemPollen;
import com.teamresourceful.resourcefulbees.mutation.MutationRecipes;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Observes the shared stock reloads without publishing recipes or changing the world. */
public final class R69MutationLane {
    private static final ResourceLocation RECIPE = new ResourceLocation("orchard:alchemy/deep/frost");
    private static final ResourceLocation POLLEN = new ResourceLocation("resourcefulbees:pollen");
    private static final int BASE_RGB = 0x112233;
    private static final int TOP_RGB = 0xFF66FF;
    private static final int RECHECK_OFFSET = 24;

    private final WorldServer world;
    private final MutationRecipes.Recipe first;
    private final JsonArray samples = new JsonArray();
    private boolean secondReloadRepublished;

    public static void writeFixtures(Path pack) throws Exception {
        require(MutationRecipes.get(RECIPE) == null, "Mutation fixture already published before stock /reload");
        Path file = pack.resolve("data/orchard/recipe/alchemy/deep/frost.json");
        Files.createDirectories(file.getParent());
        Files.write(file, ("{\"type\":\"resourcefulbees:mutation\","
                + "\"pollenBaseColor\":{\"r\":17,\"g\":34,\"b\":51,\"a\":0},\"pollenTopColor\":{\"g\":102},"
                + "\"mutations\":[{\"input\":{\"type\":\"block\",\"block\":{\"id\":\"stone\"}},"
                + "\"outputs\":[{\"type\":\"block\",\"block\":{\"id\":\"ice\"}}]}]}\n")
                .getBytes(StandardCharsets.UTF_8), StandardOpenOption.CREATE_NEW);
    }

    public R69MutationLane(WorldServer world, EntityPlayerMP player, BlockPos base) throws Exception {
        require(player.getServerWorld() == world, "Mutation witness is not in the player's server world");
        this.world = world;
        first = published();
        samples.add(sample(first, 0));
    }

    public void tick(int offset) throws Exception {
        if (offset != RECHECK_OFFSET) return;
        MutationRecipes.Recipe current = published();
        require(current != first, "Second stock /reload did not republish " + RECIPE);
        samples.add(sample(current, offset));
        secondReloadRepublished = true;
    }

    public JsonObject evidence() throws Exception {
        require(secondReloadRepublished && samples.size() == 2, "Missing +24 mutation reload witness");
        JsonObject result = new JsonObject();
        result.addProperty("recipe_id", first.id.toString());
        result.addProperty("pollen_item_id", ApiaryContent.POLLEN.getRegistryName().toString());
        result.add("samples", samples);
        result.addProperty("second_reload_republished", secondReloadRepublished);
        return result;
    }

    private static MutationRecipes.Recipe published() {
        MutationRecipes.Recipe recipe = MutationRecipes.get(RECIPE);
        require(recipe != null && RECIPE.equals(recipe.id) && recipe.active(), "Missing active mutation recipe " + RECIPE);
        require(recipe.baseColor == BASE_RGB && recipe.topColor == TOP_RGB,
                "Wrong published pollen colors: " + rgb(recipe.baseColor, recipe.topColor));
        return recipe;
    }

    private JsonObject sample(MutationRecipes.Recipe recipe, int offset) {
        ItemStack stack = ItemPollen.create(recipe);
        require(!stack.isEmpty() && stack.getCount() == 1 && stack.getItem() == ApiaryContent.POLLEN
                && stack.getItem() == ForgeRegistries.ITEMS.getValue(POLLEN)
                && POLLEN.equals(stack.getItem().getRegistryName()), "Expected a registered pollen stack at +" + offset);
        NBTTagCompound nbt = stack.getSubCompound("PollenRecipe");
        require(nbt != null && nbt.hasKey("Id", Constants.NBT.TAG_STRING)
                && nbt.hasKey("BaseColor", Constants.NBT.TAG_INT) && nbt.hasKey("TopColor", Constants.NBT.TAG_INT),
                "Missing typed PollenRecipe NBT at +" + offset + ": " + nbt);
        String id = nbt.getString("Id");
        int storedBase = nbt.getInteger("BaseColor"), storedTop = nbt.getInteger("TopColor");
        require(recipe.id.toString().equals(id) && storedBase == BASE_RGB && storedTop == TOP_RGB,
                "Wrong PollenRecipe NBT at +" + offset + ": " + nbt);
        require(ItemPollen.recipe(stack) == recipe, "Pollen stack did not resolve the published recipe at +" + offset);
        int base = ItemPollen.color(stack, 0), top = ItemPollen.color(stack, 1);
        require(base == BASE_RGB && top == TOP_RGB, "Wrong pollen stack tint at +" + offset + ": " + rgb(base, top));

        JsonObject stored = new JsonObject();
        stored.addProperty("Id", id);
        stored.addProperty("BaseColor", storedBase);
        stored.addProperty("TopColor", storedTop);
        JsonObject row = new JsonObject();
        row.addProperty("offset", offset);
        row.addProperty("world_tick", world.getTotalWorldTime());
        row.addProperty("active", recipe.active());
        row.add("recipe_rgb", rgb(recipe.baseColor, recipe.topColor));
        row.add("pollen_nbt", stored);
        row.add("pollen_rgb", rgb(base, top));
        return row;
    }

    private static JsonObject rgb(int base, int top) {
        JsonObject result = new JsonObject();
        result.addProperty("base", base);
        result.addProperty("top", top);
        return result;
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }
}
