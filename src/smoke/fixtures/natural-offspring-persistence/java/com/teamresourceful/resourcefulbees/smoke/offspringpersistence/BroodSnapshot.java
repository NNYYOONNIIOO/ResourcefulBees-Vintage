package com.teamresourceful.resourcefulbees.smoke.offspringpersistence;

import com.teamresourceful.resourcefulbees.entity.EntityResourcefulBee;
import net.minecraft.entity.EntityList;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.Constants.NBT;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/** Same fields from a live registered bee and from its actual chunk NBT. */
final class BroodSnapshot {
    static final String COAL = "resourcefulbees:coal_bee";
    static final String SKELETON = "resourcefulbees:skeleton_bee";
    static final String WITHER = "resourcefulbees:wither_bee";
    static final String PARTIAL_COAL = "partialCoal", LOVE_WITHER = "loveWither";
    static final Set<String> SPECIES = new HashSet<>(Arrays.asList(COAL, SKELETON, WITHER));

    final long worldTick;
    final Map<String, Bee> bees = new TreeMap<>();

    BroodSnapshot(long worldTick) { this.worldTick = worldTick; }

    Map<String, String> rolesByUuid() {
        Map<String, String> roles = new TreeMap<>();
        bees.forEach((role, bee) -> require(roles.putIfAbsent(bee.uuid, role) == null, "Repeated UUID: " + bee.uuid));
        return roles;
    }

    static final class Bee {
        final String uuid, species, loveCause;
        final int age, inLove, feedCount;
        final boolean persistent;
        final Integer ticksExisted; // runtime only; this counter is not saved

        private Bee(NBTTagCompound tag, Integer ticksExisted) {
            require(tag.hasUniqueId("UUID") && tag.hasKey("id", NBT.TAG_STRING)
                            && tag.hasKey("Age", NBT.TAG_INT) && tag.hasKey("InLove", NBT.TAG_INT)
                            && tag.hasKey("FeedCount", NBT.TAG_INT) && tag.hasKey("PersistenceRequired", NBT.TAG_BYTE),
                    "Missing vanilla or Resourceful Bees NBT fields: " + tag.getString("id"));
            uuid = tag.getUniqueId("UUID").toString();
            species = tag.getString("id");
            loveCause = tag.hasUniqueId("LoveCause") ? tag.getUniqueId("LoveCause").toString() : null;
            age = tag.getInteger("Age");
            inLove = tag.getInteger("InLove");
            feedCount = tag.getInteger("FeedCount");
            persistent = tag.getBoolean("PersistenceRequired");
            this.ticksExisted = ticksExisted;
        }

        static Bee disk(NBTTagCompound tag) { return new Bee(tag, null); }

        static Bee live(EntityResourcefulBee bee) {
            NBTTagCompound tag = new NBTTagCompound();
            require(bee.isEntityAlive() && !bee.isAIDisabled() && bee.writeToNBTOptional(tag),
                    "Missing, dead, AI-disabled or non-serializable bee");
            Bee sample = new Bee(tag, bee.ticksExisted);
            require(sample.uuid.equals(bee.getUniqueID().toString())
                            && sample.species.equals(String.valueOf(EntityList.getKey(bee)))
                            && sample.species.equals(bee.definition().id().toString())
                            && sample.age == bee.getGrowingAge() && (sample.age < 0) == bee.isChild()
                            && sample.feedCount == bee.getFeedCount()
                            && (sample.inLove > 0) == bee.isInLove() && sample.persistent == bee.isNoDespawnRequired(),
                    "Live state disagrees with serialized state for " + sample.species);
            return sample;
        }

        void expectAfter(Bee earlier, long entityTicks, String where) {
            String label = where + " " + species;
            require(earlier != null && uuid.equals(earlier.uuid) && species.equals(earlier.species),
                    label + " UUID or species changed");
            long expectedLove = Math.max(0, earlier.inLove - entityTicks);
            require(persistent == earlier.persistent && inLove == expectedLove && feedCount == earlier.feedCount
                            && Objects.equals(loveCause, earlier.loveCause),
                    label + " persistence/attribution/feed or love timer changed (love " + inLove
                            + " != " + expectedLove + " after " + entityTicks + " ticks)");
            long expected = earlier.age < 0 ? Math.min(0, earlier.age + entityTicks)
                    : Math.max(0, earlier.age - entityTicks);
            require(age == expected, label + " age " + age + " != " + expected + " after " + entityTicks + " ticks");
        }
    }

    static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
