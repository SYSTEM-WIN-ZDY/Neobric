/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.interop;

import net.neobric.kernel.util.NeobricLog;

/**
 * Decides whether a runtime exception that escaped a guest injector may be ignored at a vanilla seam.
 *
 * <p>A mod's hook can throw because ITS OWN state is not ready (a null config, an uninitialised cache). Minecraft
 * treats any exception in packet handling as a protocol error and disconnects, so one mod's bad hook kicks every
 * player. At seams where skipping the hook is safe (synced entity data), an exception whose stack contains guest
 * code is logged and swallowed; one that comes from the game itself is rethrown unchanged.
 */
public final class GuestFailureSoft {
	public static final String PROPERTY = "neobric.guestFailureSoft";

	private GuestFailureSoft() { }

	private static boolean enabled() {
		return !"off".equalsIgnoreCase(System.getProperty(PROPERTY, "on"));
	}

	private static boolean guest(StackTraceElement[] trace) {
		for (StackTraceElement element : trace) {
			String name = element.getClassName();
			if (name.startsWith("net.minecraft.") || name.startsWith("net.neoforged.")
					|| name.startsWith("net.neobric.") || name.startsWith("java.") || name.startsWith("javax."))
				continue;
			return true;
		}
		return false;
	}

	public static void onException(RuntimeException error) {
		if (!enabled() || !guest(error.getStackTrace())) throw error;
		NeobricLog.warn("[Neobric/Guests] ignored a guest injector failure at a vanilla seam (%s: %s); "
				+ "the mod will run without that hook", error.getClass().getSimpleName(), error.getMessage());
	}
}
