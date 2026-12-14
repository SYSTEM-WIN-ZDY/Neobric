/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.interop;

import net.neobric.kernel.boot.KernelModLoader;
import net.neobric.kernel.util.Caught;
import net.neobric.kernel.util.NeobricLog;

/**
 * Calls the client initializer of mods that register it through CreativeCore's {@code ClientLoader} interface.
 *
 * <p>CreativeCore's NeoForge loader ({@code CreativeForgeLoader.registerClient}) wires every registered
 * {@code ClientLoader}'s {@code onInitializeClient} as an {@code FMLClientSetupEvent} listener on that mod's own
 * bus. When the FABRIC build of CreativeCore won multi-loader arbitration, {@code CreativeCore.loader()} is the
 * Fabric copy instead: its {@code registerClient} only appends to a list that its own Fabric client entrypoint
 * drains, so a NeoForge mod such as ItemPhysicLite — which constructs normally and registers itself — never has
 * its {@code onInitializeClient} invoked. Its static {@code CONFIG} stays null and the first render dies with a
 * NullPointerException (e.g. {@code rotateSpeed}).
 *
 * <p>This bridge runs at the same client-setup window and calls any constructed {@code @Mod} instance that
 * implements {@code team.creative.creativecore.client.ClientLoader}, exactly once. It is intentionally generic:
 * nothing here names ItemPhysicLite or any particular config field. Reflection through the supplied classloader
 * keeps the kernel independent of CreativeCore's presence, version and classloader, and an instance is tracked
 * by identity so a mod that is also reached by CreativeCore's own list is not initialised twice.
 */
public final class CreativeCoreClientBridge {
	private CreativeCoreClientBridge() {
	}

	private static final java.util.Set<Object> CALLED =
			java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

	/** Calls {@code onInitializeClient} on every constructed {@code ClientLoader} not already initialised. */
	public static void callClientLoaders(ClassLoader cl) {
		// The NeoForge build of CreativeCore wires every ClientLoader's onInitializeClient as an FMLClientSetupEvent
		// listener on the mod's own bus, which the phase that calls us has already posted. Only the FABRIC build is
		// broken: its registerClient registers commands but never calls onInitializeClient, so the NeoForge mods that
		// registered through it need the bridge. Skip when the Forge loader is in play to avoid a second call (which
		// would fail CreativeConfigRegistry's "default already exists" on CONFIG registration).
		try {
			Class<?> core = Class.forName("team.creative.creativecore.CreativeCore", false, cl);
			Object loader = core.getMethod("loader").invoke(null);
			if (loader == null || !loader.getClass().getName().endsWith("CreativeFabricLoader")) return;
		} catch (ClassNotFoundException | NoSuchMethodException absent) {
			Caught.expected(absent);
			return;
		} catch (Throwable t) {
			Caught.warn(t, "[Neobric/CreativeCore] could not identify the active loader — skipping client bridge");
			return;
		}

		Class<?> clientLoader;
		try {
			clientLoader = Class.forName("team.creative.creativecore.client.ClientLoader", false, cl);
		} catch (ClassNotFoundException absent) {
			Caught.expected(absent);
			return;
		}
		java.lang.reflect.Method init;
		try {
			init = clientLoader.getMethod("onInitializeClient");
		} catch (NoSuchMethodException absent) {
			Caught.expected(absent);
			return;
		}
		for (Object instance : KernelModLoader.instances()) {
			if (!clientLoader.isInstance(instance) || !CALLED.add(instance)) continue;
			try {
				init.invoke(instance);
				NeobricLog.info("[Neobric/CreativeCore] called onInitializeClient on %s", instance.getClass().getName());
			} catch (Throwable t) {
				Caught.warn(t, "[Neobric/CreativeCore] onInitializeClient failed on %s", instance.getClass().getName());
			}
		}
	}

	/** For tests that need a fresh session: forget which instances were already initialised. */
	public static void reset() {
		CALLED.clear();
	}
}
