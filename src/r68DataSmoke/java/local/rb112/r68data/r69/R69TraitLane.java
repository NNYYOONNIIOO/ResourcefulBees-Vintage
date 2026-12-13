package local.rb112.r68data.r69;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.teamresourceful.resourcefulbees.config.BeeConfig;
import com.teamresourceful.resourcefulbees.data.BeeTraitRuntime;
import com.teamresourceful.resourcefulbees.data.BeeTraits;
import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.EnumPacketDirection;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.network.Packet;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameType;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;

import java.util.Arrays;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

/** One native world tick lane; it neither drives bee AI directly nor uses the connected player as a target. */
public final class R69TraitLane {
    private static final ResourceLocation SPECIES = new ResourceLocation("resourcefulbees", "r68_layer_ordinal_bee");
    private static final ResourceLocation NAMED = new ResourceLocation("resourcefulbees", "r69_aura_named");
    private static final ResourceLocation ORDINAL = new ResourceLocation("resourcefulbees", "r69_aura_ordinal");
    private static final int RANGE = 3, END = 60;
    private static final float WOUNDED = 6F, HEALED = 12F;

    private final WorldServer world;
    private final BlockPos base;
    private final long start;
    private final int frequency;
    private final EntityResourcefulBee bee;
    private final FakePlayer target;
    private int lastOffset, healOffset, beeAgeAtHeal;
    private float healthAfter;

    public R69TraitLane(WorldServer world, EntityPlayerMP player, BlockPos base) throws Exception {
        require(world.isCallingFromMinecraftThread() && player.world == world, "Expected the owning server world thread");
        this.world = world;
        this.base = base.toImmutable();
        start = world.getTotalWorldTime();
        frequency = BeeConfig.auraFrequency;
        require(frequency >= 5 && frequency <= 15, "Expected a normal auraFrequency (5..15)");
        requireFixture(NAMED, "[{\"aura\":\"HEALING\",\"modifier\":2}]");
        requireFixture(ORDINAL, "[{\"aura\":2,\"modifier\":2},{\"aura\":2,\"modifier\":4}]");

        Entity registered = EntityList.createEntityByIDFromName(SPECIES, world);
        require(registered instanceof EntityResourcefulBee && SPECIES.equals(EntityList.getKey(registered)), "Missing tester species " + SPECIES);
        bee = (EntityResourcefulBee) registered;
        bee.enablePersistence();
        bee.setNoGravity(true); // Keep the empty test pocket usable without suppressing native AI.
        target = new HealTarget(world);
        require(target.getMaxHealth() > HEALED, "The target needs room for an unclamped heal");
        target.setHealth(WOUNDED);
        place(bee, this.base.add(8, 2, 0));
        place(target, this.base.add(9, 2, 0));
        requireIsolated();

        boolean ready = false;
        try {
            require(world.spawnEntity(bee) && attached(bee), "Could not attach the tester bee to the world");
            requireProfile(bee.definition().traits(), "startup");
            requireProfile(bee.traits(), "active");
            require(world.spawnEntity(target) && attached(target), "Could not attach the Forge heal target to the world");
            ready = true;
        } finally {
            if (!ready) discardActors();
        }
    }

    public void tick(int offset) throws Exception {
        require(world.isCallingFromMinecraftThread(), "Expected server world END ticks");
        try {
            require(offset == lastOffset + 1 && offset <= END && world.getTotalWorldTime() == start + offset,
                    "Expected consecutive world offsets 1..60; got " + offset);
            lastOffset = offset;
            if (healOffset != 0) return;
            require(attached(bee) && bee.isEntityAlive() && attached(target) && target.isEntityAlive(), "Lost a native witness actor");
            require(frequency == BeeConfig.auraFrequency, "Aura frequency changed during the witness");
            requireIsolated();
            float health = target.getHealth();
            if (health != WOUNDED) {
                require(health == HEALED, "Expected merged natural healing 6 -> 12 HP; got " + health);
                require(bee.ticksExisted > 0 && (bee.ticksExisted + bee.getEntityId()) % frequency == 0,
                        "Target healed outside the tester bee's aura pulse");
                requireProfile(bee.traits(), "pulse");
                healOffset = offset;
                beeAgeAtHeal = bee.ticksExisted;
                healthAfter = health;
                discardActors();
            } else if (offset == END) {
                discardActors();
            }
        } catch (Exception | LinkageError | AssertionError failure) {
            discardActors();
            throw failure;
        }
    }

    public JsonObject evidence() throws Exception {
        require(world.isCallingFromMinecraftThread() && lastOffset == END && world.getTotalWorldTime() == start + END,
                "R69 trait evidence is only available at world offset +60");
        require(healOffset != 0, "No native aura healing observed within 60 world ticks");
        JsonObject result = new JsonObject();
        result.addProperty("scope", "world_healing");
        result.addProperty("species", SPECIES.toString());
        result.addProperty("bee_uuid", bee.getUniqueID().toString());
        result.addProperty("bee_entity_id", bee.getEntityId());
        result.addProperty("target_kind", "forge_fake_player");
        result.addProperty("target_uuid", target.getUniqueID().toString());
        JsonArray traits = new JsonArray();
        traits.add(NAMED.toString());
        traits.add(ORDINAL.toString());
        result.add("traits", traits);
        JsonArray modifiers = new JsonArray();
        modifiers.add(2);
        modifiers.add(4);
        result.add("healing_modifiers", modifiers);
        result.addProperty("aura_range", RANGE);
        result.addProperty("aura_frequency", frequency);
        result.addProperty("start_tick", start);
        result.addProperty("end_tick", start + lastOffset);
        result.addProperty("heal_offset", healOffset);
        result.addProperty("bee_age_at_heal", beeAgeAtHeal);
        result.addProperty("health_before", WOUNDED);
        result.addProperty("health_after", healthAfter);
        return result;
    }

    private static void requireFixture(ResourceLocation id, String auras) {
        JsonObject actual = BeeTraitRuntime.trait(id, false);
        require(actual != null && new JsonParser().parse(auras).equals(actual.get("auras")), "Wrong startup fixture " + id);
    }

    private static void requireProfile(BeeTraits traits, String which) {
        require(traits.auraRange == RANGE && traits.ids.size() == 2 && traits.ids.containsAll(Arrays.asList(NAMED, ORDINAL)),
                "Wrong " + which + " trait IDs or range on the tester bee");
        Set<Integer> modifiers = new TreeSet<>();
        for (BeeTraits.Aura aura : traits.auras) {
            require(aura.type == BeeTraits.Aura.Type.HEALING && !aura.calmingDisabled, "Wrong " + which + " aura type/default");
            modifiers.add(aura.modifier);
        }
        require(traits.auras.size() == 2 && modifiers.equals(new TreeSet<>(Arrays.asList(2, 4))),
                "Expected two merged " + which + " heals [2, 4]; got " + traits.auras.size() + " / " + modifiers);
    }

    private void place(Entity entity, BlockPos pos) {
        require(world.isBlockLoaded(pos), "The R69 test pocket must already be loaded at " + pos);
        entity.setLocationAndAngles(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, 0, 0);
        require(!world.collidesWithAnyBlock(entity.getEntityBoundingBox()) && world.checkNoEntityCollision(entity.getEntityBoundingBox()),
                "The R69 test pocket must be clear at " + pos);
    }

    private void requireIsolated() {
        require(inPocket(bee) && inPocket(target) && bee.getDistanceSq(target) < RANGE * RANGE
                && target.interactionManager.survivalOrAdventure() && !bee.isOnSameTeam(target), "Target outside the native aura test pocket");
        require(world.getEntities(EntityPlayerMP.class, p -> p != target && bee.getDistanceSq(p) < RANGE * RANGE).isEmpty(),
                "A non-fixture player is in the tester aura");
        require(world.getEntities(EntityResourcefulBee.class, other -> {
            if (other == bee || !other.isEntityAlive()) return false;
            BeeTraits traits = other.traits();
            return !traits.auras.isEmpty() && other.getDistanceSq(target) < traits.auraRange * traits.auraRange;
        }).isEmpty(), "A second aura bee can reach the fixture target");
    }

    private boolean inPocket(Entity entity) {
        double dx = entity.posX - (base.getX() + 0.5), dz = entity.posZ - (base.getZ() + 0.5);
        return dx * dx + dz * dz <= 12 * 12;
    }

    private boolean attached(Entity actor) { return world.getEntityByID(actor.getEntityId()) == actor; }

    private void discardActors() {
        if (attached(bee)) world.removeEntityDangerously(bee);
        if (attached(target)) world.removeEntityDangerously(target);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException("[R69 traits] " + message);
    }

    private static final class HealTarget extends FakePlayer {
        HealTarget(WorldServer world) {
            super(world, new GameProfile(UUID.randomUUID(), "R69AuraTarget"));
            // WorldServer sends ordinary particle packets to world players, including this fake. It has no client.
            new NetHandlerPlayServer(world.getMinecraftServer(), new NetworkManager(EnumPacketDirection.SERVERBOUND), this) {
                @Override public void sendPacket(Packet<?> ignored) { }
            };
            interactionManager.setGameType(GameType.SURVIVAL);
        }

        @Override public boolean isSpectatedByPlayer(EntityPlayerMP player) { return false; }
    }
}
