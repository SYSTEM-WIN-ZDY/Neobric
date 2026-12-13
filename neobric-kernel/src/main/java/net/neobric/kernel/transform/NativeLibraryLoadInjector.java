/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.transform;

import java.util.List;

import net.neobric.kernel.util.Caught;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TryCatchBlockNode;

/**
 * Prepares desktop .so files before a guest's own {@code System.load} / {@code System.loadLibrary} call and lets a
 * library we rewrote still fail softly, so a mod's own fatal handler cannot crash the game over a missing Android
 * symbol. An untouched library still throws its original error.
 *
 * <p>The original call stays in the guest class: JNI native methods bind to the classloader of the class that calls
 * System.load, so replacing that call with a helper broke JNA. We only patch the file in place and catch the call
 * site's UnsatisfiedLinkError. Frames are recomputed because the catch adds a branch target.
 */
public final class NativeLibraryLoadInjector implements ClassTransformer {
	private static final String HELPER = "net/neobric/kernel/interop/NativeLibraryCompat";
	private static final String PREPARE_DESC = "(Ljava/lang/String;)Ljava/lang/String;";
	private static final String FAIL_DESC = "(Ljava/lang/UnsatisfiedLinkError;)V";

	@Override public String name() { return "neobric-native-library-compat"; }

	@Override public AnchorSet anchors() {
		return AnchorSet.scanned("any mod may load a native library; only calls naming java/lang/System are edited");
	}

	@Override
	public byte[] transform(String className, byte[] classBytes, TransformContext context) {
		if (classBytes == null || classBytes.length == 0 || className.startsWith("net.neobric.kernel.")) return classBytes;
		ClassNode node = new ClassNode();
		new ClassReader(classBytes).accept(node, ClassReader.SKIP_FRAMES);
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
				wrap(method, insn, prepare);
				changed = true;
			}
		}
		if (!changed) return classBytes;
		ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_FRAMES) {
			@Override protected String getCommonSuperClass(String type1, String type2) {
				try { return super.getCommonSuperClass(type1, type2); }
				catch (Throwable unavailable) { Caught.expected(unavailable); return "java/lang/Object"; }
			}
		};
		node.accept(writer);
		return writer.toByteArray();
	}

	private static void wrap(MethodNode method, AbstractInsnNode call, String prepare) {
		LabelNode start = new LabelNode();
		LabelNode end = new LabelNode();
		LabelNode handler = new LabelNode();
		LabelNode after = new LabelNode();

		method.instructions.insertBefore(call, start);
		// One String argument: DUP -> [path, path] -> prepare(path)path -> [path, prepared] -> SWAP, POP -> [prepared].
		method.instructions.insertBefore(call, new InsnNode(Opcodes.DUP));
		method.instructions.insertBefore(call,
				new MethodInsnNode(Opcodes.INVOKESTATIC, HELPER, prepare, PREPARE_DESC, false));
		method.instructions.insertBefore(call, new InsnNode(Opcodes.SWAP));
		method.instructions.insertBefore(call, new InsnNode(Opcodes.POP));

		// Keep the original call inside the try range so its failure reaches our catch. Insert after `call`
		// in order by chaining, since repeated insert(at, x) puts each new node immediately after `at`.
		AbstractInsnNode at = call;
		for (AbstractInsnNode next : List.of(end, new JumpInsnNode(Opcodes.GOTO, after), handler,
				new MethodInsnNode(Opcodes.INVOKESTATIC, HELPER, "onLoadFailure", FAIL_DESC, false), after)) {
			method.instructions.insert(at, next);
			at = next;
		}
		method.tryCatchBlocks.add(new TryCatchBlockNode(start, end, handler, "java/lang/UnsatisfiedLinkError"));
	}
}
