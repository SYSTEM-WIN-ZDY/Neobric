/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.runtime;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.electronwill.nightconfig.json.JsonFormat;

/**
 * The Mods screen's own language files must use Minecraft's placeholder syntax, not MessageFormat's.
 *
 * <p>{@code Component.translatable(key, args...)} fills a value with {@code String.format}: {@code %s} and
 * {@code %1$s}, never {@code {0}}. The values were written with MessageFormat-style {@code {0}}/{@code {1}}, which
 * Minecraft does not read, so the screen showed the literal text "Loader: {0}" and "Bundled inside {0}; {1}." to the
 * player — the placeholder itself instead of the loader's name. Nothing failed: an unreadable placeholder is still a
 * well-formed string, so only a test that reads the values can catch it.
 */
class ModScreenLanguageFormatTest {
	private static final Path LANG = Path.of("src/runtime/resources/assets/neobric/lang");
	/** A MessageFormat-style placeholder Minecraft's String.format leaves in the text. */
	private static final Pattern BRACE = Pattern.compile("\\{[0-9]}");

	@Test
	void noModsScreenValueUsesAMessageFormatPlaceholder() throws Exception {
		List<String> offenders = new ArrayList<>();
		try (var files = Files.list(LANG)) {
			for (Path file : files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList()) {
				var json = JsonFormat.fancyInstance().createParser().parse(Files.newBufferedReader(file));
				for (Map.Entry<String, Object> entry : json.valueMap().entrySet()) {
					if (!(entry.getValue() instanceof String value)) continue;
					if (BRACE.matcher(value).find()) offenders.add(file.getFileName() + ": " + entry.getKey() + " = " + value);
				}
			}
		}
		assertTrue(offenders.isEmpty(), "these values would be shown with the placeholder in the text, not filled in; "
				+ "use %s / %1$s as Component.translatable does: " + offenders);
	}
}
