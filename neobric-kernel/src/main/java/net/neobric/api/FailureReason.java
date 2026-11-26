/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.api;

/**
 * Why a mod did not fully load. Derived from the same {@link CompatibilityFinding} ledger the in-game prompt and the
 * machine report use, so the log line, the text report and the Mods screen all say the same thing.
 *
 * <p>The id prefixes are deliberately loose: a finding id names a contract, not a failure taxonomy, and new checks get
 * new ids. Unknown ids stay UNKNOWN rather than being guessed at.
 */
public final class FailureReason {
	private FailureReason() { }

	public enum Category {
		VERSION_MISMATCH("版本不匹配", "version mismatch"),
		MISSING_DEPENDENCY("缺少前置", "missing dependency"),
		MIXIN_INJECTION("Mixin 注入失败", "mixin injection failed"),
		MIXIN_APPLY("Mixin 应用失败", "mixin apply failed"),
		FORGE_REFUSED("Forge 模组被拒", "Forge mod refused"),
		METADATA_UNREADABLE("元数据无法读取", "metadata unreadable"),
		ENTRYPOINT_THREW("入口点异常", "entrypoint threw"),
		DISABLED("已禁用", "disabled"),
		UNKNOWN("其他", "other");

		private final String zh;
		private final String en;

		Category(String zh, String en) {
			this.zh = zh;
			this.en = en;
		}

		public String label(boolean chinese) {
			return chinese ? zh : en;
		}
	}

	public static Category of(CompatibilityFinding finding) {
		return of(finding.id());
	}

	public static Category of(String id) {
		if (id == null || id.isEmpty()) return Category.UNKNOWN;
		if (id.startsWith("unsupported:")) return Category.FORGE_REFUSED;
		if (id.startsWith("metadata:") || id.startsWith("malformed:") || id.startsWith("jar:"))
			return Category.METADATA_UNREADABLE;
		if (id.startsWith("version:") || id.startsWith("ecosystem:") || id.startsWith("native:"))
			return Category.VERSION_MISMATCH;
		if (id.startsWith("dependency:") || id.startsWith("arbitration:dependency:"))
			return Category.MISSING_DEPENDENCY;
		if (id.startsWith("mixin-apply:") || id.startsWith("mixin-fatal:"))
			return Category.MIXIN_APPLY;
		if (id.startsWith("mixin")) return Category.MIXIN_INJECTION;
		if (id.startsWith("initialization:") || id.contains("-initialization")
				|| id.startsWith("entrypoint:") || id.startsWith("arbitration:entrypoint:")
				|| id.startsWith("arbitration:declared-entrypoint:"))
			return Category.ENTRYPOINT_THREW;
		return Category.UNKNOWN;
	}
}
