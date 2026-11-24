/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package neobric.registerstop.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import neobric.registerstop.NeobricRegisterStop;
import net.minecraft.core.registries.Registries;
import net.neoforged.neoforge.registries.GameData;

/**
 * supermartijn642corelib's shape on {@code GameData.postRegisterEvents}: a handler right after each registry's
 * {@code ModLoader.postEventWrapContainerInModOrder}, so inside NeoForge's per-registry try. With
 * {@code -Dneobric.registerstop=try} it throws after {@code minecraft:item}'s dispatch.
 */
@Mixin(value = GameData.class, remap = false)
public abstract class GameDataMixin {
	@Inject(method = "postRegisterEvents", at = @At(value = "INVOKE",
			target = "Lnet/neoforged/fml/ModLoader;postEventWrapContainerInModOrder(Lnet/neoforged/bus/api/Event;)V",
			shift = At.Shift.AFTER), remap = false)
	private static void neobricregisterstop$afterDispatch(CallbackInfo info) {
		if ("try".equals(NeobricRegisterStop.MODE) && Registries.ITEM.equals(NeobricRegisterStop.current)) {
			System.out.println("[NeobricRegisterStop] mixin after minecraft:item's dispatch, about to fail on purpose");
			throw new IllegalStateException("neobricregisterstop's GameData.postRegisterEvents mixin fails on purpose after "
					+ "minecraft:item's dispatch");
		}
	}
}
