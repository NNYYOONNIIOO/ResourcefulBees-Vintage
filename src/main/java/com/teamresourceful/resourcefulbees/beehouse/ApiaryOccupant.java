package com.teamresourceful.resourcefulbees.beehouse;

import com.teamresourceful.resourcefulbees.entity.BeeInContainer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.nbt.JsonToNBT;
import net.minecraft.nbt.NBTException;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.Style;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.event.HoverEvent;
import net.minecraft.world.World;
import net.minecraftforge.common.util.Constants;
import xy177.farmersfuturedelight.common.entity.EntityBee;

import javax.annotation.Nullable;
import java.util.UUID;

public final class ApiaryOccupant {
    private final NBTTagCompound entity;
    private final String name;
    private final int duration;
    private int ticks;
    private boolean locked;

    private ApiaryOccupant(NBTTagCompound entity, String name, int duration, int ticks, boolean locked) {
        this.entity = entity;
        this.name = name;
        this.duration = Math.max(0, duration);
        this.ticks = Math.max(0, ticks);
        this.locked = locked;
    }

    @Nullable static ApiaryOccupant capture(EntityBee bee, int occupationTicks) {
        NBTTagCompound entity = BeeInContainer.capture(bee);
        if (entity == null) return null;
        ITextComponent displayName = localizeDefaultName(((Entity) bee).getDisplayName(), entity);
        return new ApiaryOccupant(entity, ITextComponent.Serializer.componentToJson(displayName), occupationTicks, 0, false);
    }

    @Nullable public EntityBee create(World world) {
        try {
            return BeeInContainer.release(new ResourceLocation(entity.getString("id")), entity, world.getTotalWorldTime() - ticks, world);
        } catch (IllegalArgumentException malformedId) {
            return null;
        }
    }

    public UUID id() { return entity.getUniqueId("UUID"); }
    public ITextComponent name() {
        try {
            ITextComponent text = ITextComponent.Serializer.jsonToComponent(name);
            if (text != null) return localizeDefaultName(text, entity);
        } catch (RuntimeException ignored) { /* A renamed or older save may lack a valid name. */ }
        return new TextComponentTranslation("entity.generic.name");
    }

    private static ITextComponent localizeDefaultName(ITextComponent text, NBTTagCompound entity) {
        if (!(text instanceof TextComponentString) || !text.getSiblings().isEmpty()
                || !entity.getString("CustomName").isEmpty()) return text;

        // Legacy Entity#getDisplayName bakes the server's locale into a literal with SHOW_ENTITY metadata.
        // Only replace an unadorned default name proven by that metadata, never a nickname, team decoration,
        // or hand-authored display component. For an old saved name this is a read-only projection.
        Style style = text.getStyle();
        HoverEvent hover = style.getHoverEvent();
        String uuid = entity.getUniqueId("UUID").toString();
        if (!uuid.equals(style.getInsertion()) || hover == null || hover.getAction() != HoverEvent.Action.SHOW_ENTITY
                || !(hover.getValue() instanceof TextComponentString)) return text;
        try {
            NBTTagCompound details = JsonToNBT.getTagFromJson(((TextComponentString) hover.getValue()).getText());
            String type = entity.getString("id");
            if (!uuid.equals(details.getString("id")) || !type.equals(details.getString("type"))
                    || !details.hasKey("name", Constants.NBT.TAG_STRING)
                    || !((TextComponentString) text).getText().equals(details.getString("name"))) return text;
            String registryName = EntityList.getTranslationName(new ResourceLocation(type));
            if (registryName != null) {
                return new TextComponentTranslation("entity." + registryName + ".name").setStyle(style);
            }
        } catch (NBTException | IllegalArgumentException invalid) {
            // Unknown or malformed legacy metadata is not proof of a vanilla display name.
        }
        return text;
    }

    boolean nectar() { return entity.getBoolean("HasNectar"); }
    public boolean locked() { return locked; }
    void toggle() { locked = !locked; }
    public int ticks() { return ticks; }
    public int ticksLeft() { return Math.max(0, duration - ticks); }
    boolean tick() {
        if (ticks < Integer.MAX_VALUE - 1) ticks++;
        return ticks >= duration && !locked;
    }
    public void syncTicks(int raw) { ticks = Math.max(0, raw); }

    NBTTagCompound write() {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setTag("EntityData", entity.copy());
        tag.setString("DisplayName", name);
        tag.setInteger("MinOccupationTicks", duration);
        tag.setInteger("TicksInHive", ticks);
        tag.setBoolean("Locked", locked);
        return tag;
    }

    @Nullable static ApiaryOccupant read(NBTTagCompound tag) {
        NBTTagCompound entity = tag.getCompoundTag("EntityData");
        if (!entity.hasUniqueId("UUID") || !entity.hasKey("id", Constants.NBT.TAG_STRING)) return null;
        String type = entity.getString("id");
        if (type.isEmpty()) return null;
        try {
            new ResourceLocation(type);
        } catch (IllegalArgumentException malformedId) {
            return null;
        }
        return new ApiaryOccupant(entity.copy(), tag.getString("DisplayName"), tag.getInteger("MinOccupationTicks"),
                tag.getInteger("TicksInHive"), tag.getBoolean("Locked"));
    }
}
