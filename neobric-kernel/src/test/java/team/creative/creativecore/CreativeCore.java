/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package team.creative.creativecore;

/** Stand-in for CreativeCore.loader() so the client bridge test exercises both loader branches. */
public final class CreativeCore {
	private static Object loader = new CreativeFabricLoader();

	public static Object loader() {
		return loader;
	}

	public static void setLoader(Object value) {
		loader = value;
	}
}
