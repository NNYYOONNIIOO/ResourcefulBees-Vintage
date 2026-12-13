package com.teamresourceful.resourcefulbees.apiary;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.registry.ApiaryContent;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.client.resources.LanguageManager;
import net.minecraft.client.resources.SimpleResource;
import net.minecraft.client.resources.data.MetadataSerializer;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.registries.GameData;
import org.junit.AfterClass;
import org.junit.BeforeClass;
import org.junit.Test;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.URLClassLoader;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.Assert.*;

public class ApiaryItemTooltipTest {
    private static URLClassLoader isolated;
    private static Class<?> checks;

    @BeforeClass public static void start() throws Throwable {
        // Forge registries and the client language map are global; leave the rest of JUnit untouched.
        isolated = new URLClassLoader(((URLClassLoader) ApiaryItemTooltipTest.class.getClassLoader()).getURLs(), null);
        checks = isolated.loadClass(Checks.class.getName());
        run("register");
    }

    @AfterClass public static void close() throws IOException { if (isolated != null) isolated.close(); }

    @Test public void freshStacksShowAllFourTiersWithoutCreatingNbt() throws Throwable { run("empty"); }
    @Test public void playerPickupShowsBeeCountFromRealApiaryDrop() throws Throwable { run("occupied"); }
    @Test public void pollenUpgradeInPortableInventoryDoesNotCountAsABee() throws Throwable { run("inventoryOnly"); }

    private static void run(String name) throws Throwable {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(isolated);
        try {
            checks.getMethod(name).invoke(null);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    public static final class Checks {
        private static final UUID BEE = UUID.fromString("f321a194-75fe-4097-ba52-9c229eec2e2c");
        private static final BlockPos POS = new BlockPos(0, 64, 0);
        private static final int[] CAPACITY = {8, 12, 16, 20};
        private static final int[] TIME_PERCENT = {-20, -30, -40, -50};

        public static void register() {
            Bootstrap.register();
            ApiaryContent.blocks(new RegistryEvent.Register<>(GameData.BLOCKS, ForgeRegistries.BLOCKS));
            ApiaryContent.items(new RegistryEvent.Register<>(GameData.ITEMS, ForgeRegistries.ITEMS));
            ApiaryContent.registerTile();
        }

        public static void empty() {
            for (boolean chinese : new boolean[]{false, true}) {
                language(chinese);
                for (ApiaryTier tier : ApiaryTier.values()) {
                    ItemStack stack = new ItemStack(ApiaryContent.apiary(tier));
                    assertFalse(stack.isEmpty());
                    assertFalse(stack.hasTagCompound());
                    assertTooltip(stack, null, tier, 0, chinese);
                    assertFalse("Hover must not write a tag onto a fresh stack", stack.hasTagCompound());
                }
            }
        }

        public static void occupied() {
            // Seed a valid tile-save occupant, not an ItemStack tag. Production harvest writes the portable list.
            TileApiary tile = new TileApiary();
            NBTTagCompound saved = tile.writeToNBT(new NBTTagCompound());
            NBTTagCompound entity = new NBTTagCompound();
            entity.setString("id", "resourcefulbees:coal_bee");
            entity.setUniqueId("UUID", BEE);
            NBTTagCompound occupant = new NBTTagCompound();
            occupant.setTag("EntityData", entity);
            occupant.setString("DisplayName", "{\"text\":\"Fixture Bee\"}");
            occupant.setBoolean("Locked", true);
            occupant.setInteger("MinOccupationTicks", 480);
            occupant.setInteger("TicksInHive", 137);
            NBTTagList bees = new NBTTagList();
            bees.appendTag(occupant);
            saved.setTag("Bees", bees);
            tile.readFromNBT(saved);
            assertEquals(1, tile.bees().size());
            assertEquals(BEE, tile.bees().get(0).id());

            checkPickedUp(tile, ApiaryTier.ONE, bees, 1);

            NBTTagCompound second = occupant.copy();
            second.getCompoundTag("EntityData").setUniqueId("UUID", UUID.fromString("a2571aa3-b359-49fa-9360-883b2c691e7b"));
            bees.appendTag(second);
            tile.readFromNBT(saved);
            assertEquals(2, tile.bees().size());
            checkPickedUp(tile, ApiaryTier.THREE, bees, 2);
        }

        public static void inventoryOnly() {
            TileApiary tile = new TileApiary();
            tile.items().setStackInSlot(0, new ItemStack(ApiaryContent.POLLEN_UPGRADE));
            checkPickedUp(tile, ApiaryTier.FOUR, new NBTTagList(), 0);
        }

        private static void checkPickedUp(TileApiary tile, ApiaryTier tier, NBTTagList expectedBees, int count) {
            PickupWorld world = new PickupWorld();
            EntityPlayer player = new PickupPlayer(world);
            BlockApiary block = ApiaryContent.apiary(tier);
            block.harvestBlock(world, player, POS, block.getDefaultState(), tile, ItemStack.EMPTY);
            assertNotNull("Harvest did not spawn a portable apiary", world.drop);
            world.drop.setNoPickupDelay();
            world.drop.onCollideWithPlayer(player);
            assertTrue("The item entity should be consumed on pickup", world.drop.isDead);

            ItemStack stack = player.inventory.getStackInSlot(0);
            assertSame(Item.getItemFromBlock(block), stack.getItem());
            assertEquals(1, stack.getCount());
            NBTTagCompound payload = stack.getSubCompound("BlockEntityTag");
            assertNotNull(payload);
            assertTrue(payload.hasKey("Items", Constants.NBT.TAG_COMPOUND));
            assertTrue(payload.hasKey("Bees", Constants.NBT.TAG_LIST));
            assertEquals(expectedBees, payload.getTagList("Bees", Constants.NBT.TAG_COMPOUND));
            NBTTagCompound original = stack.getTagCompound().copy();
            for (boolean chinese : new boolean[]{false, true}) {
                language(chinese);
                assertTooltip(stack, player, tier, count, chinese);
                assertEquals("Hover must not change the picked-up NBT", original, stack.getTagCompound());
            }
        }

        private static void assertTooltip(ItemStack stack, EntityPlayer player, ApiaryTier tier, int occupants, boolean chinese) {
            List<String> lines = stack.getTooltip(player, ITooltipFlag.TooltipFlags.NORMAL);
            assertEquals(tier + (chinese ? " zh_cn" : " en_us"), Arrays.asList(
                    TextFormatting.GRAY + (chinese ? "\u5df2\u4f4f\u8702\u6570\uff1a" : "Stored: ") + occupants,
                    TextFormatting.GOLD + (chinese ? "\u6700\u5927\u871c\u8702\u6570\uff1a" : "Max Bees: ") + CAPACITY[tier.ordinal()],
                    TextFormatting.GOLD + (chinese ? "\u8702\u5de2\u65f6\u95f4\u4fee\u6b63\uff1a" : "Hive Time Modification: ") + TIME_PERCENT[tier.ordinal()] + "%"),
                    lines.subList(1, lines.size()));
        }

        private static void language(boolean chinese) {
            MetadataSerializer metadata = new MetadataSerializer();
            new LanguageManager(metadata, chinese ? "zh_cn" : "en_us").onResourceManagerReload(new IResourceManager() {
                @Override public Set<String> getResourceDomains() { return Collections.singleton("resourcefulbees"); }
                @Override public IResource getResource(ResourceLocation id) throws IOException {
                    String path = "/assets/" + id.getResourceDomain() + "/" + id.getResourcePath();
                    InputStream lang = Checks.class.getResourceAsStream(path);
                    if (lang == null) throw new FileNotFoundException(path);
                    return new SimpleResource("shipped", id, lang, null, metadata);
                }
                @Override public List<IResource> getAllResources(ResourceLocation id) throws IOException {
                    return Collections.singletonList(getResource(id));
                }
            });
        }

        private static final class PickupWorld extends World {
            private EntityItem drop;

            PickupWorld() {
                super(null, new WorldInfo(new WorldSettings(0L, GameType.SURVIVAL, false, false, WorldType.FLAT), "apiary-item-tooltip"),
                        new WorldProviderSurface(), new Profiler(), false);
            }

            @Override public BlockPos getSpawnPoint() { return POS; }
            @Override public boolean spawnEntity(Entity entity) {
                assertTrue(entity instanceof EntityItem);
                assertNull("Harvest produced an extra item entity", drop);
                drop = (EntityItem) entity;
                return true;
            }
            @Override protected IChunkProvider createChunkProvider() { return null; }
            @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        }

        private static final class PickupPlayer extends EntityPlayer {
            PickupPlayer(World world) {
                super(world, new GameProfile(UUID.fromString("2907905a-9aef-43cf-9123-160554f98e6f"), "ApiaryTooltip"));
            }
            // No packet tracker in the memory world. Vanilla has already transferred the stack.
            @Override public void onItemPickup(Entity entity, int count) { }
            @Override public boolean isSpectator() { return false; }
            @Override public boolean isCreative() { return false; }
        }
    }
}
