/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Routes guest calls to LWJGL's {@code glShaderSource} through {@link GlShaderCompat}, which adds a harmless
 * {@code gl_Position} write to vertex shaders that lack one. Generic: no mod id or shader path is named here.
 */
public final class GlShaderSourceInjector implements ClassTransformer {
	private static final String HELPER = "net/neobric/kernel/interop/GlShaderCompat";
	private static final String CHAR_SEQ = "(ILjava/lang/CharSequence;)Ljava/lang/CharSequence;";
	private static final String BYTE_BUFFER = "(ILjava/nio/ByteBuffer;)Ljava/nio/ByteBuffer;";

	@Override public String name() { return "neobric-gl-shader-compat"; }

	@Override public AnchorSet anchors() {
		return AnchorSet.scanned("any mod may compile a GLSL shader; only LWJGL glShaderSource calls are edited");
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
				if (!"glShaderSource".equals(call.name)) continue;
				if (call.owner == null || !call.owner.startsWith("org/lwjgl/opengl/GL")) continue;
				String patchedDesc = switch (call.desc) {
					case "(ILjava/lang/CharSequence;)V" -> CHAR_SEQ;
					case "(ILjava/nio/ByteBuffer;)V" -> BYTE_BUFFER;
					default -> null;
				};
				if (patchedDesc == null) continue;
				method.instructions.insertBefore(insn,
						new MethodInsnNode(Opcodes.INVOKESTATIC, HELPER, "patchSource", patchedDesc, false));
				changed = true;
			}
		}
		if (!changed) return classBytes;
		ClassWriter writer = new ClassWriter(0);
		node.accept(writer);
		return writer.toByteArray();
	}
}
