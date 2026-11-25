/*
 * Copyright 2026 The Neobric Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.neobric.installer.kernel;

/**
 * The upstream versions this installer builds against.
 *
 * <p>They are pins, not defaults. Everything the install produces is keyed on this set, so moving one invalidates the
 * cached artifacts that depend on it. The three upstream pins must move together: the game base is Minecraft +
 * NeoForge's binary patches applied by NFRT, and its published coordinate is {@code <mc>-<neoforge>}. Bumping NFRT
 * alone would rewrite that coordinate's bytes in place — {@code BaseCoordinatePinTest} refuses it for that reason.
 */
final class Pins {

	private Pins() {
	}

	/** The only Minecraft version this generation supports. */
	static final String MINECRAFT = "26.3";

	/**
	 * NeoForge, on the first release line rather than a beta.
	 *
	 * <p>Pinned to the newest release for Minecraft 26.3 (the {@code <release>} entry of NeoForge's maven metadata).
	 * Using a beta in a shipped game brands the title screen as a beta, and mod version ranges are written against
	 * release builds. The kernel's mod ecosystem probes are re-measured whenever this moves; the compatibility gates
	 * in {@code run/compat} are the evidence that a NeoForge bump did not silently change a class a mod calls.
	 */
	static final String NEOFORGE = "26.3.0.118";

	/**
	 * NeoFormRuntime, pinned to the build actually validated rather than simply the newest published one.
	 *
	 * <p>NFRT's own jar digest is part of its cache key, so a different NFRT is entitled to produce different bytes —
	 * and those bytes are the game base every Neobric instance runs on, staged as
	 * {@code net.neobric:patched-mc-neoforge:<mc>-<neoforge>} ({@link Installer#artifactVersion}). That coordinate does
	 * not name NFRT, so moving this pin without moving {@link #NEOFORGE} would rewrite a published coordinate's bytes
	 * in place. {@code BaseCoordinatePinTest} fails when this pin (or {@link #NFRT_RESULT}) moves alone.
	 */
	static final String NFRT = "2.0.31";

	/**
	 * The NeoForm result Neobric takes out of NFRT: the game base it ships.
	 *
	 * <p>{@code gameJarNoRecomp} is the binary-patch path — {@code preProcessJar → binaryPatch →
	 * copyUnpatchedClasses → applyDevTransforms} — which produces the same classes as the recompile path in seconds,
	 * with no decompiler, no 4 GB heap and no {@code javac}.
	 *
	 * <p>It must not be {@code gameJarNoRecompWithNeoForge}: that variant folds NeoForge's own classes into the jar,
	 * where they would be defined twice (once inside the base, once in {@code neoforge-runtime.jar}). NfrtRunner
	 * refuses such a jar.
	 */
	static final String NFRT_RESULT = "gameJarNoRecomp";

	/** NeoForge's userdev coordinate; the bare coordinate does not exist on the Maven. */
	static String neoforgeUserdevCoordinate() {
		return "net.neoforged:neoforge:" + NEOFORGE + ":userdev";
	}

	/** NeoFormRuntime's own fat jar. */
	static String nfrtCoordinate() {
		return "net.neoforged:neoform-runtime:" + NFRT + ":all";
	}

	/** A one-line summary for the build stamp, so a cached artifact records what produced it. */
	static String stamp() {
		return "mc=" + MINECRAFT + " neoforge=" + NEOFORGE + " nfrt=" + NFRT + " result=" + NFRT_RESULT;
	}
}
