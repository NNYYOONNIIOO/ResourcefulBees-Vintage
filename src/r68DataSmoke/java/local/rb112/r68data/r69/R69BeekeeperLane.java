package local.rb112.r68data.r69;

import com.google.gson.JsonObject;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.Constants.NBT;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.VillagerProfession;
import xy177.farmersfuturedelight.common.FFDConfig;
import xy177.farmersfuturedelight.common.registry.FFDModernMerchantRecipe;
import xy177.farmersfuturedelight.common.registry.FFDVillagerRestocking;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;

import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

/** Live Forge offers across the caller's two native reloads; does not own the shared player or clock. */
public final class R69BeekeeperLane {
    private static final ResourceLocation PROFESSION = new ResourceLocation("resourcefulbees", "beekeeper");
    private static final ResourceLocation CURRENCY = new ResourceLocation("resourcefulbees", "gold_rose_bush");
    private static final String SET = "data/resourcefulbees/trade_set/beekeeper/level_1.json";
    private static final String DEFINITION = "data/r69_fixture/villager_trade/paper.json";
    private static final byte[] SET_BYTES = bytes("{\"trades\":\"r69_fixture:paper\",\"amount\":1}");
    private static final String TERMS = "{\"wants\":{\"id\":\"resourcefulbees:gold_rose_bush\",\"count\":2},"
            + "\"additional_wants\":{\"id\":\"minecraft:bucket\"},\"max_uses\":6,\"xp\":3,\"gives\":";
    private static final byte[] OBJECT = bytes(TERMS + "{\"id\":\"minecraft:paper\",\"count\":2}}");
    private static final byte[] SHORTHAND = bytes(TERMS + "\"minecraft:paper\"}");
    private static final int CONTROL = 11, END = 60;

    private final WorldServer world;
    private final World view;
    private final BlockPos anchor;
    private final Path pack;
    private final VillagerProfession profession;
    private final Item currency;
    private final long start;
    private final EntityVillager old;
    private final NBTTagCompound oldOffers;
    private final JsonObject result = new JsonObject();
    private EntityVillager control;
    private NBTTagCompound controlOffers;
    private int lastOffset;

    public static void writeFixtures(Path pack) throws Exception {
        writeNew(pack.resolve(SET), SET_BYTES);
        writeNew(pack.resolve(DEFINITION), OBJECT);
    }

    public R69BeekeeperLane(WorldServer world, EntityPlayerMP player, BlockPos base, Path pack) throws Exception {
        this.world = world;
        this.view = world;
        this.pack = pack;
        start = view.getTotalWorldTime();
        require(player.world == world && !view.isRemote && FFDConfig.modernVillagerSystem, "Expected the shared server with FFD modern trades");
        profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(PROFESSION);
        currency = ForgeRegistries.ITEMS.getValue(CURRENCY);
        require(profession != null && PROFESSION.equals(profession.getRegistryName())
                && currency != null && CURRENCY.equals(currency.getRegistryName()), "Missing native beekeeper or gold rose bush");
        // R67 uses loaded air high above the world to isolate witnesses from workstations.
        // Keep FFD's possible sale XP orb horizontally clear of the wax pickup site as well.
        anchor = new BlockPos(base.getX(), view.getActualHeight() - 8, base.getZ());
        double dx = player.posX - (anchor.getX() + 0.5), dz = player.posZ - (anchor.getZ() + 0.5);
        require(dx * dx + dz * dz >= 16 * 16, "Beekeeper site is too close to the shared player");

        result.addProperty("schema", 1);
        JsonObject fixture = new JsonObject();
        fixture.addProperty("trade_set_sha256", digest(readFixture(SET, SET_BYTES)));
        fixture.addProperty("definition", DEFINITION);
        fixture.addProperty("object_sha256", digest(readFixture(DEFINITION, OBJECT)));
        result.add("fixture", fixture);

        old = spawn(0);
        MerchantRecipe match = matchPayment(old);
        NBTTagCompound unused = matchedSave(old, match);
        row(old, unused, 0, 2, 0, 0);
        // The transformed stock method consumes one use and adds FFD merchant XP. No customer,
        // player inventory, slot callback, or direct counter write participates in this sale hook.
        old.useRecipe(match);
        NBTTagCompound used = savedVillager(old);
        oldOffers = offers(used).copy();
        NBTTagCompound expectedUsed = offers(unused).copy();
        singleRecipe(expectedUsed).setInteger("uses", 1); // Only a detached expectation.
        require(expectedUsed.equals(oldOffers), "The native sale did not consume exactly one offer use");
        result.add("old_before_second_reload", row(old, used, 0, 2, 1, 3));

        Files.write(pack.resolve(DEFINITION), SHORTHAND, WRITE, TRUNCATE_EXISTING);
        fixture.addProperty("shorthand_sha256", digest(readFixture(DEFINITION, SHORTHAND)));
    }

    public void tick(int offset) throws Exception {
        require(offset == lastOffset + 1 && offset <= END && view.getTotalWorldTime() == start + offset,
                "Wrong native beekeeper tick +" + offset);
        NBTTagCompound oldNow = savedVillager(old);
        require(oldOffers.equals(offers(oldNow)), "Used offer changed at +" + offset);
        if (control != null) {
            require(controlOffers.equals(offers(savedVillager(control))), "Pre-reload control offer changed at +" + offset);
        }
        if (offset == CONTROL || offset == END) {
            readFixture(SET, SET_BYTES);
            readFixture(DEFINITION, SHORTHAND);
        }
        if (offset == CONTROL) {
            control = spawn(1);
            NBTTagCompound saved = matchedSave(control, matchPayment(control));
            controlOffers = offers(saved).copy();
            NBTTagCompound expectedUnused = oldOffers.copy();
            singleRecipe(expectedUnused).setInteger("uses", 0);
            require(expectedUnused.equals(controlOffers), "Writing shorthand changed the published offer before reload");
            result.add("control_before_second_reload", row(control, saved, CONTROL, 2, 0, 0));
        } else if (offset == END) {
            require(control != null, "Missing pre-reload control");
            EntityVillager fresh = spawn(2);
            NBTTagCompound saved = matchedSave(fresh, matchPayment(fresh));
            NBTTagCompound expectedShorthand = controlOffers.copy();
            singleRecipe(expectedShorthand).getCompoundTag("sell").setByte("Count", (byte) 1);
            require(expectedShorthand.equals(offers(saved)), "The second reload did not change only the fresh result count");
            result.add("fresh_after_second_reload", row(fresh, saved, END, 1, 0, 0));
            NBTTagCompound checkedAgain = matchedSave(old, matchPayment(old));
            require(oldOffers.equals(offers(checkedAgain)), "Used offer changed when queried after the second reload");
            result.add("old_at_end", row(old, checkedAgain, END, 2, 1, 3));
        }
        lastOffset = offset;
    }

    public JsonObject evidence() throws Exception {
        require(lastOffset == END, "Incomplete two-reload beekeeper witness");
        return result;
    }

    private EntityVillager spawn(int index) {
        BlockPos spot = anchor.add(index * 3, 0, 0);
        require(view.isBlockLoaded(spot) && view.isAirBlock(spot) && view.isAirBlock(spot.up()),
                "Beekeeper site is not empty loaded air: " + spot);
        EntityVillager villager = new EntityVillager(view);
        Entity entity = villager;
        EntityLiving living = villager;
        living.setNoAI(true);
        living.enablePersistence();
        entity.setNoGravity(true);
        entity.setEntityInvulnerable(true);
        entity.setLocationAndAngles(spot.getX() + 0.5, spot.getY(), spot.getZ() + 0.5, 0, 0);
        villager.setProfession(profession);
        require(view.spawnEntity(entity) && !savedVillager(villager).hasKey("Offers"), "Fresh beekeeper spawned with offers");
        return villager;
    }

    private MerchantRecipe matchPayment(EntityVillager villager) {
        MerchantRecipeList list = villager.getRecipes(null);
        require(list != null && list.size() == 1, "Expected one native apprentice offer");
        ItemStack roses = new ItemStack(currency, 2), bucket = new ItemStack(Items.BUCKET);
        MerchantRecipe match = list.canRecipeBeUsed(roses, bucket, 0);
        require(match == list.get(0) && match instanceof FFDModernMerchantRecipe && !match.isRecipeDisabled()
                && list.canRecipeBeUsed(roses, ItemStack.EMPTY, 0) == null
                && list.canRecipeBeUsed(new ItemStack(currency), bucket, 0) == null, "Wrong native two-slot FFD offer lookup");
        return match;
    }

    private NBTTagCompound matchedSave(EntityVillager villager, MerchantRecipe match) {
        NBTTagCompound saved = savedVillager(villager);
        require(singleRecipe(offers(saved)).equals(match.writeToTags()), "Matched recipe is not the real saved offer");
        return saved;
    }

    private NBTTagCompound savedVillager(EntityVillager villager) {
        Entity entity = villager;
        require(!entity.isDead && world.getEntityFromUuid(entity.getUniqueID()) == entity && villager.getCustomer() == null,
                "Missing original world entity or unexpected merchant customer: " + entity.getUniqueID());
        NBTTagCompound saved = new NBTTagCompound();
        villager.writeEntityToNBT(saved);
        require(PROFESSION.toString().equals(saved.getString("ProfessionName")), "Saved profession is not the beekeeper");
        return saved;
    }

    private JsonObject row(EntityVillager villager, NBTTagCompound saved, int offset, int sellCount, int uses, int experience) throws Exception {
        NBTTagCompound ledger = offers(saved), offer = singleRecipe(ledger);
        NBTTagCompound buy = offer.getCompoundTag("buy"), buyB = offer.getCompoundTag("buyB"), sell = offer.getCompoundTag("sell");
        NBTTagCompound ffd = offer.getCompoundTag(FFDModernMerchantRecipe.DATA_TAG);
        int level = FFDVillagerRestocking.getLevel(villager), xp = FFDVillagerRestocking.getExperience(villager);
        require(saved.getInteger("CareerLevel") == 1 && level == 1 && xp == experience,
                "Wrong native apprentice level or experience at +" + offset);
        require(CURRENCY.toString().equals(buy.getString("id")) && buy.getByte("Count") == 2
                && "minecraft:bucket".equals(buyB.getString("id")) && buyB.getByte("Count") == 1
                && "minecraft:paper".equals(sell.getString("id")) && sell.getByte("Count") == sellCount
                && offer.hasKey("uses", NBT.TAG_INT) && offer.getInteger("uses") == uses
                && offer.getInteger("maxUses") == 6 && ffd.getInteger("experience") == 3,
                "Wrong native paper ledger at +" + offset + ": " + offer);
        Entity entity = villager;
        JsonObject row = new JsonObject();
        row.addProperty("offset", offset);
        row.addProperty("world_tick", view.getTotalWorldTime());
        row.addProperty("uuid", entity.getUniqueID().toString());
        row.addProperty("entity_id", entity.getEntityId());
        row.addProperty("profession", saved.getString("ProfessionName"));
        row.addProperty("career_level", saved.getInteger("CareerLevel"));
        row.addProperty("ffd_level", level);
        row.addProperty("experience", xp);
        row.addProperty("offer_count", ledger.getTagList("Recipes", NBT.TAG_COMPOUND).tagCount());
        row.addProperty("buy", buy.getString("id"));
        row.addProperty("buy_count", buy.getByte("Count"));
        row.addProperty("buy_b", buyB.getString("id"));
        row.addProperty("buy_b_count", buyB.getByte("Count"));
        row.addProperty("sell", sell.getString("id"));
        row.addProperty("sell_count", sell.getByte("Count"));
        row.addProperty("uses", offer.getInteger("uses"));
        row.addProperty("max_uses", offer.getInteger("maxUses"));
        row.addProperty("offer_xp", ffd.getInteger("experience"));
        row.addProperty("offers_snbt_sha256", digest(ledger.toString().getBytes(StandardCharsets.UTF_8)));
        return row;
    }

    private static NBTTagCompound offers(NBTTagCompound saved) {
        require(saved.hasKey("Offers", NBT.TAG_COMPOUND), "Missing serialized native Offers");
        return saved.getCompoundTag("Offers");
    }

    private static NBTTagCompound singleRecipe(NBTTagCompound offers) {
        NBTTagList recipes = offers.getTagList("Recipes", NBT.TAG_COMPOUND);
        require(recipes.tagCount() == 1, "Expected one serialized native offer, got " + recipes.tagCount());
        return recipes.getCompoundTagAt(0);
    }

    private byte[] readFixture(String name, byte[] expected) throws IOException {
        byte[] found = Files.readAllBytes(pack.resolve(name));
        require(Arrays.equals(found, expected), "Unexpected beekeeper fixture bytes: " + name);
        return found;
    }

    private static byte[] bytes(String json) {
        return (json + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static void writeNew(Path file, byte[] bytes) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, bytes, CREATE_NEW, WRITE);
    }

    private static String digest(byte[] bytes) throws Exception {
        StringBuilder hex = new StringBuilder(64);
        for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
