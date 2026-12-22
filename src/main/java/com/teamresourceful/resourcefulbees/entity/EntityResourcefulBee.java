package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeAbilityDefinition.Type;
import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BeeTraits;
import com.teamresourceful.resourcefulbees.data.LegacyBeeIngredients;
import com.teamresourceful.resourcefulbees.logistics.CourierData;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import com.teamresourceful.resourcefulbees.registry.BeekeeperContent;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityAgeable;
import net.minecraft.entity.EntityAreaEffectCloud;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.EnumCreatureType;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.SharedMonsterAttributes;
import net.minecraft.entity.ai.EntityAIAttackMelee;
import net.minecraft.entity.ai.EntityAIFollowParent;
import net.minecraft.entity.ai.attributes.IAttribute;
import net.minecraft.entity.ai.attributes.RangedAttribute;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.MobEffects;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.datasync.DataParameter;
import net.minecraft.network.datasync.DataSerializers;
import net.minecraft.network.datasync.EntityDataManager;
import net.minecraft.pathfinding.PathNavigate;
import net.minecraft.potion.PotionEffect;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.EnumDifficulty;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.entity.FFDAgeLock;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import javax.annotation.Nullable;
import java.lang.reflect.Field;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Reuses FFD's flight controller state and bee flags, not its flower/hive AI. */
public abstract class EntityResourcefulBee extends EntityBee {
    private static final int MAX_AIR = 300;
    private static final String ANGER_END_TIME = "ResourcefulAngerEndTime";
    private static final IAttribute ATTACK_KNOCKBACK = new RangedAttribute(null, "generic.attackKnockback", 0D, 0D, 5D);
    private static final Set<ResourceLocation> UNMAPPED_ATTRIBUTES = ConcurrentHashMap.newKeySet();
    private static final DataParameter<Integer> FEED_COUNT =
            EntityDataManager.createKey(EntityResourcefulBee.class, DataSerializers.VARINT);
    private final BeeDefinition definition;
    private int breedingResetSerial;
    private BeePollinationGoal pollinationGoal;
    private int numberOfMutations;
    private int disruptorInRange;
    private int explosiveCooldown;
    private long angerEndTime;
    private boolean hiveInRange;
    private boolean beekeeperInRange;
    private boolean squished;
    private int hiveEntryCooldown;
    private int ticksWithoutNectar;
    private boolean observingFlightInput, freshFlightForward, donorDryInput;
    private boolean runningServerBaseTick;
    private boolean suppressNativeWaterCurrent;
    private boolean runningServerLivingTick, floatingJumpRequested;
    private float undampedFlightForward;
    private final CourierData courier = new CourierData();
    private final BeeSculkSpreader sculk = new BeeSculkSpreader();
    @Nullable
    private BlockPos resourcefulHome;
    // The FFD superclass calls setBeeAttacker synchronously from its hurt method.
    @Nullable private Entity incomingAttacker;

    protected EntityResourcefulBee(World world, BeeDefinition definition) {
        super(world);
        // FFD pre-enables hover at construction. The 26.3 bee starts with gravity and
        // only locks it when FlyingMoveControl consumes the first movement command.
        setNoGravity(false);
        if (!world.isRemote) moveHelper = new ResourcefulBeeMoveHelper(this, moveHelper);
        this.definition = definition;
        setSize(0.7F * definition.sizeModifier(), 0.6F * definition.sizeModifier());
        setScaleForAge(isChild());
        definition.combat().attributes.forEach((id, value) -> {
            IAttribute attribute = combatAttribute(id);
            if (attribute != null) getEntityAttribute(attribute).setBaseValue(value);
            else if (UNMAPPED_ATTRIBUTES.add(id)) FMLLog.log.warn("[Resourceful Bees] No 1.12 attribute binding for {}", id);
        });
        setHealth(getMaxHealth());
        // These goals are conditional on the species data, which is unavailable in initEntityAI.
        if (!definition.combat().passive) {
            tasks.addTask(0, new EntityAIAttackMelee(this, 1.4D, true) {
                @Override
                public boolean shouldExecute() { return getAnger() > 0 && !hasStung() && super.shouldExecute(); }

                @Override
                public boolean shouldContinueExecuting() {
                    return getAnger() > 0 && !hasStung() && super.shouldContinueExecuting();
                }
            });
        }
        if (!world.isRemote) {
            // Trait profiles can change after spawning. The goals check the current snapshot before taking control.
            tasks.addTask(3, new CourierDeliveryGoal(this));
            tasks.addTask(4, new CourierHomeGoal(this));
            tasks.addTask(8, new BeeClingyGoal(this));
        }
        definition.mutation().ifPresent(id -> tasks.addTask(8, new BeeMutationGoal(this, id)));
        if (!definition.families().isEmpty()) {
            tasks.addTask(2, new BeeBreedGoal(this));
            tasks.addTask(3, new BeeTemptGoal(this));
            tasks.addTask(6, new EntityAIFollowParent(this, 1.25D));
        }
    }

    @Override
    protected void entityInit() {
        super.entityInit();
        dataManager.register(FEED_COUNT, 0);
    }

    @Override
    public boolean isCreatureType(EnumCreatureType type, boolean forSpawnCount) {
        // FFD inheritance must not spend a second, vanilla natural-spawn budget.
        if (forSpawnCount && type == EnumCreatureType.CREATURE) return false;
        return super.isCreatureType(type, forSpawnCount);
    }

    @Override
    protected boolean canDespawn() {
        // EntityAnimal disables distance despawn, but the upstream custom Bee enables it.
        return true;
    }

    @Override
    public boolean isNoDespawnRequired() {
        return super.isNoDespawnRequired() || isRiding() || getLeashed();
    }

    @Override
    protected void despawnEntity() {
        if (!isNoDespawnRequired() && !isRiding() && !getLeashed()) {
            // Forge already has the 128/32 block thresholds and the same idle roll.
            // Delegating to it also preserves the AllowDespawn event for wild bees.
            super.despawnEntity();
            return;
        }
        // Skip both removal and the idle RNG while protected. As in 26.3, the
        // protected bee's idle counter is only reset by this check within 32 blocks.
        EntityPlayer nearest = world.getClosestPlayerToEntity(this, -1D);
        if (nearest != null && getDistanceSq(nearest) < 32D * 32D) idleTime = 0;
    }

    @Override
    public void setGrowingAge(int age) {
        int previous = getGrowingAge();
        // Capture the actual feet block before 1.12 expands the bounding box. Its
        // getPosition() adds half a block to Y, unlike the donor's blockPosition().
        BlockPos adultPosition = !world.isRemote && previous < 0 && age >= 0
                ? new BlockPos(posX, posY, posZ) : null;
        super.setGrowingAge(age);
        if (adultPosition != null) {
            setLocationAndAngles(adultPosition.getX(), adultPosition.getY(), adultPosition.getZ(), rotationYaw, rotationPitch);
            for (Entity passenger : getPassengers()) updatePassenger(passenger);
        }
    }

    @Override
    public float getEyeHeight() {
        // The donor registers scalable dimensions, whose default eye height is 85% of the body.
        return height * 0.85F;
    }

    @Override
    protected PathNavigate createNavigator(World world) {
        return new BeePathNavigation(this, world);
    }

    @Override
    protected void initEntityAI() {
        // Called during the living entity constructor, before the species definition is set.
        ResourcefulBeeGoalTasks.install(this);
        ResourcefulBeeLookHelper.install(this);
        BeeReturnGoal returnToHive = new BeeReturnGoal(this);
        tasks.addTask(1, returnToHive.new EnterAssignedHive());
        pollinationGoal = new BeePollinationGoal(this);
        tasks.addTask(4, pollinationGoal);
        tasks.addTask(6, returnToHive.new LocateHive());
        tasks.addTask(6, returnToHive);
        tasks.addTask(7, new BeeKnownFlowerGoal(this, pollinationGoal));
        tasks.addTask(9, BeeConfig.manualMode ? new BeeWanderWorkerGoal(this) : new BeeWanderGoal(this));
        tasks.addTask(10, new BeeFloatingGoal(this));
    }

    @Override
    protected void applyEntityAttributes() {
        super.applyEntityAttributes();
        getAttributeMap().registerAttribute(ATTACK_KNOCKBACK);
    }

    @Nullable
    private static IAttribute combatAttribute(ResourceLocation id) {
        if (!"minecraft".equals(id.getResourceDomain())) return null;
        switch (id.getResourcePath()) {
            case "max_health": return SharedMonsterAttributes.MAX_HEALTH;
            case "attack_damage": return SharedMonsterAttributes.ATTACK_DAMAGE;
            case "movement_speed": return SharedMonsterAttributes.MOVEMENT_SPEED;
            case "flying_speed": return SharedMonsterAttributes.FLYING_SPEED;
            case "follow_range": return SharedMonsterAttributes.FOLLOW_RANGE;
            case "armor": return SharedMonsterAttributes.ARMOR;
            case "armor_toughness": return SharedMonsterAttributes.ARMOR_TOUGHNESS;
            case "knockback_resistance": return SharedMonsterAttributes.KNOCKBACK_RESISTANCE;
            case "attack_knockback": return ATTACK_KNOCKBACK;
            default: return null;
        }
    }

    @Override
    public boolean isEntityInvulnerable(DamageSource source) {
        if (definition != null) {
            String id = source.getDamageType();
            if ((definition.combat().invulnerable && !source.canHarmInCreative())
                    || "sweetBerryBush".equals(id) || ("drown".equals(id) && isPotionActive(MobEffects.WATER_BREATHING))
                    || traits().damageImmunities.contains(id)) return true;
        }
        return super.isEntityInvulnerable(source);
    }

    @Override
    public boolean isPotionApplicable(PotionEffect effect) {
        // The pinned source allows a non-listed effect OR whatever the base bee allows.
        return (definition != null && !traits().potionImmunities.isEmpty()
                && !traits().potionImmunities.contains(effect.getPotion().getRegistryName()))
                || super.isPotionApplicable(effect);
    }

    @Override
    public boolean attackEntityAsMob(Entity target) {
        if (world.isRemote || !target.attackEntityFrom(causeBeeDamage(this),
                (float) getEntityAttribute(SharedMonsterAttributes.ATTACK_DAMAGE).getAttributeValue())) return false;
        applyEnchantments(this, target);
        if (target instanceof EntityLivingBase) BeeTraitBehavior.sting(this, (EntityLivingBase) target);
        clearAnger();
        setHasStung(BeeConfig.beesDieFromSting && definition.combat().removeStingerOnAttack);
        playSound(FFDSounds.BEE_STING, 1F, 1F);
        return true;
    }

    @Override
    public int getAnger() {
        if (world.isRemote) return super.getAnger();
        int remaining = remainingAnger(world.getTotalWorldTime());
        // FFD's living tick reads this getter and writes getAnger() - 1. Give it
        // one tick of credit so that it projects the world-clock remainder, not
        // a second countdown (or an early stopBeingAngry on the last tick).
        return runningServerLivingTick && remaining > 0 ? Math.min(remaining, Integer.MAX_VALUE - 1) + 1 : remaining;
    }

    @Override
    public void setAnger(int ticks) {
        if (!world.isRemote) {
            long now = world.getTotalWorldTime();
            if (ticks <= 0) angerEndTime = 0L;
            else if (!runningServerLivingTick || ticks != getAnger() - 1) {
                angerEndTime = Math.min(now, Long.MAX_VALUE - ticks) + ticks;
            }
        }
        // Reuse FFD's synchronized integer for the client; no new serializer.
        super.setAnger(ticks);
    }

    private int remainingAnger(long now) {
        if (angerEndTime <= 0L || angerEndTime <= now) return 0;
        long remaining = angerEndTime - now;
        return remaining < 0L ? Integer.MAX_VALUE : (int) Math.min(remaining, Integer.MAX_VALUE);
    }

    private void clearAnger() {
        setAnger(0);
        setAngerTarget(null);
        setRevengeTarget(null);
        setAttackTarget(null);
    }

    @Override
    public boolean setBeeAttacker(EntityLivingBase attacker, int ticks) {
        return definition != null && !definition.combat().passive && !hasStung()
                && attacker != null && attacker != this
                && (attacker != incomingAttacker || canRetaliateAgainst(attacker))
                && super.setBeeAttacker(attacker, ticks);
    }

    @Override
    public boolean attackEntityFrom(DamageSource source, float amount) {
        if (!world.isRemote && !isEntityInvulnerable(source)) {
            // Bee.hurtServer interrupts the custom goal before the actual hit/cooldown checks.
            pollinationGoal.interruptForDamage();
        }
        long previousEndTime = angerEndTime;
        UUID previous = getAngerTarget();
        int love = !world.isRemote && isInLove() ? LegacyLoveTime.get(this) : 0;
        int before = breedingResetSerial;
        Entity attacker = source.getTrueSource();
        Entity previousAttacker = incomingAttacker;
        incomingAttacker = attacker;
        boolean accepted;
        try {
            accepted = super.attackEntityFrom(source, amount);
        } finally {
            incomingAttacker = previousAttacker;
        }
        if (love > 0 && before == breedingResetSerial && !isInLove()) {
            // EntityAnimal cleared its private timer before the actual damage checks.
            // Restore that exact timer without resetting the owner or replaying hearts.
            LegacyLoveTime.set(this, love);
        }
        if (!accepted) return false;
        if (!world.isRemote && attacker instanceof EntityLivingBase && getAttackTarget() == attacker && !hasStung()) {
            EntityLivingBase threat = (EntityLivingBase) attacker;
            if (!canRetaliateAgainst(threat)) return true;
            long now = world.getTotalWorldTime();
            if (previousEndTime > now && threat.getUniqueID().equals(previous)) {
                angerEndTime = previousEndTime;
                super.setAnger(remainingAnger(now));
            } else {
                setAnger(angerDuration());
            }
            if (getEntitySenses().canSee(threat)) {
                double range = getEntityAttribute(SharedMonsterAttributes.FOLLOW_RANGE).getAttributeValue();
                for (EntityBee other : world.getEntitiesWithinAABB(EntityBee.class, getEntityBoundingBox().grow(range, 10D, range))) {
                    if (other != this && other != threat && !other.hasStung() && other.getAttackTarget() == null
                            && !other.isOnSameTeam(threat)) other.setBeeAttacker(threat, angerDuration());
                }
            }
        }
        return true;
    }

    @Override
    protected float applyArmorCalculations(DamageSource source, float amount) {
        // Called after Forge's cancellable LivingHurt check. The donor resets at damage
        // processing, not only after actual health loss (e.g. an absorbed hit still counts).
        if (!world.isRemote) resetInLove();
        return super.applyArmorCalculations(source, amount);
    }

    private boolean canRetaliateAgainst(EntityLivingBase threat) {
        // Keep the combat eligibility of HurtByTargetGoal, not its line of sight (which it ignores).
        if (threat == this || !isEntityAlive() || !threat.isEntityAlive()
                || threat.getIsInvulnerable() || isOnSameTeam(threat)) return false;
        if (!(threat instanceof EntityPlayer)) return true;
        EntityPlayer player = (EntityPlayer) threat;
        return world.getDifficulty() != EnumDifficulty.PEACEFUL && !player.isCreative() && !player.isSpectator();
    }

    private int angerDuration() { return 400 + rand.nextInt(381); }

    void explodeFromSting(int radius) {
        boolean breaksBlocks = explosiveCooldown <= 0 && ForgeEventFactory.getMobGriefingEvent(world, this);
        dead = true;
        world.newExplosion(this, posX, posY, posZ, rand.nextFloat() * radius, false, breaksBlocks);
        notifyCourierDeparture();
        dropCourierItems();
        setDead();
        if (!getActivePotionEffects().isEmpty()) {
            EntityAreaEffectCloud cloud = new EntityAreaEffectCloud(world, posX, posY, posZ);
            cloud.setRadius(2.5F);
            cloud.setRadiusOnUse(-0.5F);
            cloud.setWaitTime(10);
            cloud.setDuration(cloud.getDuration() / 2);
            cloud.setRadiusPerTick(-cloud.getRadius() / cloud.getDuration());
            for (PotionEffect effect : getActivePotionEffects()) cloud.addEffect(new PotionEffect(effect));
            world.spawnEntity(cloud);
        }
    }

    public BeeTraits traits() { return BeeTraitRuntime.profile(definition, world.isRemote); }
    // 26.3 specifically checks the built-in courier ID for colony membership, not another ID of type courier.
    public boolean hasCourierAbility() { return definition != null && traits().abilities.contains(BeeAbilities.COURIER); }
    public CourierData courier() { return courier; }

    private void notifyCourierDeparture() {
        if (world instanceof WorldServer) courier.notifyDeparture((WorldServer) world, getUniqueID());
    }

    @Override public void onDeath(DamageSource damage) {
        boolean aliveBefore = !dead;
        super.onDeath(damage);
        if (aliveBefore && dead) notifyCourierDeparture();
    }

    private void dropCourierItems() {
        if (world.isRemote) return;
        ItemStack items = courier.trip().takeDeathItems();
        while (!items.isEmpty()) entityDropItem(items.splitStack(Math.max(1, items.getMaxStackSize())), 0F);
    }

    @Override protected void dropFewItems(boolean wasRecentlyHit, int looting) {
        super.dropFewItems(wasRecentlyHit, looting);
        // 1.12 calls this fallback only when neither an explicit NBT nor a native default table is selected.
        if (!world.isRemote && definition != null) {
            BeeTraitRuntime.serverBeeDeathLoot().dropPollen(definition.id(), this::hasNectar, world.rand,
                    stack -> entityDropItem(stack, 0F));
        }
    }

    @Override protected void dropLoot(boolean wasRecentlyHit, int looting, DamageSource damage) {
        super.dropLoot(wasRecentlyHit, looting, damage);
        dropCourierItems();
    }

    @Override
    protected void updateAITasks() {
        BeeTraitBehavior.tickAuras(this);
        BeeAbilities.tick(this);
        super.updateAITasks();
        // Like the donor, count nectarless AI ticks after the goal has had a chance to start or finish.
        if (!hasNectar() && ticksWithoutNectar < Integer.MAX_VALUE) ticksWithoutNectar++;
    }

    @Override
    public void setMoveForward(float forward) {
        super.setMoveForward(forward);
        if (observingFlightInput) {
            // FFD's flying controller writes this through EntityLiving.setAIMoveSpeed.
            freshFlightForward = true;
            undampedFlightForward = forward;
        }
    }

    @Override
    public boolean handleWaterMovement() {
        BeeWaterContact.FlowContact flow = BeeWaterContact.flowContact(this);
        if (flow == BeeWaterContact.FlowContact.DRY) {
            // Skip the old whole-cell hit before it can add current or apply wet side effects.
            inWater = false;
            return false;
        }
        boolean wasInWater = inWater;
        boolean previous = suppressNativeWaterCurrent;
        boolean wet;
        try {
            // Preserve the native wet flag and side effects. Only veto its acceleration.
            suppressNativeWaterCurrent = previous || flow.impulse != null;
            wet = super.handleWaterMovement();
        } finally {
            suppressNativeWaterCurrent = previous;
        }
        if (!wet) {
            // The single native query has already run the Forge hooks. Only a proven native
            // layout or the existing source-water check can extend its short body scan.
            if (!flow.suppliesWetContact && (!BeeWaterContact.canSample(this)
                    || !BeeWaterContact.sample(world, getEntityBoundingBox()).isWet())) return false;
            if (!wasInWater && !firstUpdate) doWaterSplashEffect();
            fallDistance = 0F;
            inWater = true;
            extinguish();
        }
        // Apply after the wet transition. The exposed paths still require a native wet hit.
        if ((wet || flow.suppliesWetContact) && flow.impulse != null && flow.impulse != Vec3d.ZERO && isPushedByWater()) {
            motionX += flow.impulse.x;
            if (flow.impulse.y != 0D) motionY += flow.impulse.y;
            motionZ += flow.impulse.z;
        }
        return true;
    }

    @Override
    public boolean isPushedByWater() {
        return !suppressNativeWaterCurrent && super.isPushedByWater();
    }

    @Override
    public void travel(float strafe, float vertical, float forward) {
        if (freshFlightForward) {
            freshFlightForward = false;
            // 26.3 damps old input before running AI, not the current flight command.
            // Restore only a fresh command that actually went through the 1.12 damping.
            if (forward == moveForward && forward == undampedFlightForward * 0.98F
                    && !isInWater() && !isInLava() && !isElytraFlying()) {
                forward = moveForward = undampedFlightForward;
            }
        }
        if (usesDonorWaterMotion()) {
            BeeWaterTravel.travel(this, strafe, vertical, forward, getWaterSlowDown());
            return;
        }
        boolean previous = donorDryInput;
        donorDryInput = !world.isRemote && !isBeingRidden() && ResourcefulBeeMoveHelper.isDryFlight(this);
        try {
            super.travel(strafe, vertical, forward);
        } finally {
            donorDryInput = previous;
        }
    }

    void requestFloatingJump() {
        getJumpHelper().setJumping();
        if (runningServerLivingTick) floatingJumpRequested = true;
    }

    @Override
    protected void jump() {
        boolean requestedByFloatGoal = floatingJumpRequested;
        floatingJumpRequested = false;
        if (requestedByFloatGoal && onGround && !isInWater() && !isInLava()
                && !isRiding() && !isBeingRidden() && !isElytraFlying() && !isSprinting()
                && !isPotionActive(MobEffects.JUMP_BOOST) && motionY > getJumpUpwardsMotion()) {
            // Keep the incoming double as in 26.3. Here vanilla's remaining work is
            // marking the bee airborne and posting the Forge hook with the chosen velocity.
            isAirBorne = true;
            ForgeHooks.onLivingJump(this);
            return;
        }
        super.jump();
    }

    @Override
    protected void handleJumpWater() {
        if (usesDonorWaterMotion()) motionY = BeeWaterMotion.jumpVelocity(motionY);
        else super.handleJumpWater();
    }

    private boolean usesDonorWaterMotion() {
        // Keep Forge/FFD contact detection and all passenger, lava and client paths.
        return !world.isRemote && isInWater() && !isInLava() && !isElytraFlying()
                && !isRiding() && !isBeingRidden();
    }

    @Override
    public void moveRelative(float strafe, float vertical, float forward, float gain) {
        if (donorDryInput) ResourcefulBeeMoveHelper.applyDryInput(this, strafe, vertical, forward, gain);
        else super.moveRelative(strafe, vertical, forward, gain);
    }

    @Override
    public void move(MoverType type, double x, double y, double z) {
        // Only dry, self-propelled movement uses the donor collision refinements.
        if (type == MoverType.SELF && (x != 0D || y != 0D || z != 0D) && !isInWater() && !isInLava()) {
            BeeMovementCollision.withDryFlight(this, () -> super.move(type, x, y, z));
        } else {
            super.move(type, x, y, z);
        }
    }

    @Override
    public void onEntityUpdate() {
        boolean previous = runningServerBaseTick;
        runningServerBaseTick = !world.isRemote;
        try {
            super.onEntityUpdate();
        } finally {
            runningServerBaseTick = previous;
        }
    }

    @Override
    public boolean isInsideOfMaterial(Material material) {
        boolean stockInside = super.isInsideOfMaterial(material);
        if (!stockInside || material != Material.WATER || !runningServerBaseTick) return stockInside;
        // For breathing only, remove the legacy extra water above a proven bare source.
        return !BeeWaterContact.isEyeAboveExposedSource(this);
    }

    @Override
    public void setAir(int air) {
        // The 1.12 living base tick writes 300 on its dry-eye branch, but not
        // on the underwater decrement or drown-reset branches. Adapt that write
        // before it hits the data manager; don't reset then undo it each tick.
        if (runningServerBaseTick && air == MAX_AIR) {
            int remaining = getAir();
            if (remaining < MAX_AIR) air = Math.min(MAX_AIR, remaining + 4);
        }
        super.setAir(air);
    }

    @Override
    public void onLivingUpdate() {
        if (world.isRemote) BeeTraitBehavior.clientParticles(this);
        else {
            if (BeeConfig.beesDieInVoid && posY <= FFDHeightHooks.minY(world)) {
                notifyCourierDeparture();
                setDead();
                return;
            }
            // Clear the stale combat references before the vanilla/FFD goals see them.
            if (angerEndTime > 0L && remainingAnger(world.getTotalWorldTime()) == 0) clearAnger();
            courier.tick(this);
            if (ticksExisted % 100 == 0) {
                hiveInRange = false;
                if (disruptorInRange > 0) disruptorInRange--;
            }
            if (ticksExisted % 20 == 0) beekeeperInRange = BeekeeperContent.inRange(world, getPosition());
            if (hiveEntryCooldown > 0) hiveEntryCooldown--;
            if (ticksExisted % 20 == 0 && resourcefulHome != null
                    && world.isBlockLoaded(resourcefulHome) && !BeeReturnGoal.isKnownHive(world.getTileEntity(resourcefulHome))) {
                setHivePos(null);
            }
        }
        observingFlightInput = isServerWorld() && !isBeingRidden();
        runningServerLivingTick = !world.isRemote;
        try {
            super.onLivingUpdate();
        } finally {
            observingFlightInput = freshFlightForward = false;
            runningServerLivingTick = floatingJumpRequested = false;
        }
        if (!world.isRemote) {
            if (getAttackTarget() != null && traits().damageTypes.stream().anyMatch(type -> "explosive".equals(type.type))) {
                explosiveCooldown = 60;
            }
            if (explosiveCooldown > 0) explosiveCooldown--;
        }
    }

    @Override
    protected void collideWithNearbyEntities() {
        super.collideWithNearbyEntities();
        // The last movement hook before EntityAgeable advances age. Emit from the
        // pre-maturation box, as in 26.3, even on the tick this bee becomes adult.
        // Vanilla 1.12 only consumes the inherited forced-growth timer on the client.
        if (forcedAgeTimer > 0 && world instanceof WorldServer) {
            if (forcedAgeTimer % 4 == 0) {
                double x = posX + width * (2D * rand.nextDouble() - 1D);
                double y = posY + height * rand.nextDouble() + 0.5D;
                double z = posZ + width * (2D * rand.nextDouble() - 1D);
                ((WorldServer) world).spawnParticle(EnumParticleTypes.VILLAGER_HAPPY, x, y, z, 1, 0D, 0D, 0D, 0D);
            }
            forcedAgeTimer--;
        }
    }

    public void markInDisruptorRange() { disruptorInRange = Math.min(10, disruptorInRange + 2); }
    public boolean hasDisruptorInRange() { return disruptorInRange > 0; }
    boolean hasHiveInRange() { return hiveInRange; }
    boolean hasBeekeeperInRange() { return beekeeperInRange; }
    boolean hasSquished() { return squished; }
    void markSquished() { squished = true; }

    public static void flagNearHive(World world, BlockPos pos) {
        for (EntityResourcefulBee bee : world.getEntitiesWithinAABB(EntityResourcefulBee.class, new AxisAlignedBB(pos).grow(10D))) {
            bee.hiveInRange = true;
        }
    }

    @Override public void setInWeb() {
        // The built-in Spider ability skips cobweb slowdown; Forge 1.12 exposes a state-less web hook.
        if (definition == null || BeeAbilities.first(this, Type.SPIDER) == null) super.setInWeb();
    }

    @Override
    public ItemStack getPickedResult(RayTraceResult target) {
        Item egg = BeeContent.egg(definition.id());
        return egg == null ? ItemStack.EMPTY : new ItemStack(egg);
    }

    public BeeDefinition definition() { return definition; }
    BeeSculkSpreader sculk() { return sculk; }
    public int numberOfMutations() { return numberOfMutations; }
    void addMutation() { if (numberOfMutations < definition.mutationLimit()) numberOfMutations++; }
    public int pollinationCooldown() { return FfdFlowerSearchClock.get(this); }
    public void setPollinationCooldown(int ticks) { FfdFlowerSearchClock.set(this, ticks); }

    boolean tiredOfLookingForKnownFlower() { return ticksWithoutNectar > 600; }
    void resetNectarSearch() { ticksWithoutNectar = 0; }

    boolean wantsToUseHive() {
        return isEntityAlive() && getAttackTarget() == null && !(hasCourierAbility() && courier.isMember())
                && hiveEntryCooldown == 0 && !isPollinating() && !hasStung() && getAnger() == 0
                && (hasNectar() || ticksWithoutNectar > 3600);
    }

    @Override
    public void setCannotEnterHiveTicks(int ticks) {
        super.setCannotEnterHiveTicks(ticks);
        hiveEntryCooldown = Math.max(0, ticks);
    }

    @Override
    public void onHoneyDelivered() {
        super.onHoneyDelivered();
        numberOfMutations = 0;
        ticksWithoutNectar = 0;
    }

    public void setDipperFlower(BlockPos pos) {
        pollinationGoal.interruptForBlockOrder();
        setFlowerPos(pos);
    }

    public boolean trySetDipperEntityFlower(Entity target) {
        return !world.isRemote && pollinationGoal != null && pollinationGoal.assignEntityFlower(target);
    }

    boolean usesEntityFlowers() { return !definition.entityFlowers().isEmpty(); }

    public boolean isFlower(BlockPos pos) {
        return !usesEntityFlowers() && world.isBlockLoaded(pos) && LegacyBeeIngredients.isFlower(definition.flowers(), world, pos);
    }

    @Override
    public boolean isBreedingItem(ItemStack stack) { return LegacyBeeIngredients.isFeed(definition.feedItems(), stack, world.isRemote); }

    @Override
    public boolean canMateWith(EntityAnimal other) {
        // 26.3 uses one entity class for all RB species. Our per-ID subclasses are only for 1.12 registration.
        return other != this && other instanceof EntityResourcefulBee && isInLove() && other.isInLove();
    }

    @Override
    @Nullable
    public EntityAgeable createChild(EntityAgeable mate) {
        // The generic Animal entry point makes this bee's own species. Only BeeBreedGoal consults the family tree.
        return createSelectedChild(definition);
    }

    @Nullable
    EntityAgeable createSelectedChild(BeeDefinition child) {
        EntityAgeable offspring = (EntityAgeable) EntityList.createEntityByIDFromName(child.id(), world);
        // Expanding the legacy adult dimensions during construction can leave its box off-center.
        // The donor gives event listeners a centered box even before the selected child is made younger.
        if (offspring != null) offspring.setPosition(offspring.posX, offspring.posY, offspring.posZ);
        return offspring;
    }

    @Override
    public void setInLove(@Nullable EntityPlayer player) {
        if (player != null && !(player instanceof FakePlayer)) super.setInLove(player);
    }

    public int getFeedCount() {
        return dataManager.get(FEED_COUNT);
    }

    private void feed(EntityPlayer player, ItemStack stack) {
        if (player.capabilities.isCreativeMode) return;
        stack.shrink(1);
        ItemStack returned = definition.createFeedReturnStack();
        if (!returned.isEmpty()) {
            player.addItemStackToInventory(returned);
            // 1.12 mutates the argument during insertion; drop only the uninserted remainder.
            if (!returned.isEmpty()) player.dropItem(returned, false);
        }
    }

    @Override
    public boolean processInteract(EntityPlayer player, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        if (!isBreedingItem(stack)) return false;
        if (getGrowingAge() == 0 && !isInLove()) {
            if (!world.isRemote) {
                feed(player, stack);
                int feeds = getFeedCount() + 1;
                dataManager.set(FEED_COUNT, feeds);
                if (feeds >= definition.feedAmount()) {
                    setInLove(player);
                }
            }
            return true;
        }
        if (isChild()) {
            if (!world.isRemote) {
                feed(player, stack);
                growFromFood();
            }
            return true;
        }
        return false;
    }

    private void growFromFood() {
        int age = getGrowingAge();
        int growth = (int) ((-age / 20.0D) * 0.1F);
        if (!FFDAgeLock.isLocked(this)) {
            ageUp(growth, true);
            return;
        }
        // FFD's transformed ageUp exits early for a locked mob. The donor's
        // custom food ignores the lock, without disabling it for natural aging.
        int next = Math.min(0, age + growth * 20);
        setGrowingAge(next);
        forcedAge += next - age;
        if (forcedAgeTimer == 0) forcedAgeTimer = 40;
        if (next == 0) setGrowingAge(forcedAge);
    }

    @Override
    public void resetInLove() {
        super.resetInLove();
        dataManager.set(FEED_COUNT, 0);
        breedingResetSerial++;
    }

    private static final class FfdFlowerSearchClock {
        // FFD already mirrors the upstream constructor roll (20 through 60) and server tick countdown.
        // Reuse it for our goal so there is no second roll and the clock stays out of entity NBT.
        private static final Field TICKS = ObfuscationReflectionHelper.findField(
                EntityBee.class, "remainingCooldownBeforeLocatingNewFlower");

        static int get(EntityBee bee) {
            try {
                return TICKS.getInt(bee);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot read the FFD flower search clock", e);
            }
        }

        static void set(EntityBee bee, int ticks) {
            try {
                TICKS.setInt(bee, ticks);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot set the FFD flower search clock", e);
            }
        }
    }

    private static final class LegacyLoveTime {
        private static final Field TICKS = ReflectionHelper.findField(EntityAnimal.class, new String[]{"inLove", "field_70881_d"});

        static int get(EntityAnimal animal) {
            try {
                return TICKS.getInt(animal);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot read the vanilla love timer", e);
            }
        }

        static void set(EntityAnimal animal, int ticks) {
            try {
                TICKS.setInt(animal, ticks);
            } catch (IllegalAccessException e) {
                throw new IllegalStateException("Cannot restore the vanilla love timer", e);
            }
        }
    }

    // FFD checks its private hive field only against FFD tiles. Our goal routes both types of hives,
    // and vanilla-like FFD hives still use this setter when they release our bee.
    @Override
    @Nullable
    public BlockPos getHivePos() { return resourcefulHome; }

    @Override
    public void setHivePos(@Nullable BlockPos pos) {
        resourcefulHome = pos == null ? null : pos.toImmutable();
    }

    @Override
    public void writeEntityToNBT(NBTTagCompound tag) {
        super.writeEntityToNBT(tag);
        if (!world.isRemote) {
            tag.setLong(ANGER_END_TIME, angerEndTime);
            // Older Vintage builds still see a relative timer, even for a save made inside the FFD tick.
            tag.setInteger("Anger", remainingAnger(world.getTotalWorldTime()));
        }
        if (resourcefulHome != null) tag.setLong("ResourcefulHivePos", resourcefulHome.toLong());
        tag.setInteger("NumberOfMutations", numberOfMutations);
        tag.setInteger("FeedCount", getFeedCount());
        tag.setInteger("ResourcefulHiveCooldown", hiveEntryCooldown);
        tag.setInteger("TicksWithoutNectar", ticksWithoutNectar);
        courier.write(tag);
        sculk.write(tag);
    }

    @Override
    public void readEntityFromNBT(NBTTagCompound tag) {
        super.readEntityFromNBT(tag);
        if (!world.isRemote) {
            // FFD has read the legacy relative Anger tag through our setter. An
            // absolute deadline from a newer save overrides that one-time conversion.
            if (tag.hasKey(ANGER_END_TIME, Constants.NBT.TAG_LONG)) angerEndTime = tag.getLong(ANGER_END_TIME);
            int remaining = remainingAnger(world.getTotalWorldTime());
            if (remaining == 0 && (angerEndTime != 0L || getAngerTarget() != null)) clearAnger();
            else super.setAnger(remaining);
        }
        setHivePos(tag.hasKey("ResourcefulHivePos", Constants.NBT.TAG_LONG)
                ? BlockPos.fromLong(tag.getLong("ResourcefulHivePos")) : null);
        numberOfMutations = Math.max(0, tag.getInteger("NumberOfMutations"));
        hiveEntryCooldown = Math.max(0, tag.getInteger("ResourcefulHiveCooldown"));
        // A live entity save has Pos. Occupant snapshots (including FFD hives and old saves)
        // strip it. Coming out starts a new nectar search, without any stay-out cooldown.
        ticksWithoutNectar = tag.hasKey("Pos", Constants.NBT.TAG_LIST) ? Math.max(0, tag.getInteger("TicksWithoutNectar")) : 0;
        courier.read(tag);
        sculk.read(tag);
        // Saved progress can exceed the current threshold (e.g. one feed with an omitted breeding section).
        dataManager.set(FEED_COUNT, Math.max(0, tag.getInteger("FeedCount")));
    }
}
