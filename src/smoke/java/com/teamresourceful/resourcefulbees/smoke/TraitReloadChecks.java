package com.teamresourceful.resourcefulbees.smoke;

import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.client.BeepediaCatalogSmoke;
import com.teamresourceful.resourcefulbees.data.BeeTraitData;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerInteractionManager;
import net.minecraft.util.DamageSource;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.FMLLog;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static com.teamresourceful.resourcefulbees.smoke.CoalSmokeMod.require;

final class TraitReloadChecks {
    static final ResourceLocation OVERLAY = PortContent.id("bee_ward");
    static final ResourceLocation ABILITY = new ResourceLocation("rbtest", "nested/dry_guard");
    static final ResourceLocation MARKER = new ResourceLocation("rbtest", "nested/marker");
    private volatile boolean clientOverlay, clientReset, disconnected, initialClientChecked, resetStarted;
    private boolean overlayStarted, initialChecked, rollbackChecked;

    boolean done() { return disconnected; }

    void observe(Entity entity) {
        BeeTraitData client = BeeTraitRuntime.current(true);
        if (entity == null) {
            if (resetStarted && client == null) disconnected = true;
            return;
        }
        if (!(entity instanceof EntityResourcefulBee) || client == null) return;
        EntityResourcefulBee bee = (EntityResourcefulBee) entity;
        if (!initialClientChecked) {
            require(bee.isEntityInvulnerable(DamageSource.CACTUS), "Client did not receive the login profile");
            initialClientChecked = true;
        }
        if (!clientOverlay && client.traitIds().contains(MARKER)) {
            require(BeeTraitRuntime.current(false) != client, "Integrated client did not decode a separate packet snapshot");
            require(!bee.isEntityInvulnerable(DamageSource.CACTUS) && bee.isEntityInvulnerable(DamageSource.IN_FIRE),
                    "Client-side entity did not rebind its profile");
            BeepediaCatalogSmoke.verifyReloaded(OVERLAY, MARKER, true);
            clientOverlay = true;
        } else if (clientOverlay && !clientReset && !client.traitIds().contains(MARKER)) {
            require(bee.isEntityInvulnerable(DamageSource.CACTUS) && !bee.isEntityInvulnerable(DamageSource.IN_FIRE),
                    "Client-side profile did not return to its original state");
            BeepediaCatalogSmoke.verifyReloaded(OVERLAY, MARKER, false);
            clientReset = true;
        }
    }

    boolean readyToLeave() { return clientReset; }

    void serverTick(WorldServer world, EntityPlayerMP player, EntityResourcefulBee bee) throws IOException {
        require(bee != null && bee.isEntityAlive(), "Trait reload fixture bee died or unloaded");
        BeeTraitData active = BeeTraitRuntime.current(false);
        require(active != null, "World did not load the initial server trait snapshot");
        Path pack = world.getSaveHandler().getWorldDirectory().toPath().resolve("datapacks/fixture");
        Path metadata = pack.resolve("pack.mcmeta");
        Path guard = pack.resolve("data/resourcefulbees/resourcefulbees/traits/bee_ward.json");
        Path marker = pack.resolve("data/rbtest/resourcefulbees/traits/nested/marker.json");
        Path ability = pack.resolve("data/rbtest/resourcefulbees/abilities/nested/dry_guard.json");
        if (!overlayStarted) {
            if (!initialClientChecked) return;
            require(bee.isEntityInvulnerable(DamageSource.CACTUS) && bee.isEntityInvulnerable(DamageSource.MAGIC)
                            && !bee.isEntityInvulnerable(DamageSource.IN_FIRE), "Unexpected startup trait profile");
            write(metadata, "{\"pack\":{\"description\":\"runtime smoke\",\"min_format\":101,\"max_format\":101}}");
            write(guard, "{\"displayItem\":\"minecraft:sculk_catalyst\",\"damageImmunities\":[\"inFire\",\"onFire\"],"
                    + "\"specialAbilities\":[\"rbtest:nested/dry_guard\"]}");
            write(ability, "{\"type\":\"resourcefulbees:flammable\",\"cooldown\":1,\"duration\":1}");
            write(marker, "{}");
            NonOperator denied = new NonOperator(world);
            require(world.getMinecraftServer().getCommandManager().executeCommand(denied, "/reload") == 0 && denied.denied
                            && BeeTraitRuntime.current(false) == active, "Non-op affected traits through /reload");
            require(world.getMinecraftServer().getCommandManager().executeCommand(player, "/reload") == 1,
                    "Valid datapack reload was not dispatched");
            require(BeeTraitRuntime.current(false) != active && BeeTraitRuntime.current(false).ability(ABILITY) != null
                            && bee.traits().abilities.contains(ABILITY) && !bee.isEntityInvulnerable(DamageSource.CACTUS)
                            && bee.isEntityInvulnerable(DamageSource.IN_FIRE) && bee.isEntityInvulnerable(DamageSource.MAGIC),
                    "Server did not apply the winning trait to the existing bee");
            bee.setNoAI(false);
            bee.setNoGravity(true);
            overlayStarted = true;
            return;
        }
        if (!initialChecked) {
            if (!bee.isBurning() || !clientOverlay) return;
            bee.setNoAI(true);
            bee.setNoGravity(false);
            bee.extinguish();
            initialChecked = true;
        }
        if (!rollbackChecked) {
            write(guard, "{\"damageImmunities\":[\"generic\"],\"specialAbilities\":[\"rbtest:missing\"]}");
            world.getMinecraftServer().getCommandManager().executeCommand(player, "/reload");
            require(BeeTraitRuntime.current(false) == active && bee.isEntityInvulnerable(DamageSource.IN_FIRE)
                            && !bee.isEntityInvulnerable(DamageSource.GENERIC), "Failed trait reload partially published data");
            rollbackChecked = true;
        }
        if (!resetStarted) {
            Files.delete(marker);
            Files.delete(guard);
            Files.delete(ability);
            Files.delete(metadata);
            require(world.getMinecraftServer().getCommandManager().executeCommand(player, "/reload") == 1,
                    "Removing the pack did not reload traits");
            require(BeeTraitRuntime.current(false).ability(ABILITY) == null && bee.isEntityInvulnerable(DamageSource.CACTUS)
                            && !bee.isEntityInvulnerable(DamageSource.IN_FIRE), "Removing pack did not restore local traits");
            resetStarted = true;
            FMLLog.log.info("[trait reload smoke] Server applied a custom ability to a live bee, denied non-op, rolled back an invalid ability and restored the local trait");
        }
    }

    private static void write(Path file, String json) throws IOException {
        Files.createDirectories(file.getParent());
        Files.write(file, json.getBytes(StandardCharsets.UTF_8));
    }

    private static final class NonOperator extends EntityPlayerMP {
        boolean denied;
        NonOperator(WorldServer world) {
            super(world.getMinecraftServer(), world, new GameProfile(UUID.randomUUID(), "RBTraitGuest"), new PlayerInteractionManager(world));
        }
        @Override public void sendMessage(ITextComponent component) {
            denied |= component instanceof TextComponentTranslation
                    && "commands.generic.permission".equals(((TextComponentTranslation) component).getKey());
        }
    }
}
