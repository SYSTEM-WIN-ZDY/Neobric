/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

import net.fabricmc.api.EnvType;

class NativeLibraryLoadInjectorTest {
	@Test
	void guestSystemLoadIsRoutedThroughTheAndroidCompatHelper() {
		byte[] original = hostCallingSystemLoad();
		byte[] transformed = new NativeLibraryLoadInjector().transform("example/mod/NativeHost", original,
				new TransformContext(EnvType.CLIENT, false, "named"));
		assertNotSame(original, transformed);
		assertEquals("java/lang/System", systemLoadOwner(original));
		assertEquals("net/neobric/kernel/interop/NativeLibraryCompat", systemLoadOwner(transformed));
	}

	@Test
	void kernelClassesAreLeftAlone() {
		byte[] original = hostCallingSystemLoad();
		assertEquals(original, new NativeLibraryLoadInjector().transform("net.neobric.kernel.interop.SomeLoader", original,
				new TransformContext(EnvType.CLIENT, false, "named")));
	}

	private static String systemLoadOwner(byte[] bytes) {
		ClassNode node = new ClassNode();
		new ClassReader(bytes).accept(node, 0);
		for (var method : node.methods) {
			for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
				if (insn instanceof MethodInsnNode call && "load".equals(call.name)) return call.owner;
			}
		}
		return null;
	}

	private static byte[] hostCallingSystemLoad() {
		ClassWriter writer = new ClassWriter(0);
		writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "example/mod/NativeHost", null, "java/lang/Object", null);
		MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "load",
				"(Ljava/lang/String;)V", null, null);
		method.visitCode();
		method.visitVarInsn(Opcodes.ALOAD, 0);
		method.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "load", "(Ljava/lang/String;)V", false);
		method.visitInsn(Opcodes.RETURN);
		method.visitMaxs(1, 1);
		method.visitEnd();
		writer.visitEnd();
		return writer.toByteArray();
	}
}
