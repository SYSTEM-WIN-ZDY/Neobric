/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Prepares desktop .so files before a guest's own {@code System.load} / {@code System.loadLibrary} call.
 *
 * <p>The original call stays in the guest class: JNI native methods bind to the classloader of the class that
 * calls System.load, so replacing that call with a helper broke JNA (its native methods stayed unbound and
 * "getNativeVersion()" threw). We only patch the file in place, then let the guest load it itself and get its
 * original error if it still cannot load.
 */
public final class NativeLibraryLoadInjector implements ClassTransformer {
	private static final String HELPER = "net/neobric/kernel/interop/NativeLibraryCompat";
	private static final String PREPARE_DESC = "(Ljava/lang/String;)Ljava/lang/String;";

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
				String prepare;
				if ("load".equals(call.name) && "(Ljava/lang/String;)V".equals(call.desc)) prepare = "prepare";
				else if ("loadLibrary".equals(call.name) && "(Ljava/lang/String;)V".equals(call.desc)) prepare = "prepareLibrary";
				else continue;
				// One String argument: DUP -> [path, path] -> prepare(path)path -> [path, prepared]
				// -> SWAP, POP -> [prepared]. DUP2 would be invalid on a single category-1 value.
				method.instructions.insertBefore(insn, new InsnNode(Opcodes.DUP));
				method.instructions.insertBefore(insn,
						new MethodInsnNode(Opcodes.INVOKESTATIC, HELPER, prepare, PREPARE_DESC, false));
				method.instructions.insertBefore(insn, new InsnNode(Opcodes.SWAP));
				method.instructions.insertBefore(insn, new InsnNode(Opcodes.POP));
				method.maxStack += 1;
				changed = true;
			}
		}
		if (!changed) return classBytes;
		ClassWriter writer = new ClassWriter(0);
		node.accept(writer);
		return writer.toByteArray();
	}
}
