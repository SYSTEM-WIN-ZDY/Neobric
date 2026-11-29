/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.interop;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import net.neobric.kernel.util.NeobricLog;

/**
 * Makes a desktop-native library loadable on Android where it can be. Mods built for desktop ship .so files linked
 * against glibc names ({@code libpthread.so.0}, {@code libc.so.6}, ...) which bionic does not have: pthread, dl and rt
 * merged into libc, and the soname is {@code libc.so}. dlopen fails before a single symbol is looked up. Rewriting
 * those DT_NEEDED strings in place is enough for libraries that only use ordinary libc/pthread calls.
 *
 * <p>Replacements are same-length byte arrays so the ELF string table and every offset stay valid. Only ELF files
 * that actually contain one of the names are touched; a library that still cannot load throws the original error.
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
	};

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

	public static void load(String path) {
		Result result = fix(path);
		String fixed = result.path();
		boolean wasPatched = result.patched();
		try {
			System.load(fixed);
		} catch (UnsatisfiedLinkError unavailable) {
			if (!wasPatched || "off".equalsIgnoreCase(System.getProperty(PROPERTY + ".failSoft", "on"))) throw unavailable;
			// A .so built against glibc can still need symbols bionic does not export (stderr, ...). There is no
			// Android build of that library to load instead, so letting the linker error escape makes a mod's own
			// fatal handler crash the whole game. Degrade instead, with the reason in latest.log.
			NeobricLog.warn("[Neobric/Native] %s still cannot load on Android (%s); the mod will run without it",
					path, unavailable.getMessage());
		}
	}

	public static void loadLibrary(String name) {
		System.loadLibrary(name);
	}

	private record Result(String path, boolean patched) { }

	private static Result fix(String path) {
		if (!enabled() || path == null || path.isEmpty()) return new Result(path, false);
		try {
			Path file = Path.of(path);
			if (!Files.isRegularFile(file)) return new Result(path, false);
			byte[] bytes = Files.readAllBytes(file);
			if (bytes.length < 4 || bytes[0] != 0x7f || bytes[1] != 'E' || bytes[2] != 'L' || bytes[3] != 'F') return new Result(path, false);
			boolean changed = false;
			for (Mapping mapping : MAPPINGS) {
				int at;
				while ((at = indexOf(bytes, mapping.from())) >= 0) {
					System.arraycopy(mapping.to(), 0, bytes, at, mapping.to().length);
					changed = true;
				}
			}
			if (!changed) return new Result(path, false);
			Files.write(file, bytes);
			NeobricLog.info("[Neobric/Native] patched DT_NEEDED glibc names in %s to bionic equivalents",
					file.getFileName());
			return new Result(path, true);
		} catch (IOException | RuntimeException unpatchable) {
			// Leave the library alone; System.load still gets its original error and the mod reports it.
			NeobricLog.warn("[Neobric/Native] could not patch %s: %s", path, unpatchable);
		}
		return new Result(path, false);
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
