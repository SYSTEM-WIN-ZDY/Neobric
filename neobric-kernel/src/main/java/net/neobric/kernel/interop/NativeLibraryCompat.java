/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.interop;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import net.neobric.kernel.util.Caught;
import net.neobric.kernel.util.NeobricLog;

/**
 * Makes a desktop-native library loadable on Android where it can be by rewriting glibc DT_NEEDED names in the file
 * before the guest's own {@code System.load} / {@code System.loadLibrary} call.
 *
 * <p>Crucially this class never performs the load itself. JNI native methods are bound to the classloader of the
 * class that calls System.load, so a helper that loads on a mod's behalf leaves that mod's native methods unbound —
 * JNA, for example, then dies with "UnsatisfiedLinkError: getNativeVersion()". The transformer inserts a call to
 * {@link #prepare(String)} / {@link #prepareLibrary(String)} before the original call and leaves that call in place.
 *
 * <p>Replacements are same-length byte arrays so the ELF string table and every offset stay valid. Only ELF files
 * that actually contain one of the names are touched; a library that still cannot load gets its original error.
 */
public final class NativeLibraryCompat {
	public static final String PROPERTY = "neobric.androidNativeCompat";

	/** Each mapping must have identical byte lengths. Trailing NULs are alignment padding inside DT_NEEDED. */
	private static final Mapping[] MAPPINGS = {
			new Mapping("libpthread.so.0", "libc.so"),
			new Mapping("libc.so.6", "libc.so"),
			new Mapping("libdl.so.2", "libc.so"),
			new Mapping("librt.so.1", "libc.so"),
			new Mapping("libm.so.6", "libm.so"),
			new Mapping("ld-linux-aarch64.so.1", "libc.so"),
			new Mapping("libcrypto.so.3", "libcrypto.so"),
			new Mapping("libssl.so.3", "libssl.so"),
	};
	/** Whether the most recent prepare() on this thread actually rewrote the file; drives call-site fail-soft. */
	private static final ThreadLocal<Boolean> PATCHED = ThreadLocal.withInitial(() -> false);

	private NativeLibraryCompat() { }

	private record Mapping(byte[] from, byte[] to, String name) {
		Mapping(String from, String to) {
			this(padded(from, from.length() + 1), padded(to, from.length() + 1), from);
		}
	}

	private static byte[] padded(String s, int length) {
		byte[] bytes = s.getBytes(StandardCharsets.US_ASCII);
		byte[] out = new byte[length];
		System.arraycopy(bytes, 0, out, 0, bytes.length);
		return out;
	}

	private static boolean enabled() {
		return !"off".equalsIgnoreCase(System.getProperty(PROPERTY, "on"));
	}

	/** Patches the named file in place and returns the path unchanged, so the caller can still load it itself. */
	public static String prepare(String path) {
		PATCHED.set(false);
		try {
			if (path != null && !path.isEmpty()) PATCHED.set(patch(Path.of(path)));
		} catch (IOException | RuntimeException unpatchable) {
			Caught.warn(unpatchable, "[Neobric/Native] could not patch %s", path);
		}
		return path;
	}

	/**
	 * Called from the guest's own catch block. Only a library we rewrote is allowed to degrade: a library we never
	 * touched still throws its original UnsatisfiedLinkError, so a genuine failure is never hidden.
	 */
	public static void onLoadFailure(UnsatisfiedLinkError error) {
		boolean wasPatched = PATCHED.get();
		PATCHED.set(false);
		if (!wasPatched || "off".equalsIgnoreCase(System.getProperty(PROPERTY + ".failSoft", "on"))) throw error;
		NeobricLog.warn("[Neobric/Native] desktop library still cannot load on Android (%s); the mod will run without it",
				error.getMessage());
	}

	/** Patches the file that java.library.path would resolve for this name, then returns the name unchanged. */
	public static String prepareLibrary(String name) {
		PATCHED.set(false);
		try {
			if (name == null || name.isEmpty()) return name;
			String mapped = System.mapLibraryName(name);
			String searchPath = System.getProperty("java.library.path", "");
			for (String dir : searchPath.split(File.pathSeparator)) {
				Path candidate = Path.of(dir.isEmpty() ? "." : dir, mapped);
				if (Files.isRegularFile(candidate)) {
					PATCHED.set(patch(candidate));
					return name;
				}
			}
		} catch (IOException | RuntimeException unpatchable) {
			Caught.warn(unpatchable, "[Neobric/Native] could not patch library %s", name);
		}
		return name;
	}

	private static boolean patch(Path file) throws IOException {
		if (!enabled() || !Files.isRegularFile(file)) return false;
		byte[] bytes = Files.readAllBytes(file);
		if (bytes.length < 4 || bytes[0] != 0x7f || bytes[1] != 'E' || bytes[2] != 'L' || bytes[3] != 'F') return false;
		boolean changed = false;
		for (Mapping mapping : MAPPINGS) {
			int at;
			while ((at = indexOf(bytes, mapping.from())) >= 0) {
				System.arraycopy(mapping.to(), 0, bytes, at, mapping.to().length);
				changed = true;
			}
		}
		if (!changed) return false;
		Files.write(file, bytes);
		NeobricLog.info("[Neobric/Native] patched DT_NEEDED glibc names in %s to bionic equivalents", file.getFileName());
		return true;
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
