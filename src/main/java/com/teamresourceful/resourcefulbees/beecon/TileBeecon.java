package com.teamresourceful.resourcefulbees.beecon;

import com.teamresourceful.resourcefulbees.config.BeeconConfig;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.honey.TileHoneyTank;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.potion.Potion;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ITickable;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.fluids.FluidStack;
import net.minecraftforge.fluids.capability.CapabilityFluidHandler;
import net.minecraftforge.fluids.capability.IFluidHandler;
import net.minecraftforge.fluids.capability.IFluidTankProperties;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDSounds;
import xy177.farmersfuturedelight.core.FFDHeightHooks;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

public final class TileBeecon extends TileHoneyTank implements ITickable {
    public static final int CAPACITY = 64_000;
    public static final int MIN_RANGE = 10, MAX_RANGE = 50;
    private final Set<BeeconEffect> selected = new LinkedHashSet<>();
    private int range = MIN_RANGE;
    private boolean players;
    private boolean active;
    private boolean fluidDirty;

    public TileBeecon() { super(CAPACITY, true); }

    public int range() { return range; }
    public boolean targetsPlayers() { return players; }
    public boolean active() { return active; }
    public List<BeeconEffect> availableEffects() { return BeeconEffect.forFluid(tank.getFluid()); }
    public boolean selected(BeeconEffect effect) { return selected.contains(effect); }

    public int drainAmount() {
        double sum = BeeconConfig.beeconBaseDrain;
        for (BeeconEffect effect : selected) sum += effect.cost;
        return Math.toIntExact(Math.round(sum * (range * BeeconConfig.beeconRangeMultiplier * 0.10D)));
    }

    @Override public void update() {
        if (world == null || world.isRemote) return;
        pullFromBelow();
        if (active) {
            int drain = drainAmount();
            if (drain > 0 && tank.getFluidAmount() >= drain) tank.drain(drain, true);
        }
        long now = world.getTotalWorldTime();
        if (machineHoneyIntakeChanged() || (fluidDirty && now % 5 == 0)) {
            syncTank();
            fluidDirty = false;
        }
        if (now % 80 != 0 || tank.getFluidAmount() == 0) return;
        AxisAlignedBB flat = new AxisAlignedBB(pos).grow(range);
        // The 26.3 effect box ends at the highest buildable block Y, not the exclusive build limit.
        AxisAlignedBB area = new AxisAlignedBB(flat.minX, FFDHeightHooks.minY(world), flat.minZ,
                flat.maxX, FFDHeightHooks.maxYExclusive(world) - 1, flat.maxZ);
        if (!players) {
            List<EntityBee> bees = world.getEntitiesWithinAABB(EntityBee.class, area);
            for (EntityBee bee : bees) {
                if (bee instanceof EntityResourcefulBee) ((EntityResourcefulBee) bee).markInDisruptorRange();
            }
            if (active) applyEffects(bees);
        } else if (active) applyEffects(world.getEntitiesWithinAABB(EntityPlayer.class, area));
        IBlockState state = world.getBlockState(pos);
        if (active && state.getBlock() instanceof BlockBeecon && state.getValue(BlockBeecon.SOUND)) {
            world.playSound(null, pos, FFDSounds.BEACON_AMBIENT, SoundCategory.BLOCKS, 1F, 1F);
        }
    }

    private void applyEffects(List<? extends EntityLivingBase> targets) {
        for (EntityLivingBase target : targets) for (BeeconEffect effect : selected) {
            new BeeconPotionPulse(effect.potion).applyTo(target);
        }
    }

    private void pullFromBelow() {
        int limit = Math.min(BeeconConfig.beeconPullAmount, CAPACITY - tank.getFluidAmount());
        if (limit <= 0) return;
        BlockPos below = pos.down();
        if (!world.isBlockLoaded(below)) return;
        TileEntity tile = world.getTileEntity(below);
        if (tile == null) return;
        IFluidHandler source = tile.getCapability(CapabilityFluidHandler.FLUID_HANDLER_CAPABILITY, EnumFacing.UP);
        if (source == null || source == tank) return;
        for (IFluidTankProperties properties : source.getTankProperties()) {
            FluidStack stored = properties.getContents();
            if (stored == null || stored.amount <= 0 || !tank.canFillFluidType(stored)) continue;
            FluidStack request = new FluidStack(stored, Math.min(limit, stored.amount));
            FluidStack simulated = source.drain(request, false);
            // Arrange the legacy simulation/commit in the same order as the source transaction. Never
            // consume from an incompatible lower tank, or ask it for more than our tank will accept.
            if (simulated == null || simulated.amount <= 0 || simulated.amount > request.amount
                    || !simulated.isFluidEqual(request) || tank.fill(simulated, false) != simulated.amount) continue;
            FluidStack taken = source.drain(simulated, true);
            if (taken == null || taken.amount <= 0) continue;
            int inserted = tank.fill(taken, true);
            if (inserted < taken.amount) source.fill(new FluidStack(taken, taken.amount - inserted), true);
            return;
        }
    }

    @Override protected void tankChanged() {
        markDirty();
        fluidDirty = true;
        refreshActiveState();
    }

    private void refreshActiveState() {
        boolean was = active;
        int drain = drainAmount();
        active = !selected.isEmpty() && drain > 0 && tank.getFluidAmount() >= drain;
        if (active != was && world != null && !world.isRemote) {
            IBlockState state = world.getBlockState(pos);
            if (state.getBlock() instanceof BlockBeecon && state.getValue(BlockBeecon.SOUND)) {
                world.playSound(null, pos, active ? FFDSounds.BEACON_ACTIVATE : FFDSounds.BEACON_DEACTIVATE,
                        SoundCategory.BLOCKS, 1F, 1F);
            }
        }
    }

    public enum Setting { SOUND, BEAM, TARGET, RANGE, EFFECT_ON, EFFECT_OFF }

    void change(Setting setting, int value, float cost) {
        if (world == null || world.isRemote) return;
        boolean changed;
        switch (setting) {
            case BEAM:
            case SOUND:
                IBlockState state = world.getBlockState(pos);
                if (state.getBlock() instanceof BlockBeecon) world.setBlockState(pos,
                        state.withProperty(setting == Setting.BEAM ? BlockBeecon.BEAM : BlockBeecon.SOUND, value == 1));
                return;
            case RANGE:
                int previous = range;
                range = Math.max(MIN_RANGE, Math.min(MAX_RANGE, value));
                changed = previous != range;
                break;
            case TARGET:
                changed = players != (value == 1);
                players = value == 1;
                break;
            case EFFECT_ON:
            case EFFECT_OFF:
                Potion potion = Potion.getPotionById(value);
                if (potion == null || !Float.isFinite(cost)) return;
                BeeconEffect effect = new BeeconEffect(potion, cost);
                if (setting == Setting.EFFECT_ON) changed = availableEffects().contains(effect) && selected.add(effect);
                else changed = selected.remove(effect);
                break;
            default: return;
        }
        if (changed) {
            markDirty();
            refreshActiveState();
            syncTank();
        }
    }

    private NBTTagCompound writeSettings(NBTTagCompound tag) {
        tag.setInteger("range", range);
        tag.setBoolean("isActive", active);
        tag.setString("target", players ? "player" : "bee");
        NBTTagList effects = new NBTTagList();
        for (BeeconEffect effect : selected) {
            NBTTagCompound data = new NBTTagCompound();
            data.setString("effect", effect.id().toString());
            data.setFloat("drain", effect.cost);
            effects.appendTag(data);
        }
        tag.setTag("activeEffects", effects);
        return tag;
    }

    private void readSettings(NBTTagCompound tag) {
        range = Math.max(MIN_RANGE, Math.min(MAX_RANGE, tag.getInteger("range")));
        active = tag.getBoolean("isActive");
        players = "player".equals(tag.getString("target"));
        selected.clear();
        NBTTagList values = tag.getTagList("activeEffects", Constants.NBT.TAG_COMPOUND);
        for (int i = 0; i < values.tagCount(); i++) {
            NBTTagCompound data = values.getCompoundTagAt(i);
            Potion potion = Potion.REGISTRY.getObject(new ResourceLocation(data.getString("effect")));
            float cost = data.getFloat("drain");
            if (potion != null && Float.isFinite(cost)) selected.add(new BeeconEffect(potion, cost));
        }
    }

    @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) { return writeSettings(super.writeToNBT(tag)); }
    @Override public void readFromNBT(NBTTagCompound tag) { super.readFromNBT(tag); readSettings(tag); }
    @Override public NBTTagCompound getUpdateTag() { return writeSettings(super.getUpdateTag()); }
    @Override public void handleUpdateTag(NBTTagCompound tag) { super.handleUpdateTag(tag); readSettings(tag); }
}
