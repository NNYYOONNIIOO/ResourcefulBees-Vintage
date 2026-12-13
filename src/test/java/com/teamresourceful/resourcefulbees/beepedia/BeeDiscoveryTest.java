package com.teamresourceful.resourcefulbees.beepedia;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ResourceLocation;
import org.junit.Test;

import static org.junit.Assert.*;

public class BeeDiscoveryTest {
    private static final ResourceLocation COAL = new ResourceLocation("resourcefulbees:coal_bee");
    private static final ResourceLocation CUSTOM = new ResourceLocation("pack:bee/temporarily_disabled");

    @Test public void persistsTheFirstDiscoveryTimeAndUnregisteredIds() {
        BeeDiscovery book = new BeeDiscovery();
        assertTrue(book.discover(COAL, 142L));
        assertFalse(book.discover(COAL, 900L));
        assertTrue(book.discover(CUSTOM, 176L));
        BeeDiscovery reread = BeeDiscovery.read(book.write());
        assertEquals(142L, reread.when(COAL).getAsLong());
        assertEquals(176L, reread.when(CUSTOM).getAsLong());
        assertEquals(book.entries(), reread.entries());
    }

    @Test public void removalAndRelearningDoNotAffectOtherBees() {
        BeeDiscovery book = new BeeDiscovery();
        book.discover(COAL, 111L);
        book.discover(CUSTOM, 222L);
        assertTrue(book.forget(COAL));
        assertFalse(book.forget(COAL));
        assertFalse(book.when(COAL).isPresent());
        assertTrue(book.discover(COAL, 333L));
        assertEquals(333L, book.when(COAL).getAsLong());
        assertEquals(222L, book.when(CUSTOM).getAsLong());
        assertTrue(book.clear());
        assertFalse(book.clear());
        assertTrue(book.write().hasNoTags());
    }

    @Test public void ignoresInvalidIdsAndTypes() {
        NBTTagCompound malformed = new NBTTagCompound();
        malformed.setLong("wrong id", 9L);
        malformed.setLong("abc", 8L);
        malformed.setString(COAL.toString(), "10");
        assertTrue(BeeDiscovery.read(malformed).entries().isEmpty());
        assertTrue(BeeDiscovery.read(null).entries().isEmpty());
    }
}
