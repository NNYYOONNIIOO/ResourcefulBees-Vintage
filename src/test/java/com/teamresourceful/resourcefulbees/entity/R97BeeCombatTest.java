package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BundledDefaults;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.passive.EntityCow;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.init.MobEffects;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.potion.PotionEffect;
import net.minecraft.profiler.Profiler;
import net.minecraft.util.DamageSource;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.GameType;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldSettings;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.IChunkProvider;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Mapped Forge and the pinned FFD entity, with no client or saved world. */
public class R97BeeCombatTest {
    private static final BlockPos FLOWER = new BlockPos(3, 65, 7);
    private static BundledDefaults defaults;
    private static Field fire;

    private final boolean manualMode = BeeConfig.manualMode;
    private final boolean inflictsPoison = BeeConfig.beesInflictPoison;
    private final boolean diesFromSting = BeeConfig.beesDieFromSting;
    private final CombatWorld world = new CombatWorld();

    @BeforeClass
    public static void bootstrap() throws IOException {
        Bootstrap.register();
        defaults = BundledDefaults.load(true, true);
        fire = ReflectionHelper.findField(Entity.class, new String[]{"fire", "field_190534_ay"});
    }

    @Before
    public void resetConfig() {
        BeeConfig.manualMode = false;
        BeeConfig.beesInflictPoison = true;
        BeeConfig.beesDieFromSting = true;
    }

    @After
    public void restoreConfig() {
        BeeConfig.manualMode = manualMode;
        BeeConfig.beesInflictPoison = inflictsPoison;
        BeeConfig.beesDieFromSting = diesFromSting;
    }

    @Test
    public void defaultStingUsesAttackAttributeAndOnlyClearsStateAfterAnAcceptedHit() {
        TestBee bee = new TestBee(world, bee());
        EntityCow target = new EntityCow(world);
        assertTrue(bee.setBeeAttacker(target, 420));
        target.setEntityInvulnerable(true);
        assertFalse(bee.attackEntityAsMob(target));
        assertEquals(420, bee.getAnger());
        assertSame(target, bee.getAttackTarget());
        assertFalse(bee.hasStung());
        assertEquals(0, bee.stingSounds);

        float priorHealth = target.getHealth();
        target.setEntityInvulnerable(false);
        assertTrue(bee.attackEntityAsMob(target));
        assertEquals(priorHealth - 1F, target.getHealth(), 0F);
        assertFalse(target.isPotionActive(MobEffects.POISON));
        assertTrue(bee.hasStung());
        assertEquals(0, bee.getAnger());
        assertNull(bee.getAngerTarget());
        assertNull(bee.getRevengeTarget());
        assertNull(bee.getAttackTarget());
        assertEquals(1, bee.stingSounds);
    }

    @Test
    public void directStingUsesNativeDifficultyScalingForPlayerTargetsOnly() {
        for (EnumDifficulty difficulty : EnumDifficulty.values()) {
            world.difficulty = difficulty;
            TestBee bee = new TestBee(world, bee());
            bee.getEntityAttribute(SharedMonsterAttributes.ATTACK_DAMAGE).setBaseValue(4D);
            TestPlayer player = new TestPlayer(world);
            float playerBefore = player.getHealth();
            assertEquals(difficulty != EnumDifficulty.PEACEFUL, bee.attackEntityAsMob(player));
            assertEquals(playerBefore - new float[]{0F, 3F, 4F, 6F}[difficulty.ordinal()], player.getHealth(), 0F);

            EntityCow cow = new EntityCow(world);
            float cowBefore = cow.getHealth();
            assertTrue(bee.attackEntityAsMob(cow));
            assertEquals(cowBefore - 4F, cow.getHealth(), 0F);
        }
    }

    @Test
    public void traitOrderAndDifficultyKeepCustomEffectsAndPoisonSeparate() throws IllegalAccessException {
        for (EnumDifficulty difficulty : EnumDifficulty.values()) {
            world.difficulty = difficulty;
            int duration = new int[]{0, 100, 200, 360}[difficulty.ordinal()];
            BeeConfig.beesDieFromSting = false;
            TestBee bee = new TestBee(world, bee("blaze", "zombie"));
            TraitVictim victim = new TraitVictim(world);
            assertTrue(bee.attackEntityAsMob(victim));
            assertFalse(bee.hasStung());
            assertFalse(victim.isPotionActive(MobEffects.POISON));
            if (duration == 0) {
                assertFalse(victim.isBurning());
                assertFalse(victim.isPotionActive(MobEffects.HUNGER));
            } else {
                assertEquals(duration, fire.getInt(victim));
                assertTrue(victim.wasBurningAtHunger);
                assertEquals(duration, victim.getActivePotionEffect(MobEffects.HUNGER).getDuration());
            }

            EntityCow poisonVictim = new EntityCow(world);
            assertTrue(new TestBee(world, bee("nether")).attackEntityAsMob(poisonVictim));
            if (duration == 0) assertFalse(poisonVictim.isPotionActive(MobEffects.POISON));
            else assertEquals(duration, poisonVictim.getActivePotionEffect(MobEffects.POISON).getDuration());
        }
    }

    @Test
    public void blazeStingStacksFireProtectionByArmorSlotAndDoesNotShortenFire() throws IllegalAccessException {
        TestPlayer victim = new TestPlayer(world);
        victim.setItemStackToSlot(EntityEquipmentSlot.HEAD, fireProtection(Items.LEATHER_HELMET, 2));
        victim.setItemStackToSlot(EntityEquipmentSlot.CHEST, fireProtection(Items.LEATHER_CHESTPLATE, 2));
        assertTrue(new TestBee(world, bee("blaze")).attackEntityAsMob(victim));
        assertEquals(80, fire.getInt(victim)); // ceil(200 * (1 - .30 - .30)), not the single-slot 140.
        fire.setInt(victim, 400);
        victim.hurtResistantTime = 0;
        assertTrue(new TestBee(world, bee("blaze")).attackEntityAsMob(victim));
        assertEquals(400, fire.getInt(victim));
    }

    @Test
    public void resistedHitStillInterruptsFreePollination() {
        TestBee bee = new TestBee(world, bee());
        assertTrue(bee.attackEntityFrom(DamageSource.GENERIC, 2F));
        bee.setFlowerPos(FLOWER);
        bee.setPollinating(true);
        assertFalse(bee.attackEntityFrom(DamageSource.GENERIC, 1F));
        assertFalse(bee.isPollinating());
        assertNull(bee.getFlowerPos());
    }

    @Test
    public void resistedDamagePreservesTheExactLoveTimerUntilActualDamage() {
        TestBee bee = new TestBee(world, bee());
        assertTrue(bee.attackEntityFrom(DamageSource.GENERIC, 2F));
        bee.setInLove(new TestPlayer(world));
        NBTTagCompound nbt = new NBTTagCompound();
        bee.writeEntityToNBT(nbt);
        assertEquals(600, nbt.getInteger("InLove"));
        assertFalse(bee.attackEntityFrom(DamageSource.GENERIC, 1F));
        bee.writeEntityToNBT(nbt);
        assertEquals(600, nbt.getInteger("InLove"));
        bee.hurtResistantTime = 0;
        assertTrue(bee.attackEntityFrom(DamageSource.GENERIC, 1F));
        assertFalse(bee.isInLove());
    }

    @Test
    public void damagePreservesAssignedFlowersAndAnImmuneBeeKeepsPollinating() {
        TestBee bee = new TestBee(world, bee());
        bee.setFlowerPos(FLOWER);
        bee.setPollinating(true);
        assertFalse(bee.attackEntityFrom(new DamageSource("sweetBerryBush"), 1F));
        assertTrue(bee.isPollinating());
        assertEquals(FLOWER, bee.getFlowerPos());

        BeeConfig.manualMode = true;
        assertTrue(bee.attackEntityFrom(DamageSource.GENERIC, 1F));
        assertFalse(bee.isPollinating());
        assertEquals(FLOWER, bee.getFlowerPos());
        BeeConfig.manualMode = false;
        bee.hurtResistantTime = 0;
        assertTrue(bee.attackEntityFrom(DamageSource.GENERIC, 1F));
        assertNull("Even a loose, idle bee forgets its cached flower", bee.getFlowerPos());
    }

    @Test
    public void alliedHitDoesNotStartResourcefulRevengeOrAlertButNativeFfdStillRetaliates() {
        TestBee bee = new TestBee(world, bee());
        EntityCow attacker = new EntityCow(world);
        world.getScoreboard().createTeam("allies");
        world.getScoreboard().addPlayerToTeam(bee.getCachedUniqueIdString(), "allies");
        world.getScoreboard().addPlayerToTeam(attacker.getCachedUniqueIdString(), "allies");
        EntityBee neighbor = new EntityBee(world);
        world.neighbor = neighbor;
        assertTrue(bee.isOnSameTeam(attacker));
        assertTrue(bee.attackEntityFrom(DamageSource.causeMobDamage(attacker), 1F));
        assertNull(bee.getAttackTarget());
        assertEquals(0, bee.getAnger());
        assertNull(neighbor.getAttackTarget());
        world.getScoreboard().addPlayerToTeam(neighbor.getCachedUniqueIdString(), "allies");
        assertTrue(neighbor.isOnSameTeam(attacker));
        assertTrue(neighbor.attackEntityFrom(DamageSource.causeMobDamage(attacker), 1F));
        assertSame(attacker, neighbor.getAttackTarget());
    }

    @Test
    public void hostileHitsStillRetaliateAndRepeatHitsDoNotExtendAnger() {
        TestBee bee = new TestBee(world, bee());
        EntityCow threat = new EntityCow(world);
        EntityBee neighbor = new EntityBee(world);
        world.neighbor = neighbor;
        assertTrue(bee.attackEntityFrom(DamageSource.causeMobDamage(threat), 1F));
        assertSame(threat, bee.getAttackTarget());
        assertSame(threat, neighbor.getAttackTarget());
        assertTrue(bee.getAnger() >= 400 && bee.getAnger() <= 780);
        bee.setAnger(120);
        bee.hurtResistantTime = 0;
        assertTrue(bee.attackEntityFrom(DamageSource.causeMobDamage(threat), 1F));
        assertEquals(120, bee.getAnger());
    }

    @Test
    public void peacefulPreventsPlayerRetaliationButNotMobRetaliation() {
        world.difficulty = EnumDifficulty.PEACEFUL;
        TestBee bee = new TestBee(world, bee());
        assertTrue(bee.attackEntityFrom(DamageSource.causePlayerDamage(new TestPlayer(world)), 1F));
        assertNull(bee.getAttackTarget());
        assertEquals(0, bee.getAnger());
        bee.hurtResistantTime = 0;
        EntityCow mob = new EntityCow(world);
        assertTrue(bee.attackEntityFrom(DamageSource.causeMobDamage(mob), 1F));
        assertSame(mob, bee.getAttackTarget());
    }

    private static BeeDefinition bee(String... traits) {
        JsonObject raw = new JsonObject();
        if (traits.length != 0) {
            JsonObject section = new JsonObject();
            JsonArray ids = new JsonArray();
            for (String trait : traits) ids.add(new JsonPrimitive("resourcefulbees:" + trait));
            section.add("traits", ids);
            raw.add("resourcefulbees:trait/v1", section);
        }
        return BeeDefinition.decode(defaults, new ResourceLocation("resourcefulbees", "r97_combat_test"), raw);
    }

    private static ItemStack fireProtection(Item item, int level) {
        ItemStack stack = new ItemStack(item);
        stack.addEnchantment(Enchantments.FIRE_PROTECTION, level);
        return stack;
    }

    private static final class TestBee extends EntityResourcefulBee {
        private int stingSounds;
        TestBee(World world, BeeDefinition definition) { super(world, definition); }
        @Override public void playSound(SoundEvent sound, float volume, float pitch) {
            if (sound == FFDSounds.BEE_STING) stingSounds++;
        }
    }

    private static final class TraitVictim extends EntityCow {
        private boolean wasBurningAtHunger;
        TraitVictim(World world) { super(world); }
        @Override public void addPotionEffect(PotionEffect effect) {
            if (effect.getPotion() == MobEffects.HUNGER) wasBurningAtHunger = isBurning();
            super.addPotionEffect(effect);
        }
    }

    private static final class TestPlayer extends EntityPlayer {
        TestPlayer(World world) { super(world, new GameProfile(UUID.randomUUID(), "CombatTest")); }
        @Override public boolean isSpectator() { return false; }
        @Override public boolean isCreative() { return false; }
    }

    private static final class CombatWorld extends World {
        private EnumDifficulty difficulty = EnumDifficulty.NORMAL;
        private EntityBee neighbor;

        CombatWorld() {
            super(null, new WorldInfo(new WorldSettings(1L, GameType.SURVIVAL, false, false, WorldType.FLAT), "bee combat"),
                    new WorldProviderSurface(), new Profiler(), false);
            provider.setWorld(this);
        }

        @Override public BlockPos getSpawnPoint() { return new BlockPos(0, 64, 0); }
        @Override public IBlockState getBlockState(BlockPos pos) { return Blocks.AIR.getDefaultState(); }
        @Override public EnumDifficulty getDifficulty() { return difficulty; }
        @Override public void setEntityState(Entity entity, byte state) {}
        @Override public RayTraceResult rayTraceBlocks(Vec3d start, Vec3d end, boolean liquid) { return null; }
        @Override protected boolean isChunkLoaded(int x, int z, boolean allowEmpty) { return false; }
        @Override protected IChunkProvider createChunkProvider() { throw new UnsupportedOperationException(); }
        @Override public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> type, AxisAlignedBB box) {
            return type.isInstance(neighbor) ? Collections.singletonList(type.cast(neighbor)) : Collections.emptyList();
        }
    }
}
