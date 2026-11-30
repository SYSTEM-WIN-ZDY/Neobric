/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.interop;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

import net.neobric.kernel.util.NeobricLog;

/**
 * Adds a harmless {@code gl_Position} write to vertex shaders that do not have one.
 *
 * <p>Some GL wrappers (SFPEW / MobileGL on Android) require every linked vertex shader to write
 * {@code gl_Position}. Transform-feedback / compute-style shaders legitimately never do: their only outputs are
 * captured varyings, so there is no clip-space position to produce. The wrapper rejects such shaders at link time
 * with "vertex shaders never write gl_Position" even though the program is valid and useful.
 *
 * <p>Writing {@code gl_Position = vec4(0.0);} in the shader satisfies the wrapper without changing transform-feedback
 * results (gl_Position is not a captured varying) and is a no-op on desktop GL. Only vertex shaders that lack any
 * mention of gl_Position are touched; everything else is returned untouched.
 */
public final class GlShaderCompat {
	public static final String PROPERTY = "neobric.glShaderCompat";
	private static final int GL_VERTEX_SHADER = 0x8B31;
	private static final String POSITION = "gl_Position";
	private static final String WRITE = "\n\tgl_Position = vec4(0.0);\n";
	/** The real GLenum passed to glCreateShader, remembered for the matching glShaderSource call. */
	private static final ThreadLocal<Integer> LAST_TYPE = ThreadLocal.withInitial(() -> -1);

	private GlShaderCompat() { }

	/** Called immediately before a guest's glCreateShader(type); the argument is a GLenum, not a shader handle. */
	public static void noteShaderType(int type) {
		LAST_TYPE.set(type);
	}

	private static boolean isVertex() {
		return LAST_TYPE.get() == GL_VERTEX_SHADER;
	}

	private static boolean enabled() {
		return !"off".equalsIgnoreCase(System.getProperty(PROPERTY, "on"));
	}

	public static CharSequence patchSource(int shaderType, CharSequence source) {
		if (!enabled() || !isVertex() || source == null) return source;
		String text = source.toString();
		if (text.contains(POSITION)) return source;
		String patched = withPositionWrite(text);
		if (patched == null) return source;
		NeobricLog.info("[Neobric/GL] vertex shader without gl_Position got a harmless write for transform-feedback/shader wrappers");
		return patched;
	}

	public static ByteBuffer patchSource(int shaderType, ByteBuffer source) {
		if (!enabled() || !isVertex() || source == null) return source;
		ByteBuffer view = source.duplicate();
		byte[] bytes = new byte[view.remaining()];
		view.get(bytes);
		String text = new String(bytes, StandardCharsets.UTF_8);
		if (text.contains(POSITION)) return source;
		String patched = withPositionWrite(text);
		if (patched == null) return source;
		NeobricLog.info("[Neobric/GL] vertex shader without gl_Position got a harmless write for transform-feedback/shader wrappers");
		return StandardCharsets.UTF_8.encode(patched);
	}

	/** Inserts the write as the first statement of main(), or just before the last brace as a fallback. */
	private static String withPositionWrite(String text) {
		int main = text.indexOf("void main");
		if (main >= 0) {
			int brace = text.indexOf('{', main + "void main".length());
			if (brace >= 0) return text.substring(0, brace + 1) + WRITE + text.substring(brace + 1);
		}
		int last = text.lastIndexOf('}');
		return last < 0 ? null : text.substring(0, last) + WRITE + text.substring(last);
	}
}
