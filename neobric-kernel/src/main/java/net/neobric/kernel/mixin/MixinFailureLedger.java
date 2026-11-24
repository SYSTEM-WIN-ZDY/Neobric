/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.mixin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

import net.neobric.kernel.util.Caught;
import net.neobric.kernel.util.NeobricLog;

/**
 * Every Mixin prepare/apply failure this launch observed, written to {@code .neobric-kernel/mixin-failures.txt}.
 *
 * <p>The game's {@code latest.log} already carries Mixin's own report; this ledger is the one place that gathers
 * ALL of them with the owning mod and the full stack, so a player can attach a single file and so a gate can assert
 * that a failure was not silently skipped. Presence of the file means at least one mixin failed to apply.
 */
public final class MixinFailureLedger {
	private static final String FILE = "mixin-failures.txt";
	private static final ConcurrentLinkedQueue<Failure> FAILURES = new ConcurrentLinkedQueue<>();
	private static volatile Path rundir;

	private MixinFailureLedger() { }

	public record Failure(String config, String mixin, String what, String modId, String stack) { }

	/** Called from the boot, the only place that knows the instance directory. */
	public static void setRunDir(Path dir) { rundir = dir; }

	public static void reset() { FAILURES.clear(); }

	public static List<Failure> failures() { return List.copyOf(FAILURES); }

	/** Records one failure and writes the dedicated log line with the full stack. */
	public static void record(String config, String mixin, String what, String modId, Throwable th) {
		String stack = stack(th);
		FAILURES.add(new Failure(config == null ? "?" : config, mixin == null ? "?" : mixin, what,
				modId == null ? "<unknown>" : modId, stack));
		NeobricLog.error("[Neobric/Mixin] injection failed: mod=%s config=%s mixin=%s — %s. Full stack follows; "
				+ "this failure is recorded in .neobric-kernel/%s",
				modId == null ? "<unknown>" : modId, config == null ? "?" : config, mixin == null ? "?" : mixin,
				what, FILE);
		if (th != null) {
			// Full stack in latest.log. Deliberately not routed through Caught: the failure is already a
			// CONFIRMED required finding driving the player's decision, and counting it twice would make the
			// per-test failure ledger report the same injection failure as two distinct kernel errors.
			NeobricLog.error("[Neobric/Mixin] injection failure stack", th);
		}
	}

	/** Called at the end of loading, and again on shutdown by the boot's load-report hook. */
	public static void write() {
		Path dir = rundir;
		if (dir == null || FAILURES.isEmpty()) return;
		Path file = dir.resolve(".neobric-kernel").resolve(FILE);
		List<Failure> copy = List.copyOf(FAILURES);
		StringBuilder text = new StringBuilder("Neobric Mixin failures — ").append(copy.size())
				.append(" failure(s) this launch\n\n");
		for (Failure f : copy) {
			text.append("mod: ").append(f.modId()).append("\nconfig: ").append(f.config())
					.append("\nmixin: ").append(f.mixin()).append("\nwhat: ").append(f.what())
					.append("\n").append(f.stack()).append("\n\n");
		}
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, text.toString(), StandardCharsets.UTF_8);
		} catch (IOException unwritable) {
			Caught.warn(unwritable, "[Neobric/Mixin] could not write %s; the failures are still in latest.log", file);
		}
	}

	private static String stack(Throwable th) {
		if (th == null) return "(no exception supplied)";
		java.io.StringWriter sw = new java.io.StringWriter();
		th.printStackTrace(new java.io.PrintWriter(sw));
		return sw.toString();
	}
}
