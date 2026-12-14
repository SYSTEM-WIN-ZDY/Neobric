/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;

import java.util.List;

import net.neobric.kernel.util.Caught;
import net.neobric.kernel.util.NeobricLog;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;

/**
 * Wraps {@code SynchedEntityData.assignValues} so a runtime exception escaping a guest injector does not
 * disconnect the client at the next entity packet. The game's own exceptions still propagate.
 */
public final class GuestFailureSoftInjector implements ClassTransformer {
	private static final String TARGET = "net.minecraft.network.syncher.SynchedEntityData";
	private static final String METHOD = "assignValues";
	private static final String HELPER = "net/neobric/kernel/interop/GuestFailureSoft";

	@Override public String name() { return "neobric-guest-failure-soft"; }

	@Override public AnchorSet anchors() {
		return AnchorSet.scanned("guest hook failures in synced entity data must not disconnect the client");
	}

	@Override
	public byte[] transform(String className, byte[] classBytes, TransformContext context) {
		if (!TARGET.equals(className) || classBytes == null || classBytes.length == 0) return classBytes;
		if ("off".equalsIgnoreCase(System.getProperty(net.neobric.kernel.interop.GuestFailureSoft.PROPERTY, "on"))) return classBytes;
		ClassNode node = new ClassNode();
		new ClassReader(classBytes).accept(node, ClassReader.SKIP_FRAMES);
		// Only a void method can take the handler's trailing RETURN. Match on the descriptor's return type, never on
		// the name alone: a carrier that added a non-void overload or changed assignValues' return would otherwise
		// wrap the wrong method and emit bytecode that fails verification on every entity-data packet.
		MethodNode method = node.methods.stream()
				.filter(m -> METHOD.equals(m.name) && m.instructions != null && m.instructions.size() > 0
						&& Type.getReturnType(m.desc).getSort() == Type.VOID)
				.findFirst().orElse(null);
		if (method == null) {
			NeobricLog.warn("[Neobric/Guests] %s has no void %s; a guest injector failure there can still disconnect "
					+ "the client", TARGET, METHOD);
			return classBytes;
		}
		for (AbstractInsnNode insn : method.instructions) {
			if (insn instanceof MethodInsnNode call && call.owner.equals(HELPER) && call.name.equals("onException")) return classBytes;   // already wrapped
		}
		LabelNode start = new LabelNode();
		LabelNode end = new LabelNode();
		LabelNode handler = new LabelNode();
		method.instructions.insert(method.instructions.getFirst(), start);
		method.instructions.add(end);
		method.instructions.add(handler);
		method.instructions.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HELPER, "onException",
				"(Ljava/lang/RuntimeException;)V", false));
		method.instructions.add(new org.objectweb.asm.tree.InsnNode(Opcodes.RETURN));
		method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, "java/lang/RuntimeException"));
		ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
			@Override protected String getCommonSuperClass(String a, String b) {
				try { return super.getCommonSuperClass(a, b); }
				catch (Throwable unavailable) { Caught.expected(unavailable); return "java/lang/Object"; }
			}
		};
		node.accept(writer);
		return writer.toByteArray();
	}
}
