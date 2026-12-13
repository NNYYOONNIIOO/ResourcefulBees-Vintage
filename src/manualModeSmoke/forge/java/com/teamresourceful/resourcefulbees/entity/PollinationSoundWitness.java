package com.teamresourceful.resourcefulbees.entity;

import com.google.gson.Gson;
import com.teamresourceful.resourcefulbees.registry.PortContent;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.client.event.sound.PlaySoundSourceEvent;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import paulscode.sound.Library;
import paulscode.sound.SoundSystem;
import paulscode.sound.SoundSystemConfig;
import paulscode.sound.Source;
import xy177.farmersfuturedelight.common.entity.EntityBee;
import xy177.farmersfuturedelight.common.registry.FFDSounds;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Observes real pollination packets, their resolved clips, and the playing Forge client's sound sources. */
final class PollinationSoundWitness {
    private static final Gson JSON = new Gson();
    private static final String NATIVE_EVENT = FFDSounds.BEE_POLLINATE.getSoundName().toString();
    private static final String PORT_EVENT = "resourcefulbees:entity.bee.pollinate";
    private final WorldServer world;
    private final EntityPlayerMP player;
    private final BlockPos resourceful, nativeFlower;
    private final Receiver audio;
    private int stage, ticks;
    private EntityBee bee;

    PollinationSoundWitness(WorldServer world, EntityPlayerMP player, BlockPos center, Receiver audio) {
        this.world = world;
        this.player = player;
        this.resourceful = center;
        this.nativeFlower = center.south(10);
        this.audio = audio;
        world.setWorldTime(6000);
        world.getGameRules().setOrCreateGameRule("doMobSpawning", "false");
        for (int x = -2; x <= 16; ++x) for (int z = -2; z <= 12; ++z) {
            world.setBlockState(center.add(x, -1, z), Blocks.GRASS.getDefaultState(), 2);
        }
        preparePen(resourceful, false);
        preparePen(nativeFlower, true);
        listen(resourceful, 14);
        spawn(false);
    }

    private void preparePen(BlockPos flower, boolean nativeBee) {
        for (int x = -2; x <= 2; ++x) for (int z = -2; z <= 2; ++z) for (int y = 0; y <= 4; ++y) {
            boolean wall = Math.abs(x) == 2 || Math.abs(z) == 2 || y == 4;
            world.setBlockState(flower.add(x, y, z), (wall ? Blocks.GLASS : Blocks.AIR).getDefaultState(), 2);
        }
        world.setBlockState(flower, (nativeBee ? Blocks.RED_FLOWER : Blocks.COAL_BLOCK).getDefaultState(), 3);
    }

    private void listen(BlockPos flower, int distance) {
        player.connection.setPlayerLocation(flower.getX() + .5 + distance, flower.getY(), flower.getZ() + .5, 90F, 0F);
    }

    private void spawn(boolean nativeBee) {
        Entity entity = nativeBee ? new EntityBee(world) : EntityList.createEntityByIDFromName(PortContent.COAL_BEE, world);
        require(entity instanceof EntityBee && (entity instanceof EntityResourcefulBee) != nativeBee, "wrong pollinating bee type");
        bee = (EntityBee) entity;
        BlockPos flower = nativeBee ? nativeFlower : resourceful;
        bee.setPosition(flower.getX() + .5, flower.getY() + 1.5, flower.getZ() + .5);
        bee.getRNG().setSeed(2783L);
        bee.enablePersistence();
        require(world.spawnEntity(bee) && bee.getFlowerPos() == null && !bee.hasNectar(), "bee must start searching naturally");
    }

    boolean advance(List<String> rows) {
        require(++ticks <= 1300, "missing audible source for stage " + stage + "; pollinating=" + bee.isPollinating()
                + ", flower=" + bee.getFlowerPos() + ", nectar=" + bee.hasNectar() + ", xy=" + bee.getPositionVector());
        for (Sample sample; (sample = audio.samples.poll()) != null;) {
            boolean nativeBee = stage == 2;
            BlockPos flower = nativeBee ? nativeFlower : resourceful;
            if (Math.abs(sample.x - flower.getX() - .5) > 2 || Math.abs(sample.z - flower.getZ() - .5) > 2) continue;
            boolean far = stage == 0;
            if (far ? sample.distance <= 12 || sample.distance >= 16 : sample.distance < 4 || sample.distance > 8) continue;
            require(!bee.hasNectar() && flower.equals(bee.getFlowerPos()) && bee.isPollinating(), "sound was not during natural hover");
            String label = nativeBee ? "ffd-near" : far ? "resourceful-far" : "resourceful-near";
            rows.add("pollination-sound " + JSON.toJson(new Row(label, ticks, sample)));
            ++stage;
            if (far) listen(resourceful, 6);
            else {
                bee.setDead();
                if (nativeBee) return true;
                listen(nativeFlower, 6);
                spawn(true);
            }
        }
        return false;
    }

    static final class Receiver {
        private final Queue<Sample> samples = new ConcurrentLinkedQueue<>();
        private final List<Pending> pending = new ArrayList<>();

        void onSound(PlaySoundSourceEvent event) {
            ISound sound = event.getSound();
            String id = sound.getSoundLocation().toString();
            if (!(NATIVE_EVENT.equals(id) || PORT_EVENT.equals(id))) return;
            SoundSystem system = ObfuscationReflectionHelper.getPrivateValue(SoundManager.class, event.getManager(), "field_148620_e");
            require(system != null, "Missing real client sound engine");
            pending.add(new Pending(system, event.getUuid(), sound));
        }

        void collect() {
            synchronized (SoundSystemConfig.THREAD_SYNC) {
                for (Iterator<Pending> it = pending.iterator(); it.hasNext();) {
                    Pending next = it.next();
                    Library library = ObfuscationReflectionHelper.getPrivateValue(SoundSystem.class, next.system, "soundLibrary");
                    Source source = library == null ? null : library.getSources().get(next.name);
                    if (source != null && source.playing() && source.getDistanceFromListener() > 0) {
                        samples.add(new Sample(next.sound, source, library));
                        it.remove();
                    } else if (++next.age > 30) {
                        throw new IllegalStateException("No playing Paulscode source for received pollination sound");
                    }
                }
            }
        }
    }

    private static final class Pending {
        final SoundSystem system;
        final String name;
        final ISound sound;
        int age;
        Pending(SoundSystem system, String name, ISound sound) {
            this.system = system;
            this.name = name;
            this.sound = sound;
        }
    }

    private static final class Row {
        final String stage;
        final int worldTicks;
        final Sample source;
        Row(String stage, int worldTicks, Sample source) {
            this.stage = stage;
            this.worldTicks = worldTicks;
            this.source = source;
        }
    }

    private static final class Sample {
        final String event, clip, category, backend;
        final float x, z, distance, radius, gain, volume, pitch;
        final int attenuation;
        Sample(ISound sound, Source source, Library library) {
            this.event = sound.getSoundLocation().toString();
            clip = sound.getSound().getSoundLocation().toString();
            category = sound.getCategory().getName();
            backend = library.getClass().getName();
            x = sound.getXPosF();
            z = sound.getZPosF();
            distance = source.getDistanceFromListener();
            radius = source.distOrRoll;
            gain = source.gain;
            volume = sound.getVolume();
            pitch = sound.getPitch();
            attenuation = source.attModel;
        }
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException(reason);
    }
}
