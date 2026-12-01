/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.api;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Icon bytes read from each mod's own jar at catalogue time.
 *
 * <p>Fabric puts its icon at the jar root ({@code icon.png}), which is not a resource-domain path, so a game-side
 * screen cannot reach it through the resource manager. The boot side reads the bytes once and the game side turns
 * them into a texture. Mods with no reachable icon simply have none, as on a normal loader.
 */
public final class ModIconRegistry {
	private static final Map<String, byte[]> ICONS = new ConcurrentHashMap<>();

	private ModIconRegistry() { }

	public static void register(String modId, byte[] png) {
		if (modId != null && !modId.isEmpty() && png != null && png.length > 0) ICONS.putIfAbsent(modId, png);
	}

	public static byte[] get(String modId) {
		return modId == null ? null : ICONS.get(modId);
	}
}
