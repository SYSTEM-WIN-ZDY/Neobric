/* Copyright 2026 The Forbric Project. Licensed under the Apache License, Version 2.0. */
package net.forbric.kernel.fabric;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.fabricmc.api.EnvType;

/**
 * A mod rebuilt with a nested jar of the SAME byte length is a different mod: the extraction cache must re-read it.
 * Size alone let a stale nested jar stay on the classpath, so Fabric mods got yesterday's classes and mixins after an
 * update until they happened to change the jar's length too.
 */
class NestedJarExtractionTest {
	@TempDir Path work;

	@Test void aSameLengthReplacementNestedJarIsExtractedAgain() throws Exception {
		byte[] first = "nested-one-00000000000000000000000000000000".getBytes(StandardCharsets.UTF_8);
		byte[] second = "nested-two-00000000000000000000000000000000".getBytes(StandardCharsets.UTF_8);
		assertEquals(first.length, second.length, "the premise: a replacement the old size-only cache could not see");

		Path mods = Files.createDirectories(work.resolve("mods"));
		Path cache = work.resolve("cache");
		Path parent = jar(mods.resolve("parent.jar"), first);

		FabricModDiscovery discovery = new FabricModDiscovery(EnvType.SERVER, cache);
		Path extracted = discovery.extract(parent, "nested.jar", "parent");
		assertNotNull(extracted);
		assertArrayEquals(first, Files.readAllBytes(extracted));

		jar(parent, second);
		Path again = new FabricModDiscovery(EnvType.SERVER, cache).extract(parent, "nested.jar", "parent");
		assertNotNull(again);
		assertEquals(extracted, again, "the same cache entry is replaced, not shadowed");
		assertArrayEquals(second, Files.readAllBytes(again), "the rebuilt nested jar replaced the cached bytes");
	}

	private static Path jar(Path target, byte[] nested) throws Exception {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (JarOutputStream out = new JarOutputStream(bytes)) {
			out.putNextEntry(new JarEntry("nested.jar"));
			out.write(nested);
			out.closeEntry();
		}
		Files.write(target, bytes.toByteArray());
		return target;
	}
}
