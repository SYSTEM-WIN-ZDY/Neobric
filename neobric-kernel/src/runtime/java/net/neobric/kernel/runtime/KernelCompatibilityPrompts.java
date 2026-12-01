/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.runtime;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.neobric.api.CompatibilityFinding;
import net.neobric.api.CompatibilityFindings;
import net.neobric.api.ModCatalog;
import net.neobric.kernel.boot.KernelLoadReport;
import net.neobric.kernel.ui.CompatibilityDecision;
import net.neobric.kernel.util.Caught;
import net.neobric.kernel.util.NeobricLog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;

/** The only place late compatibility findings change client state: a normal render-thread tick. */
public final class KernelCompatibilityPrompts {
	/**
	 * How many findings one prompt names. The rest wait for the next prompt rather than riding along unseen: a
	 * Continue acknowledges exactly what its screen listed, never a loss the player was not shown.
	 */
	static final int PAGE = 4;
	private static long observedRevision = -1;
	/** Refused for the world they were refused in. Joining another world asks again rather than bouncing. */
	private static final Set<String> DECLINED = new LinkedHashSet<>();
	private static Screen prompt;
	private static Screen previous;
	private static List<CompatibilityFinding> active = List.of();
	/** Whether {@link #active} holds a question the launch could not ask in a window, so that refusing it stops the game. */
	private static boolean activeForLaunch;
	private static boolean noticeOnly;
	private static boolean stopping;
	/** Every mod already named in a failure notice: one notice per mod, even if the ledger revision changes later. */
	private static final Set<String> MOD_NOTICE_SHOWN = new LinkedHashSet<>();

	private KernelCompatibilityPrompts() { }

	public static void tick(Minecraft minecraft) {
		if (stopping || !minecraft.isRunning() || minecraft.gui == null || minecraft.gui.overlay() != null) return;
		if (prompt != null) {
			if (minecraft.gui.screen() == prompt) return;
			// Another screen replacing the prompt -- a death screen, a kick, a mod's own menu -- is neither the
			// player's consent nor their refusal. The question is asked again, now, over whatever replaced it, and
			// the answer returns there.
			displaced();
		}
		long revision = CompatibilityFindings.revision();
		if (revision != observedRevision) {
			observedRevision = revision;
			// The prompt below and the Mods screen send the player to load-report.txt and the machine report. On
			// a singleplayer client nothing else rewrites them once the world is up -- the integrated server leaves
			// late findings to this screen -- so a loss found during play would be named there only at JVM exit.
			// Written before the prompt opens, and only when the ledger actually changed.
			KernelLoadReport.write();
			CompatibilityDecision.queue();
		}
		CompatibilityDecision.Policy policy = CompatibilityDecision.policy();
		if (policy == CompatibilityDecision.Policy.CONTINUE) {
			CompatibilityDecision.acknowledge(CompatibilityDecision.drain());
			DECLINED.clear();
			return;
		}
		// A refusal left the world it was given in. A world joined later is a new question, and silently throwing
		// the player back to the title for the rest of the launch explained nothing and offered no way back.
		if (minecraft.level != null) askAgain();
		List<CompatibilityFinding> pending = CompatibilityDecision.drain().stream()
				.filter(f -> !DECLINED.contains(f.key())).toList();
		if (pending.isEmpty()) {
			showModFailureNotice(minecraft);
			return;
		}
		if (policy == CompatibilityDecision.Policy.STRICT) {
			stopNormally(minecraft, "strict policy rejected " + pending.size() + " confirmed required feature loss(es)");
			return;
		}
		List<CompatibilityFinding> shown = List.copyOf(pending.subList(0, Math.min(PAGE, pending.size())));
		// The rest stay queued for the prompt after this one; drain() emptied the queue.
		if (shown.size() < pending.size()) CompatibilityDecision.queue();
		previous = minecraft.gui.screen();
		active = shown;
		// The launch's own question, asked here because no window could ask it (a phone launcher's runtime cannot
		// start one): the same contract as that window, so Quit stops the game rather than returning to the title.
		activeForLaunch = shown.stream().anyMatch(CompatibilityDecision::askedInGameForTheLaunch);
		noticeOnly = false;
		try {
			prompt = KernelModListScreen.createPrompt(previous, shown, activeForLaunch, pending.size() - shown.size());
			minecraft.gui.setScreen(prompt);
			NeobricLog.info("[Neobric/Compatibility] asking in the game about %d required feature loss(es)%s",
					shown.size(), activeForLaunch ? " the launch could not ask about in a window" : "");
		} catch (RuntimeException | LinkageError unavailable) {
			prompt = null;
			stopping = true;
			CompatibilityDecision.recordPolicyStop();
			Caught.error(unavailable, "[Neobric/Compatibility] FATAL: confirmation could not be displayed; continuation"
					+ " was not approved; saving and stopping normally");
			halt(minecraft);
		}
	}

	/**
	 * FAILED or DEGRADED mods are reported to the player even when no required feature loss was found. Unlike the
	 * confirmation above this is only a notice: either button ignores it and keeps the game running.
	 */
	private static void showModFailureNotice(Minecraft minecraft) {
		List<CompatibilityFinding> failures = new ArrayList<>();
		for (ModCatalog.Entry e : ModCatalog.failures()) {
			if (MOD_NOTICE_SHOWN.contains(e.modId())) continue;
			String detail = e.statusDetail().isEmpty()
					? e.status() == ModCatalog.Status.FAILED ? "did not finish loading" : "partly did not run"
					: e.statusDetail();
			failures.add(new CompatibilityFinding("mod-status:" + e.modId(), e.modId(), "mod load problem",
					"ModCatalog", CompatibilityFinding.Confidence.CONFIRMED, false, detail,
					List.of("status=" + e.status())));
		}
		if (failures.isEmpty()) return;
		for (CompatibilityFinding f : failures) MOD_NOTICE_SHOWN.add(f.modId());
		previous = minecraft.gui.screen();
		active = failures;
		activeForLaunch = false;
		noticeOnly = true;
		try {
			// Same left-list/right-detail layout as the Mods screen: every mod with a failed injection on the
			// left, its reasons on the right. Closing it acknowledges the notice and keeps the game running.
			prompt = KernelModListScreen.createFailures(previous, failures);
			minecraft.gui.setScreen(prompt);
			NeobricLog.warn("[Neobric/Load] showing a mod-load notice for %d mod(s); the player can ignore and continue",
					failures.size());
		} catch (RuntimeException | LinkageError unavailable) {
			// A notice must never become a crash: log and leave the game alone.
			prompt = null;
			active = List.of();
			previous = null;
			noticeOnly = false;
			Caught.warn(unavailable, "[Neobric/Load] could not show the mod-load notice; load-report.txt has the details");
		}
	}

	/** The unified failures list's Continue/Quit buttons feed the same decision path as the old prompt. */
	public static void answerFromScreen(boolean continued) {
		answer(Minecraft.getInstance(), continued);
	}

	/** Same decision with the owning client supplied, so a screen never answers on another client's behalf. */
	public static void answerFromScreen(Minecraft minecraft, boolean continued) {
		answer(minecraft, continued);
	}

	/** Called when the failures list is closed: the notice was shown, so it must not be asked again next tick. */
	public static void noticeClosed() {
		prompt = null;
		active = List.of();
		previous = null;
		noticeOnly = false;
		activeForLaunch = false;
	}

	private static void askAgain() {
		boolean again = false;
		for (CompatibilityFinding f : CompatibilityFindings.confirmedRequired()) again |= DECLINED.remove(f.key());
		if (again) CompatibilityDecision.queue();
	}

	private static void displaced() {
		prompt = null;
		active = List.of();
		activeForLaunch = false;
		noticeOnly = false;
		previous = null;
		CompatibilityDecision.queue();
	}

	private static void answer(Minecraft minecraft, boolean continued) {
		if (prompt == null) return;
		List<CompatibilityFinding> answered = active;
		boolean forLaunch = activeForLaunch;
		boolean notice = noticeOnly;
		Screen restore = previous;
		prompt = null;
		active = List.of();
		activeForLaunch = false;
		noticeOnly = false;
		previous = null;
		// A mod-load notice is information, not a decision: either button ignores it and returns to the game.
		if (notice) {
			minecraft.gui.setScreen(restore == null ? new TitleScreen() : restore);
			return;
		}
		if (continued) {
			CompatibilityDecision.acknowledge(answered);
			minecraft.gui.setScreen(restore);
			return;
		}
		if (forLaunch) {
			stopNormally(minecraft, "continuation was not approved for " + answered.size()
					+ " required feature loss(es) the launch asked about in the game");
			return;
		}
		// A refusal answers for what is still waiting as well: continuing needs every loss accepted, and none was.
		Set<String> refused = new LinkedHashSet<>();
		for (CompatibilityFinding f : answered) refused.add(f.key());
		for (CompatibilityFinding f : CompatibilityDecision.drain()) refused.add(f.key());
		DECLINED.addAll(refused);
		NeobricLog.warn("[Neobric/Compatibility] continuation was declined for %d required feature loss(es); %s",
				refused.size(), minecraft.level != null ? "saving and leaving this world" : "nothing to leave");
		if (minecraft.level != null) {
			minecraft.disconnectWithSavingScreen();
			minecraft.gui.setScreen(new TitleScreen());
		} else {
			// Not in a world: nothing to save, and whatever was on screen -- the title, or a disconnect screen still
			// carrying the server's reason -- stays.
			minecraft.gui.setScreen(restore == null ? new TitleScreen() : restore);
		}
	}

	private static void stopNormally(Minecraft minecraft, String reason) {
		stopping = true;
		// Recorded before the stop, so the launcher's boundary reports this policy stop as 78 once Main returns.
		CompatibilityDecision.recordPolicyStop();
		NeobricLog.error("[Neobric/Compatibility] FATAL: %s; saving and stopping normally", reason);
		halt(minecraft);
	}

	private static void halt(Minecraft minecraft) {
		if (minecraft.level != null) minecraft.disconnectWithSavingScreen();
		minecraft.stop();
	}
}
