package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.config.PortConfig;
import com.teamresourceful.resourcefulbees.registry.BeeSounds;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.ai.EntityAIBase;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class BeePollinationGoal extends EntityAIBase {
    private static final int MAX_SEARCH_TICKS = 600;
    private static final int NEXT_FLOWER_COOLDOWN = 200;
    private static final int MIN_POLLINATION_TICKS = 400;
    private static final List<BlockPos> OFFSETS = pollinationOffsets();
    private final EntityResourcefulBee bee;
    private int elapsed;
    private int pollinationTicks;
    private int lastSound;
    private int nextUpdate;
    @Nullable private Vec3d nextBlockTarget;
    // The address uses the normal saved flower position; only its live identity is process-local.
    private int entityFlower;

    BeePollinationGoal(EntityResourcefulBee bee) {
        this.bee = bee;
        setMutexBits(1);
    }

    @Override
    public boolean shouldExecute() {
        if (bee.world.isRemote || bee.getAnger() > 0 || bee.hasNectar() || bee.pollinationCooldown() > 0
                || bee.getRNG().nextFloat() < 0.7F) return false;
        // Like ModBeePollinateGoal, a populated entity selector takes precedence over block flowers.
        if (bee.usesEntityFlowers()) {
            // A loaded coordinate may outlive its runtime ID. Start with that address, then validate on continuation.
            if (bee.getFlowerPos() != null) return true;
            if (!searchTick()) return false;
            Entity target = findEntityFlower();
            if (target == null) return searchFailed();
            setEntityFlower(target);
            return true;
        }
        // A cached address can start a visit even if its block has changed. The next full
        // selector tick validates it and applies the usual stop cooldown, in either mode.
        if (bee.getFlowerPos() != null) return true;
        if (BeeConfig.manualMode || !searchTick()) return false;
        BlockPos flower = findBlockFlower();
        if (flower == null) return searchFailed();
        bee.setFlowerPos(flower);
        return true;
    }

    private boolean searchTick() { return bee.ticksExisted < 20 || bee.ticksExisted % 5 == 0; }

    private boolean searchFailed() {
        bee.setPollinationCooldown(bee.hasBeekeeperInRange() ? PortConfig.beekeeperCooldown : MAX_SEARCH_TICKS);
        return false;
    }

    @Nullable
    private Entity findEntityFlower() {
        List<Entity> found = bee.world.getEntitiesInAABBexcluding(bee, new AxisAlignedBB(blockAtFeet(bee)).grow(5D),
                this::validEntityFlower);
        Entity first = null;
        long firstSection = Long.MAX_VALUE;
        for (Entity candidate : found) {
            long section = pollinationSectionKey(blockAtFeet(candidate));
            if (first == null || section < firstSection) {
                first = candidate;
                firstSection = section;
            }
        }
        return first;
    }

    private static long pollinationSectionKey(BlockPos pos) {
        // 26.3's AABB query visits increasing X and then packed Z/Y; legacy chunks use signed Z.
        // A tie must preserve the query's within-section insertion order, not pick the nearest entity.
        return ((pos.getX() >> 4) & 0x3FFFFFL) << 42
                | ((pos.getZ() >> 4) & 0x3FFFFFL) << 20
                | ((pos.getY() >> 4) & 0xFFFFFL);
    }

    @Nullable
    private Entity currentEntityFlower() {
        return entityFlower == 0 ? null : bee.world.getEntityByID(entityFlower);
    }

    private boolean validEntityFlower(@Nullable Entity target) {
        return !bee.world.isRemote && target != null && target != bee && target.world == bee.world && target.isEntityAlive()
                && bee.world.getEntityByID(target.getEntityId()) == target && bee.world.isBlockLoaded(blockAtFeet(target))
                && EntityFlowerTags.matches(bee.definition().entityFlowers(), EntityList.getKey(target));
    }

    boolean assignEntityFlower(Entity target) {
        if (!validEntityFlower(target)) return false;
        setEntityFlower(target);
        return true;
    }

    private void setEntityFlower(Entity target) {
        entityFlower = target.getEntityId();
        bee.setFlowerPos(blockAtFeet(target));
    }

    @Nullable
    BlockPos knownFlower() {
        return bee.getFlowerPos();
    }

    void forgetFlower() {
        bee.setFlowerPos(null);
    }

    private void clearTask() {
        if (!BeeConfig.manualMode) {
            forgetFlower();
            entityFlower = 0;
        }
    }

    void interruptForBlockOrder() {
        if (!bee.isPollinating()) return;
        // Keep the registered goal alive until its next selector check, when normal stop uses the new address.
        clearTask();
        bee.setPollinating(false);
    }

    void interruptForDamage() {
        // The donor clears a loose bee's remembered flower even between pollination sessions.
        clearTask();
        if (!BeeConfig.manualMode) nextBlockTarget = null;
        bee.setPollinating(false);
    }

    @Nullable
    private BlockPos findBlockFlower() {
        BlockPos origin = blockAtFeet(bee);
        for (BlockPos offset : OFFSETS) {
            BlockPos target = origin.add(offset);
            if (bee.world.isValid(target) && bee.isFlower(target) && !bee.world.isAirBlock(target)) return target;
        }
        return null;
    }

    @Override
    public boolean shouldContinueExecuting() {
        if (bee.world.isRemote) return false;
        if (!updateDue()) return true;
        BlockPos flower = bee.getFlowerPos();
        if (!bee.isPollinating() || bee.getAnger() > 0 || flower == null) return false;
        if (finished()) return bee.getRNG().nextFloat() < 0.2F;
        if (bee.usesEntityFlowers() ? currentEntityFlower() != null : bee.isFlower(flower)) return true;
        forgetFlower();
        return false;
    }

    @Override
    public void startExecuting() {
        if (bee.world.isRemote) return;
        elapsed = pollinationTicks = lastSound = 0;
        nextUpdate = bee.ticksExisted;
        bee.setPollinating(true);
        bee.resetNectarSearch();
        BlockPos flower = bee.getFlowerPos();
        if (flower != null) bee.getNavigator().tryMoveToXYZ(flower.getX() + 0.5D, flower.getY() + 0.5D,
                flower.getZ() + 0.5D, 1.2D);
    }

    @Override
    public void resetTask() {
        if (bee.world.isRemote) return;
        if (finished()) completeAt(bee.getFlowerPos());
        pollinationTicks = 0;
        bee.setPollinating(false);
        bee.setPollinationCooldown(NEXT_FLOWER_COOLDOWN);
        bee.getNavigator().clearPath();
    }

    private boolean finished() {
        return pollinationTicks > (bee.hasBeekeeperInRange() ? 200 : MIN_POLLINATION_TICKS);
    }

    private void completeAt(@Nullable BlockPos flower) {
        bee.resetNectarSearch();
        bee.setHasNectar(true);
        BeeAbilities.pollinationComplete(bee, flower);
    }

    @Override
    public void updateTask() {
        if (bee.world.isRemote || !bee.isPollinating() || !updateDue()) return;
        // Young even-ID bees can have two consecutive full selector ticks (ages 1 and 2).
        int age = bee.ticksExisted;
        nextUpdate = age + (age == 1 && (bee.getEntityId() & 1) == 0 ? 1 : 2);
        if (++elapsed > MAX_SEARCH_TICKS) {
            clearTask();
        } else if (bee.usesEntityFlowers()) {
            // The entity branch only refreshes the address. It never enters the block-hover/nectar logic.
            if (bee.ticksExisted % 5 == 0) {
                Entity target = currentEntityFlower();
                if (target != null) bee.setFlowerPos(blockAtFeet(target));
                else clearTask();
            }
        } else updateBlockFlower();
    }

    private boolean updateDue() { return bee.ticksExisted - nextUpdate >= 0; }

    private void updateBlockFlower() {
        BlockPos flower = bee.getFlowerPos();
        if (flower == null) return;
        Vec3d home = new Vec3d(flower.getX() + 0.5D, flower.getY() + 1.5D, flower.getZ() + 0.5D);
        if (home.squareDistanceTo(bee.posX, bee.posY, bee.posZ) > 1.0D) {
            nextBlockTarget = home;
            moveTo(home);
            return;
        }
        if (nextBlockTarget == null) nextBlockTarget = home;
        boolean move = true;
        if (nextBlockTarget.squareDistanceTo(bee.posX, bee.posY, bee.posZ) <= 0.1D * 0.1D) {
            move = bee.getRNG().nextInt(25) == 0;
            if (move) {
                nextBlockTarget = home.addVector(blockOffset(), -0.5D, blockOffset());
                bee.getNavigator().clearPath();
            }
            bee.getLookHelper().setLookPosition(home.x, home.y, home.z, bee.getHorizontalFaceSpeed(), bee.getVerticalFaceSpeed());
        }
        if (move) moveTo(nextBlockTarget);
        ++pollinationTicks;
        // The donor consumes a sound roll on every hover update, even inside the cooldown.
        if (bee.getRNG().nextFloat() < 0.05F && pollinationTicks > lastSound + 60) {
            lastSound = pollinationTicks;
            bee.playSound(BeeSounds.POLLINATE, 1.0F, 1.0F);
        }
    }

    private void moveTo(Vec3d target) {
        bee.getMoveHelper().setMoveTo(target.x, target.y, target.z, 0.5D);
    }

    private double blockOffset() { return (bee.getRNG().nextFloat() * 2.0D - 1.0D) * 0.33333334D; }

    private static BlockPos blockAtFeet(Entity entity) {
        // 26.3 blockPosition() floors the raw coordinates; legacy getPosition() adds 0.5 to Y first.
        return new BlockPos(entity);
    }

    private static List<BlockPos> pollinationOffsets() {
        List<BlockPos> offsets = new ArrayList<>();
        for (int y = 0; y <= 5; y = y > 0 ? -y : 1 - y) {
            for (int ring = 0; ring < 5; ring++) {
                for (int x = 0; x <= ring; x = x > 0 ? -x : 1 - x) {
                    for (int z = x < ring && x > -ring ? ring : 0; z <= ring; z = z > 0 ? -z : 1 - z) {
                        offsets.add(new BlockPos(x, y - 1, z));
                    }
                }
            }
        }
        return Collections.unmodifiableList(offsets);
    }
}
