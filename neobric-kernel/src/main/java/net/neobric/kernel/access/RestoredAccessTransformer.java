/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.access;

import net.neobric.kernel.transform.ClassTransformer;
import net.neobric.kernel.transform.TransformContext;

/** At the start of FABRIC_BUILTIN: COREMOD has restored members, Mixin has not observed them yet. */
public final class RestoredAccessTransformer implements ClassTransformer {
	private final ClassTweakerTransformer fabric;
	private final AccessTransformer forge;
	public RestoredAccessTransformer(ClassTweakerTransformer fabric, AccessTransformer forge) {
		this.fabric = fabric;
		this.forge = forge;
	}
	@Override public String name() { return "neobric-restored-access"; }
	@Override public net.neobric.kernel.transform.AnchorSet anchors() {
		return net.neobric.kernel.transform.AnchorSet.scanned(
				"replays only explicit mod access directives missed before member restoration; targets depend on installed mods");
	}
	@Override public byte[] transform(String name, byte[] bytes, TransformContext context) {
		if (bytes == null || bytes.length == 0) return bytes;
		if (fabric != null) bytes = fabric.replayRestored(name, bytes);
		if (forge != null) bytes = forge.replayRestored(name, bytes, context);
		return bytes;
	}
}
