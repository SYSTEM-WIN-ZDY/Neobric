/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import net.fabricmc.api.EnvType;
import net.neobric.kernel.interop.GuestFailureSoft;

class GuestFailureSoftInjectorTest {
	@Test
	void strictModeRethrows() {
		RuntimeException game = new RuntimeException("game");
		System.setProperty("neobric.guestFailureSoft.strict", "true");
		try {
			assertThrows(RuntimeException.class, () -> GuestFailureSoft.onException(game));
		} finally {
			System.clearProperty("neobric.guestFailureSoft.strict");
		}
	}

	@Test
	void guestExceptionsAreIgnored() {
		RuntimeException guest = new RuntimeException("null config");
		guest.setStackTrace(new StackTraceElement[] {
				new StackTraceElement("net.minecraft.world.entity.Entity", "tick", "Entity.java", 1),
				new StackTraceElement("team.creative.itemphysiclite.ItemPhysicLite", "hook", "ItemPhysicLite.java", 2)
		});
		GuestFailureSoft.onException(guest); // must not throw
	}

	@Test
	void targetMethodIsWrappedAndVerifies() throws Exception {
		byte[] original = stubData();
		byte[] changed = new GuestFailureSoftInjector().transform("net.minecraft.network.syncher.SynchedEntityData",
				original, new TransformContext(EnvType.CLIENT, false, "named"));
		assertNotSame(original, changed);
		ClassNode node = new ClassNode();
		new ClassReader(changed).accept(node, 0);
		MethodNode method = node.methods.stream().filter(m -> "assignValues".equals(m.name)).findFirst().orElseThrow();
		assertTrue(method.tryCatchBlocks.stream().anyMatch(t -> "java/lang/RuntimeException".equals(t.type)));
		new Analyzer<>(new BasicVerifier()).analyze("net/minecraft/network/syncher/SynchedEntityData", method);
	}

	private static byte[] stubData() {
		ClassWriter cw = new ClassWriter(0);
		cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "net/minecraft/network/syncher/SynchedEntityData", null, "java/lang/Object", null);
		MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "assignValues", "(Ljava/util/List;)V", null, null);
		mv.visitCode();
		mv.visitInsn(Opcodes.RETURN);
		mv.visitMaxs(1, 2);
		mv.visitEnd();
		cw.visitEnd();
		return cw.toByteArray();
	}
}
