/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.runtime;

import java.util.List;
import it.unimi.dsi.fastutil.booleans.BooleanConsumer;
import net.neobric.api.CompatibilityFinding;
import net.neobric.api.FailureReason;
import net.neobric.api.ModCatalog;
import net.neobric.kernel.ui.DialogLang;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.Component;

/**
 * Native Minecraft confirmation so late findings never fork Swing or exit the JVM -- and the launch's own question when
 * no window could ask it, in that window's words: "Launch anyway" or "Quit".
 */
final class KernelCompatibilityScreen extends ConfirmScreen {
	private final BooleanConsumer answer;

	/**
	 * @param more      how many further findings the next prompt will show; this screen's answer covers none of them
	 * @param forLaunch the launch's question, whose refusal quits the game rather than returning to the title
	 */
	KernelCompatibilityScreen(List<CompatibilityFinding> findings, int more, boolean forLaunch, BooleanConsumer answer) {
		this(findings, more, forLaunch, answer, false);
	}

	/**
	 * @param noticeOnly a mod-load failure notice: both buttons ignore it and keep playing. Nothing is accepted,
	 *                   no world is left, and no policy stop is recorded -- the player was informed, not asked.
	 */
	KernelCompatibilityScreen(List<CompatibilityFinding> findings, int more, boolean forLaunch, BooleanConsumer answer,
			boolean noticeOnly) {
		super(answer, Component.literal(noticeOnly ? "Mod load problems" : DialogLang.ofSystem().get("compat.title")),
				noticeOnly ? noticeMessage(findings) : message(findings, more, forLaunch),
				Component.literal(noticeOnly ? "Ignore and continue"
						: DialogLang.ofSystem().get(forLaunch ? "button.continue" : "compat.continuePlaying")),
				Component.literal(noticeOnly ? "Continue"
						: DialogLang.ofSystem().get(forLaunch ? "button.quit" : "compat.returnTitle")));
		this.answer = answer;
	}

	private static Component noticeMessage(List<CompatibilityFinding> findings) {
		StringBuilder text = new StringBuilder("Some mods did not load completely. The game can still run; ")
				.append("the details are in .neobric-kernel/load-report.txt.\n\n");
		for (CompatibilityFinding finding : findings) {
			text.append(finding.modId()).append(" [").append(FailureReason.of(finding).label(false)).append("] ")
					.append(shorten(finding.detail())).append('\n');
		}
		return Component.literal(text.toString());
	}

	@Override public void onClose() { answer.accept(false); }
	@Override protected void init() {
		super.init();
		setInitialFocus(noButton);
	}

	static String text(List<CompatibilityFinding> findings, int more) {
		return text(findings, more, false);
	}

	/** Every finding the answer covers is named; the caller pages anything beyond what fits. */
	static String text(List<CompatibilityFinding> findings, int more, boolean forLaunch) {
		DialogLang lang = DialogLang.ofSystem();
		StringBuilder text = new StringBuilder(lang.get("compat.intro")).append("\n\n");
		for (CompatibilityFinding finding : findings) {
			String name = ModCatalog.everything().stream().filter(e -> e.modId().equals(finding.modId()))
					.map(ModCatalog.Entry::name).findFirst().orElse(finding.modId());
			// Name the reason, not just the contract: a player deciding Continue/Quit needs to know whether this is
			// a wrong MC version, a missing prerequisite or a Mixin that could not bind.
			text.append(name).append(" [").append(FailureReason.of(finding).label(false)).append("]: ")
					.append(finding.feature()).append(" — ").append(shorten(finding.detail())).append('\n');
			if (!finding.evidence().isEmpty()) {
				text.append("    ").append(shorten(finding.evidence().get(0))).append('\n');
			}
		}
		if (more > 0) text.append(lang.get("compat.more", more)).append('\n');
		text.append('\n').append(lang.get("compat.reportDetails"));
		if (forLaunch) text.append('\n').append(lang.get("compat.note"));
		return text.toString();
	}

	private static String shorten(String text) {
		return text.length() <= 160 ? text : text.substring(0, 157) + "...";
	}

	private static Component message(List<CompatibilityFinding> findings, int more, boolean forLaunch) {
		return Component.literal(text(findings, more, forLaunch));
	}
}
