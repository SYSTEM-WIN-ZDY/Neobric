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
import net.neobric.kernel.interop.GlShaderCompat;

class GlShaderSourceInjectorTest {
	private static final int GL_VERTEX_SHADER = 0x8B31;
	private static final int GL_FRAGMENT_SHADER = 0x8B30;
	private static final String TF_SHADER = "#version 330\nin vec3 Position;\nout vec3 Position_0;\nvoid main() {\n    Position_0 = Position;\n}\n";

	@Test
	void transformFeedbackVertexShaderGetsHarmlessPositionWrite() {
		GlShaderCompat.noteShaderType(GL_VERTEX_SHADER);
		CharSequence patched = GlShaderCompat.patchSource(1, TF_SHADER);
		assertTrue(patched.toString().contains("gl_Position = vec4(0.0);"));
		assertTrue(patched.toString().contains("Position_0 = Position;"));
	}

	@Test
	void shadersThatAlreadyWritePositionAreLeftAlone() {
		String source = "#version 330\nvoid main() { gl_Position = vec4(1.0); }";
		GlShaderCompat.noteShaderType(GL_VERTEX_SHADER);
		assertEquals(source, GlShaderCompat.patchSource(1, source).toString());
	}

	@Test
	void nonVertexShadersAreLeftAlone() {
		GlShaderCompat.noteShaderType(GL_FRAGMENT_SHADER);
		assertEquals(TF_SHADER, GlShaderCompat.patchSource(1, TF_SHADER).toString());
	}

	@Test
	void createShaderCallsAreInstrumentedToRecordTheRealType() {
		byte[] host = hostCallingGlShaderSource();
		byte[] transformed = new GlShaderSourceInjector().transform("example/mod/ShaderHost", host,
				new TransformContext(EnvType.CLIENT, false, "named"));
		ClassNode node = new ClassNode();
		new ClassReader(transformed).accept(node, 0);
		boolean noted = false;
		for (var method : node.methods)
			for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext())
				if (insn instanceof MethodInsnNode call && "noteShaderType".equals(call.name)) noted = true;
		assertTrue(noted);
	}

	@Test
	void guestGlShaderSourceCallsAreRoutedThroughTheHelper() {
		byte[] original = hostCallingGlShaderSource();
		byte[] transformed = new GlShaderSourceInjector().transform("example/mod/ShaderHost", original,
				new TransformContext(EnvType.CLIENT, false, "named"));
		assertNotSame(original, transformed);
		ClassNode node = new ClassNode();
		new ClassReader(transformed).accept(node, 0);
		boolean routed = false;
		for (var method : node.methods) {
			for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
				if (insn instanceof MethodInsnNode call && "patchSource".equals(call.name)) routed = true;
			}
		}
		assertTrue(routed);
	}

	@Test
	void originalCallStillGetsBothArguments() throws Exception {
		byte[] original = hostCallingGlShaderSource();
		byte[] transformed = new GlShaderSourceInjector().transform("example/mod/ShaderHost", original,
				new TransformContext(EnvType.CLIENT, false, "named"));
		ClassNode node = new ClassNode();
		new ClassReader(transformed).accept(node, 0);
		MethodNode target = node.methods.stream().filter(m -> "compile".equals(m.name)).findFirst().orElseThrow();
		// BasicVerifier rejects operand-stack underflow — the bug this guards against left only the CharSequence
		// on the stack for the original (I, CharSequence)V call, crashing the game with VerifyError.
		new Analyzer<>(new BasicVerifier()).analyze("example/mod/ShaderHost", target);
	}

	@Test
	void kernelClassesAreLeftAlone() {
		byte[] original = hostCallingGlShaderSource();
		assertEquals(original, new GlShaderSourceInjector().transform("net.neobric.kernel.interop.SomeShader", original,
				new TransformContext(EnvType.CLIENT, false, "named")));
	}

	private static byte[] hostCallingGlShaderSource() {
		ClassWriter writer = new ClassWriter(0);
		writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, "example/mod/ShaderHost", null, "java/lang/Object", null);
		MethodVisitor method = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "compile",
				"(ILjava/lang/CharSequence;)V", null, null);
		method.visitCode();
		method.visitLdcInsn(GL_VERTEX_SHADER);
		method.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL20C", "glCreateShader", "(I)I", false);
		method.visitInsn(Opcodes.POP);
		method.visitVarInsn(Opcodes.ILOAD, 0);
		method.visitVarInsn(Opcodes.ALOAD, 1);
		method.visitMethodInsn(Opcodes.INVOKESTATIC, "org/lwjgl/opengl/GL20C", "glShaderSource",
				"(ILjava/lang/CharSequence;)V", false);
		method.visitInsn(Opcodes.RETURN);
		method.visitMaxs(2, 2);
		method.visitEnd();
		writer.visitEnd();
		return writer.toByteArray();
	}
}
