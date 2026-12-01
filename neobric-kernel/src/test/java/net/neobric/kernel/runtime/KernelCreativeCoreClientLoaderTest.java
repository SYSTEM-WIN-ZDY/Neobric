/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.neobric.kernel.boot.KernelModLoader;
import net.neobric.kernel.interop.CreativeCoreClientBridge;
import team.creative.creativecore.CreativeCore;
import team.creative.creativecore.CreativeFabricLoader;
import team.creative.creativecore.CreativeForgeLoader;
import team.creative.creativecore.client.ClientLoader;

/**
 * A NeoForge mod whose client init lives in CreativeCore's ClientLoader (ItemPhysicLite) must be called at
 * client setup even when the FABRIC build of CreativeCore won arbitration and never posts the NeoForge event.
 * It must be called exactly once, and the NeoForge build (which wires its own listeners) must not be bridged.
 */
class KernelCreativeCoreClientLoaderTest {
	public static class Loader implements ClientLoader {
		int calls;
		@Override public void onInitializeClient() { calls++; }
	}

	public static class NotALoader { }

	@BeforeEach
	void fresh() {
		CreativeCoreClientBridge.reset();
		CreativeCore.setLoader(new CreativeFabricLoader());
	}

	@Test
	void callsEachCreativeLoaderExactlyOnce() {
		Loader instance = new Loader();
		KernelModLoader.registerInstance("creative-mod-fabric", instance);
		KernelModLoader.registerInstance("plain-mod-fabric", new NotALoader());

		CreativeCoreClientBridge.callClientLoaders(getClass().getClassLoader());
		CreativeCoreClientBridge.callClientLoaders(getClass().getClassLoader());

		assertEquals(1, instance.calls);
	}

	@Test
	void skipsWhenTheForgeLoaderWiresItsOwnListeners() {
		CreativeCore.setLoader(new CreativeForgeLoader());
		Loader instance = new Loader();
		KernelModLoader.registerInstance("creative-mod-forge", instance);

		CreativeCoreClientBridge.callClientLoaders(getClass().getClassLoader());

		assertEquals(0, instance.calls);
	}
}
