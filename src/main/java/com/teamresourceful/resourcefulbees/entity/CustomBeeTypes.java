package com.teamresourceful.resourcefulbees.entity;

import com.teamresourceful.resourcefulbees.data.BeeDefinition;
import com.teamresourceful.resourcefulbees.registry.BeeContent;
import net.minecraft.util.ResourceLocation;
import net.minecraft.world.World;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;

import static org.objectweb.asm.Opcodes.*;

/** Minecraft 1.12 serializes the entity ID from its concrete class; each custom bee needs its own type. */
public final class CustomBeeTypes {
    private final TypeLoader loader = new TypeLoader();

    public Class<? extends EntityResourcefulBee> create(ResourceLocation id, int discriminator) {
        String name = "com/teamresourceful/resourcefulbees/entity/custom/EntityConfiguredBee$" + discriminator;
        String superclass = Type.getInternalName(EntityResourcefulBee.class);
        Type world = Type.getType(World.class);
        Type definition = Type.getType(BeeDefinition.class);
        ClassWriter writer = new ClassWriter(0);
        writer.visit(V1_8, ACC_PUBLIC | ACC_FINAL | ACC_SUPER, name, null, superclass, null);
        MethodVisitor init = writer.visitMethod(ACC_PUBLIC, "<init>", Type.getMethodDescriptor(Type.VOID_TYPE, world), null, null);
        init.visitCode();
        init.visitVarInsn(ALOAD, 0);
        init.visitVarInsn(ALOAD, 1);
        init.visitLdcInsn(id.getResourceDomain());
        init.visitLdcInsn(id.getResourcePath());
        Type string = Type.getType(String.class);
        init.visitMethodInsn(INVOKESTATIC, Type.getInternalName(BeeContent.class), "definition",
                Type.getMethodDescriptor(definition, string, string), false);
        init.visitMethodInsn(INVOKESPECIAL, superclass, "<init>", Type.getMethodDescriptor(Type.VOID_TYPE, world, definition), false);
        init.visitInsn(RETURN);
        init.visitMaxs(4, 2);
        init.visitEnd();
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        return loader.define(name.replace('/', '.'), bytes).asSubclass(EntityResourcefulBee.class);
    }

    private static final class TypeLoader extends ClassLoader {
        TypeLoader() { super(EntityResourcefulBee.class.getClassLoader()); }
        Class<?> define(String name, byte[] bytes) { return defineClass(name, bytes, 0, bytes.length); }
    }
}
