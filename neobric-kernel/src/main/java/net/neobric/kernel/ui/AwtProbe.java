/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.ui;

import net.neobric.kernel.util.Caught;

/**
 * Whether this JVM can draw the forked confirmation window, without ever throwing when java.desktop is absent.
 *
 * <p>Android launchers and trimmed jlink images may have no {@code java.awt} at all. Asking
 * {@code GraphicsEnvironment.isHeadless()} there throws NoClassDefFoundError — an Error that escapes the game's
 * catch-all and turns an otherwise healthy launch into a crash report. No AWT means no window, exactly like a
 * headless desktop: the question is then asked in the game's own screen or only logged, never lost.
 */
public final class AwtProbe {
	private static final boolean HEADLESS = probeHeadless();

	private AwtProbe() { }

	private static boolean probeHeadless() {
		try {
			return java.awt.GraphicsEnvironment.isHeadless();
		} catch (Throwable absent) {
			Caught.expected(absent);
			return true;
		}
	}

	public static boolean headless() {
		return HEADLESS;
	}

	/** A macOS client keeps AWT headless on purpose and still forks a window that draws. */
	public static boolean canShowWindow() {
		if (!HEADLESS) return true;
		try {
			return net.neobric.kernel.boot.MacAwtBootstrap.usesHeadlessFonts();
		} catch (Throwable absent) {
			Caught.expected(absent);
			return false;
		}
	}
}
