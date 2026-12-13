package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.EnumHand;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants.NBT;
import org.junit.BeforeClass;
import org.junit.Test;

import javax.annotation.Nullable;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Exercises the real feeding and entity NBT paths without launching a world or writing a save. */
public class BeeFeedCountNbtTest {
    private static final String BREEDING = "resourcefulbees:breeding/v1";
    private static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "feed_count_nbt_test");
    private static BundledDefaults defaults;

    private final World world = new TestWorld();

    @BeforeClass
    public static void bootstrap() throws IOException {
        Bootstrap.register();
        defaults = BundledDefaults.load(true, true);
    }

    @Test
    public void preservesFeedAndLoveWithOmittedBreedingSection() throws IOException {
        BeeDefinition definition = definition(null);
        assertEquals(0, definition.feedAmount());
        assertFedAdultRoundTrips(definition);
    }

    @Test
    public void preservesFeedAndLoveWithExplicitEmptyBreedingSection() throws IOException {
        BeeDefinition definition = definition(new JsonObject());
        assertEquals(1, definition.feedAmount());
        assertFedAdultRoundTrips(definition);
    }

    @Test
    public void loweringTheThresholdKeepsSavedProgressWithoutStartingLove() throws IOException {
        JsonObject breeding = new JsonObject();
        breeding.addProperty("feedAmount", 3);
        TestBee bee = new TestBee(world, definition(breeding));
        TestPlayer player = new TestPlayer(world);
        feedPoppy(bee, player);
        feedPoppy(bee, player);
        NBTTagCompound saved = save(bee);
        assertBreedingState(saved, 2, 0, 0);

        TestBee restored = restore(definition(new JsonObject()), saved);
        assertFalse(restored.isInLove());
        assertBreedingState(save(restored), 2, 0, 0);
    }

    @Test
    public void missingLegacyFeedCountRestoresZeroAndKeepsAge() throws IOException {
        BeeDefinition definition = definition(new JsonObject());
        TestBee bee = new TestBee(world, definition);
        bee.setGrowingAge(6000);
        NBTTagCompound legacy = save(bee);
        legacy.removeTag("FeedCount");
        assertBreedingState(save(restore(definition, legacy)), 0, 6000, 0);
    }

    @Test
    public void malformedNegativeFeedCountStillRestoresZero() throws IOException {
        BeeDefinition definition = definition(new JsonObject());
        NBTTagCompound malformed = save(new TestBee(world, definition));
        malformed.setInteger("FeedCount", -4);
        assertBreedingState(save(restore(definition, malformed)), 0, 0, 0);
    }

    @Test
    public void survivalReturnsOneCompleteTemplateForEachAdultAndChildFeed() {
        BeeDefinition definition = templateBee();
        TestPlayer adultPlayer = new TestPlayer(world);
        TestBee adult = new TestBee(world, definition);
        feedPoppy(adult, adultPlayer);
        assertFalse(adult.isInLove());
        assertReturn(adultPlayer.inventory.getStackInSlot(1), 7);
        feedPoppy(adult, adultPlayer);
        assertTrue(adult.isInLove());
        assertReturn(adultPlayer.inventory.getStackInSlot(1), 14);
        assertTrue(adultPlayer.dropped.isEmpty());

        TestPlayer childPlayer = new TestPlayer(world);
        TestBee child = new TestBee(world, definition);
        child.setGrowingAge(-1000);
        feedPoppy(child, childPlayer);
        assertTrue(child.getGrowingAge() > -1000 && child.getGrowingAge() < 0);
        assertReturn(childPlayer.inventory.getStackInSlot(1), 7);
        assertTrue(childPlayer.dropped.isEmpty());
    }

    @Test
    public void dropsOnlyTheUninsertedPartOfTheReturn() {
        BeeDefinition definition = templateBee();
        TestPlayer player = new TestPlayer(world);
        for (int i = 0; i < player.inventory.mainInventory.size(); ++i) {
            player.inventory.setInventorySlotContents(i, new ItemStack(Blocks.COBBLESTONE, 64));
        }
        ItemStack partial = definition.createFeedReturnStack();
        partial.setCount(62);
        player.inventory.setInventorySlotContents(1, partial);
        feedPoppy(new TestBee(world, definition), player);
        assertReturn(player.inventory.getStackInSlot(1), 64);
        assertReturn(player.dropped, 5);
        player.dropped = ItemStack.EMPTY;
        feedPoppy(new TestBee(world, definition), player);
        assertReturn(player.dropped, 7);
    }

    @Test
    public void creativeDoesNotConsumeOrReturnAndUnboundReturnsDoNotSubstitute() {
        TestPlayer creative = new TestPlayer(world);
        creative.capabilities.isCreativeMode = true;
        creative.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Blocks.RED_FLOWER, 2));
        assertTrue(new TestBee(world, templateBee()).processInteract(creative, EnumHand.MAIN_HAND));
        assertEquals(2, creative.getHeldItemMainhand().getCount());
        assertTrue(creative.inventory.getStackInSlot(1).isEmpty());
        assertTrue(creative.dropped.isEmpty());

        JsonObject breeding = new JsonObject();
        breeding.addProperty("feedReturnItem", "test:not_registered");
        TestPlayer survival = new TestPlayer(world);
        feedPoppy(new TestBee(world, definition(breeding)), survival);
        assertTrue(survival.inventory.getStackInSlot(1).isEmpty());
        assertTrue(survival.dropped.isEmpty());
    }

    private static BeeDefinition templateBee() {
        JsonObject breeding = new JsonParser().parse("{\"feedAmount\":2,\"feedReturnItem\":{\"id\":\"minecraft:bone_meal\","
                + "\"count\":7,\"components\":{\"minecraft:repair_cost\":5,"
                + "\"minecraft:custom_data\":{\"fixture\":\"feed_return\",\"Damage\":23}}}}").getAsJsonObject();
        return definition(breeding);
    }

    private static void assertReturn(ItemStack stack, int count) {
        assertSame(Items.DYE, stack.getItem());
        assertEquals(15, stack.getMetadata());
        assertEquals(count, stack.getCount());
        assertEquals(5, stack.getRepairCost());
        NBTTagCompound data = stack.getSubCompound("minecraft:custom_data");
        assertNotNull(data);
        assertEquals("feed_return", data.getString("fixture"));
        assertEquals(23, data.getByte("Damage"));
    }

    private void assertFedAdultRoundTrips(BeeDefinition definition) throws IOException {
        TestBee bee = new TestBee(world, definition);
        assertFalse(bee.isInLove());
        feedPoppy(bee, new TestPlayer(world));
        assertTrue(bee.isInLove());
        NBTTagCompound saved = save(bee);
        assertBreedingState(saved, 1, 0, 600);

        TestBee restored = restore(definition, saved);
        assertTrue(restored.isInLove());
        assertBreedingState(save(restored), 1, 0, 600);
    }

    private static void feedPoppy(TestBee bee, TestPlayer player) {
        player.setHeldItem(EnumHand.MAIN_HAND, new ItemStack(Blocks.RED_FLOWER, 2));
        assertTrue(bee.processInteract(player, EnumHand.MAIN_HAND));
        assertEquals(1, player.getHeldItemMainhand().getCount());
    }

    private static BeeDefinition definition(@Nullable JsonObject breeding) {
        JsonObject raw = new JsonObject();
        if (breeding != null) raw.add(BREEDING, breeding);
        return BeeDefinition.decode(defaults, SPECIES, raw);
    }

    private static NBTTagCompound save(TestBee bee) {
        return bee.writeToNBT(new NBTTagCompound());
    }

    private TestBee restore(BeeDefinition definition, NBTTagCompound saved) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        CompressedStreamTools.writeCompressed(saved, bytes);
        TestBee restored = new TestBee(world, definition);
        restored.readFromNBT(CompressedStreamTools.readCompressed(new ByteArrayInputStream(bytes.toByteArray())));
        return restored;
    }

    private static void assertBreedingState(NBTTagCompound tag, int feedCount, int age, int love) {
        assertEquals("Age", age, tag.getInteger("Age"));
        assertEquals("InLove", love, tag.getInteger("InLove"));
        assertTrue(tag.hasKey("FeedCount", NBT.TAG_INT));
        assertEquals("FeedCount", feedCount, tag.getInteger("FeedCount"));
    }

    private static final class TestBee extends EntityResourcefulBee {
        TestBee(World world, BeeDefinition definition) { super(world, definition); }
    }

    private static final class TestPlayer extends EntityPlayer {
        private ItemStack dropped = ItemStack.EMPTY;
        TestPlayer(World world) { super(world, new GameProfile(UUID.randomUUID(), "FeedCountTest")); }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return capabilities.isCreativeMode; }
        @Override public EntityItem dropItem(ItemStack stack, boolean dropAround) {
            assertTrue(dropped.isEmpty());
            dropped = stack.copy();
            return null;
        }
    }

    private static final class TestWorld extends World {
        TestWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "feed count test"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override public BlockPos getSpawnPoint() { return new BlockPos(0, 64, 0); }
        @Override public void setEntityState(Entity entity, byte state) {}
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
    }
}
