/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/** Redirects guest calls to {@code System.load(String)} through {@link NativeLibraryCompat}. */
public final class NativeLibraryLoadInjector implements ClassTransformer {
	private static final String HELPER = "net/neobric/kernel/interop/NativeLibraryCompat";

	@Override public String name() { return "neobric-native-library-compat"; }

	@Override public AnchorSet anchors() {
		return AnchorSet.scanned("any mod may load a native library; only calls naming java/lang/System are edited");
	}

	@Override
	public byte[] transform(String className, byte[] classBytes, TransformContext context) {
		if (classBytes == null || classBytes.length == 0 || className.startsWith("net.neobric.kernel.")) return classBytes;
		ClassNode node = new ClassNode();
		new ClassReader(classBytes).accept(node, 0);
		boolean changed = false;
		for (MethodNode method : node.methods) {
			if (method.instructions == null) continue;
			for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
				if (!(insn instanceof MethodInsnNode call) || call.getOpcode() != Opcodes.INVOKESTATIC) continue;
				if (!"java/lang/System".equals(call.owner)) continue;
				if ("load".equals(call.name) && "(Ljava/lang/String;)V".equals(call.desc)) {
					call.owner = HELPER;
					changed = true;
				}
			}
		}
		if (!changed) return classBytes;
		ClassWriter writer = new ClassWriter(0);
		node.accept(writer);
		return writer.toByteArray();
	}
}
