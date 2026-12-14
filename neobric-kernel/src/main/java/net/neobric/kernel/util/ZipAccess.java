/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.util;

import java.io.IOException;
import java.nio.file.Path;
import java.util.zip.ZipFile;

/**
 * Zip reads that need no zip filesystem provider. Trimmed Android JREs may ship without {@code jdk.zipfs}, in which
 * case {@code FileSystems.newFileSystem(jar, ...)} fails and every pack/metadata check silently says "nothing here".
 * A plain {@link ZipFile} is always available in a JVM that can read a mod jar at all.
 */
public final class ZipAccess {
	private ZipAccess() { }

	public static boolean has(Path jar, String entry) {
		if (jar == null || !java.nio.file.Files.isRegularFile(jar)) return false;
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			return zip.getEntry(entry) != null;
		} catch (Throwable unreadable) {
			Caught.expected(unreadable);
			return false;
		}
	}

	/** True when at least one entry lives under {@code prefix} (which should end with {@code /}). */
	public static boolean hasDirectory(Path jar, String prefix) {
		if (jar == null || !java.nio.file.Files.isRegularFile(jar)) return false;
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			return zip.stream().anyMatch(e -> !e.isDirectory() && e.getName().startsWith(prefix));
		} catch (Throwable unreadable) {
			Caught.expected(unreadable);
			return false;
		}
	}

	public static byte[] read(Path jar, String entry) throws IOException {
		try (ZipFile zip = new ZipFile(jar.toFile())) {
			var e = zip.getEntry(entry);
			if (e == null) return null;
			try (var in = zip.getInputStream(e)) {
				return in.readAllBytes();
			}
		}
	}
}
