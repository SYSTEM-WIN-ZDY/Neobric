/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package neobric.registerstop;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLLoadCompleteEvent;

/**
 * The register-stop canary's {@code @EventBusSubscriber} class. With {@code -Dneobric.registerstop=ebs} it fails to
 * initialise when NeoForge loads it to register it: natively {@code FMLModContainer.constructMod} turns that into
 * {@code fml.modloadingissue.failedtoloadmod} naming the mod, and "Mod Construction" stops the boot.
 */
@EventBusSubscriber(modid = NeobricRegisterStop.ID)
public final class BrokenSubscriber {
	static {
		NeobricRegisterStop.fail("ebs", "its @EventBusSubscriber class's initialiser");
	}

	private BrokenSubscriber() {
	}

	@SubscribeEvent
	static void onLoadComplete(FMLLoadCompleteEvent event) {
		System.out.println("[NeobricRegisterStop] subscriber saw load complete, mode=" + NeobricRegisterStop.MODE);
	}
}
