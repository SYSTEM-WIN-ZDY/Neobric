/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package team.creative.creativecore.client;

/** Stand-in for CreativeCore's ClientLoader so the bridge test exercises the exact reflected interface name. */
public interface ClientLoader {
	void onInitializeClient();
}
