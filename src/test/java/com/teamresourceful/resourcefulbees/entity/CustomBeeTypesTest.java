package com.teamresourceful.resourcefulbees.entity;

import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import org.junit.Test;

import static org.junit.Assert.*;

public class CustomBeeTypesTest {
    @Test public void suppliesDistinctTypesWithForgeConstructors() throws ReflectiveOperationException {
        CustomBeeTypes generated = new CustomBeeTypes();
        Class<? extends EntityResourcefulBee> one = generated.create(new ResourceLocation("pack_a", "my_bee"), 29);
        Class<? extends EntityResourcefulBee> two = generated.create(new ResourceLocation("pack_b", "my_bee"), 30);
        assertNotEquals(one, two);
        assertSame(EntityResourcefulBee.class, one.getSuperclass());
        assertSame(EntityResourcefulBee.class, two.getSuperclass());
        assertSame(one, one.getConstructor(World.class).getDeclaringClass());
        assertSame(two, two.getConstructor(World.class).getDeclaringClass());
    }
}
