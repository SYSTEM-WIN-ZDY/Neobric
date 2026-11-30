/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.mixin;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

import net.neobric.kernel.mixin.NativeCallInlining.Callee;

class NativeCallInliningRefusalTest {
	private static Callee calleeWithSuperCall() {
		ClassNode owner = new ClassNode();
		owner.name = "example/Host";
		MethodNode method = new MethodNode();
		method.name = "helper";
		method.desc = "()V";
		method.access = Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC;
		method.instructions.add(new MethodInsnNode(Opcodes.INVOKESPECIAL, "example/Parent", "base", "()V", false));
		method.instructions.add(new InsnNode(Opcodes.RETURN));
		return new Callee(owner, method, null, false);
	}

	@Test
	void aSuperCallIsFineWhenTheBodyStaysInItsOwnClass() {
		assertNull(NativeCallInlining.refusal(calleeWithSuperCall(), "example/Host"));
	}

	@Test
	void aSuperCallStillRefusesWhenTheBodyWouldMoveToAnotherClass() {
		String refused = NativeCallInlining.refusal(calleeWithSuperCall(), "example/Other");
		assertTrue(refused != null && refused.contains("non-virtual"), String.valueOf(refused));
	}
}
