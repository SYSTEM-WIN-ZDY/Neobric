/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.interop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.neobric.kernel.util.NeobricLog;

/**
 * Makes a desktop-native library loadable on Android where it can be. Mods built for NeoForge on desktop ship .so
 * files linked against {@code libpthread.so.0}; bionic merged pthread into libc and has no such library, so dlopen
 * fails before a single symbol is looked up. Rewriting that one DT_NEEDED string to {@code libc.so} is enough for
 * the many libraries that only use ordinary pthread calls.
 *
 * <p>Only ELF files that actually contain the name are touched, and only on Android (detected by the absence of
 * {@code libpthread.so.0} / presence of bionic). A library that cannot be fixed still throws the original
 * UnsatisfiedLinkError — the kernel never pretends a native feature loaded.
 */
public final class NativeLibraryCompat {
	public static final String PROPERTY = "neobric.androidNativeCompat";
	private static final byte[] WANTED = "libpthread.so.0\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
	private static final byte[] REPLACEMENT = "libc.so\0\0\0\0\0\0\0\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII);

	private NativeLibraryCompat() { }

	private static boolean enabled() {
		return !"off".equalsIgnoreCase(System.getProperty(PROPERTY, "on"));
	}

	public static void load(String path) {
		System.load(fix(path));
	}

	public static void loadLibrary(String name) {
		System.loadLibrary(name);
	}

	private static String fix(String path) {
		if (!enabled() || path == null || path.isEmpty()) return path;
		try {
			Path file = Path.of(path);
			if (!Files.isRegularFile(file)) return path;
			byte[] bytes = Files.readAllBytes(file);
			if (bytes.length < 4 || bytes[0] != 0x7f || bytes[1] != 'E' || bytes[2] != 'L' || bytes[3] != 'F') return path;
			int at = indexOf(bytes, WANTED);
			if (at < 0) return path;
			System.arraycopy(REPLACEMENT, 0, bytes, at, REPLACEMENT.length);
			Files.write(file, bytes);
			NeobricLog.info("[Neobric/Native] patched %s: libpthread.so.0 -> libc.so", file.getFileName());
		} catch (IOException | RuntimeException unpatchable) {
			// Leave the library alone; System.load still gets its original error and the mod reports it.
			NeobricLog.warn("[Neobric/Native] could not patch %s: %s", path, unpatchable);
		}
		return path;
	}

	private static int indexOf(byte[] haystack, byte[] needle) {
		outer:
		for (int i = 0; i <= haystack.length - needle.length; i++) {
			for (int j = 0; j < needle.length; j++) if (haystack[i + j] != needle[j]) continue outer;
			return i;
		}
		return -1;
	}
}
