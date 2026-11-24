/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.util;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URL;

import org.junit.jupiter.api.Test;

/** The release a launcher profile installed, read off the kernel jar's own Maven file name. */
class NeobricBrandingTest {
	@Test void theInstalledJarsFileNameCarriesTheRelease() throws Exception {
		URL installed = new URL("file:/Users/p/Library/Application%20Support/minecraft/libraries/net/neobric/neobric-kernel/"
				+ "0.3.1-beta/neobric-kernel-0.3.1-beta.jar");
		assertEquals("0.3.1-beta", NeobricBranding.versionFrom(null, installed));
		assertEquals("0.4.0", NeobricBranding.versionFrom(null, new URL("file:/C:/mc/libraries/net/neobric/neobric-kernel/0.4.0/neobric-kernel-0.4.0.jar")));
	}

	@Test void theOverrideWinsAndItsLeadingVIsDropped() throws Exception {
		URL installed = new URL("file:/x/neobric-kernel-0.3.1-beta.jar");
		assertEquals("0.3.2", NeobricBranding.versionFrom("v0.3.2", installed));
		assertEquals("0.3.2-beta2", NeobricBranding.versionFrom(" 0.3.2-beta2 ", installed));
	}

	@Test void aPlusInAVersionIsNotDecodedAsASpace() throws Exception {
		URL installed = new URL("file:/x/neobric-kernel-0.3.1+build.5.jar");
		assertEquals("0.3.1+build.5", NeobricBranding.versionFrom(null, installed));
	}

	@Test void classDirectoriesAndForeignJarsTellNothing() throws Exception {
		assertNull(NeobricBranding.versionFrom(null, new URL("file:/repo/neobric-kernel/build/classes/java/main/")));
		assertNull(NeobricBranding.versionFrom(null, new URL("file:/x/some-other.jar")));
		assertNull(NeobricBranding.versionFrom("", null));
	}
}
