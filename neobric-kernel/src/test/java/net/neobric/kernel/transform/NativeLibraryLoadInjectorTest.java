/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import net.fabricmc.api.EnvType;

class NativeLibraryLoadInjectorTest {
	@Test
	void guestSystemLoadKeepsItsCallerAndGetsPreparedFirst() {
		byte[] original = hostCalling("load");
		byte[] transformed = new NativeLibraryLoadInjector().transform("example/mod/NativeHost", original,
				new TransformContext(EnvType.CLIENT, false, "named"));
		assertNotSame(original, transformed);
		assertEquals("java/lang/System", systemLoadOwner(transformed, "load"));
		assertTrue(hasCall(transformed, "prepare"));
	}

	@Test
	void guestSystemLoadLibraryIsPreparedToo() {
		byte[] original = hostCalling("loadLibrary");
		byte[] transformed = new NativeLibraryLoadInjector().transform("example/mod/NativeHost", original,
				new TransformContext(EnvType.CLIENT, false, "named"));
		assertEquals("java/lang/System", systemLoadOwner(transformed, "loadLibrary"));
		assertTrue(hasCall(transformed, "prepareLibrary"));
	}

	@Test
	void transformedCallStillGetsItsArgument() throws Exception {
		byte[] original = hostCalling("load");
		byte[] transformed = new NativeLibraryLoadInjector().transform("example/mod/NativeHost", original,
				new TransformContext(EnvType.CLIENT, false, "named"));
		ClassNode node = new ClassNode();
		new ClassReader(transformed).accept(node, 0);
		MethodNode target = node.methods.stream().filter(m -> "load".equals(m.name)).findFirst().orElseThrow();
		new Analyzer<>(new BasicVerifier()).analyze("example/mod/NativeHost", target);
	}

	@Test
	void nativeLoadFailuresAreCaughtInTheGuestMethod() {
		byte[] original = hostCalling("load");
		byte[] transformed = new NativeLibraryLoadInjector().transform("example/mod/NativeHost", original,
				new TransformContext(EnvType.CLIENT, false, "named"));
		ClassNode node = new ClassNode();
		new ClassReader(transformed).accept(node, 0);
		MethodNode target = node.methods.stream().filter(m -> "load".equals(m.name)).findFirst().orElseThrow();
		assertTrue(target.tryCatchBlocks.stream().anyMatch(t -> "java/lang/UnsatisfiedLinkError".equals(t.type)));
	}

	@Test
	void kernelClassesAreLeftAlone() {
		byte[] original = hostCalling("load");
		assertEquals(original, new NativeLibraryLoadInjector().transform("net.neobric.kernel.interop.SomeLoader", original,
				new TransformContext(EnvType.CLIENT, false, "named")));
	}

	private static boolean hasCall(byte[] bytes, String name) {
		ClassNode node = new ClassNode();
		new ClassReader(bytes).accept(node, 0);
		for (var method : node.methods) {
			for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
				if (insn instanceof MethodInsnNode call && name.equals(call.name)) return true;
			}
		}
		return false;
	}

	private static String systemLoadOwner(byte[] bytes, String name) {
		ClassNode node = new ClassNode();
		new ClassReader(bytes).accept(node, 0);
		for (var method : node.methods) {
			for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
				if (insn instanceof MethodInsnNode call && name.equals(call.name) && "java/lang/System".equals(call.owner)) {
					return call.owner;
				}
			}
		}
		return null;
	}

	private static byte[] hostCalling(String methodName) {
		ClassWriter writer = new ClassWriter(0);
		writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "example/mod/NativeHost", null, "java/lang/Object", null);
		MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "load",
				"(Ljava/lang/String;)V", null, null);
		method.visitCode();
		method.visitVarInsn(Opcodes.ALOAD, 0);
		method.visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", methodName, "(Ljava/lang/String;)V", false);
		method.visitInsn(Opcodes.RETURN);
		method.visitMaxs(1, 1);
		method.visitEnd();
		writer.visitEnd();
		return writer.toByteArray();
	}
}
