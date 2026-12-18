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

package net.neobric.kernel.runtime;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

import java.nio.file.Path;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractStringWidget;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.FocusableTextWidget;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.ObjectSelectionList;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.EqualSpacingLayout;
import net.minecraft.client.gui.layouts.FrameLayout;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.layouts.GridLayout.RowHelper;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.layouts.LinearLayout.Orientation;
import net.minecraft.client.gui.layouts.SpacerElement;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.network.chat.TextColor;
import net.neobric.api.CompatibilityFinding;
import net.neobric.api.CompatibilityFindings;
import net.neobric.api.FailureReason;
import net.neobric.api.ModCatalog;
import net.neobric.kernel.ui.ModListRows;
import net.neobric.kernel.util.Caught;

/**
 * The Mods screen for an instance that runs several loaders, laid out exactly like NeoForge's own Mods screen:
 * a 150px searchable, sortable sidebar and a 250px framed information panel in a header/footer layout. The rows
 * come from {@link ModCatalog} so every ecosystem is represented; the extra facts a multi-loader instance has to
 * tell (which loader a mod came from, what failed) live in the information panel where NeoForge puts metadata.
 */
public final class KernelModListScreen extends Screen {
	private static final int SIDEBAR_CONTROLS_WIDTH = 150;
	private static final int SIDEBAR_SORT_BUTTON_WIDTH = 50;
	private static final int SIDEBAR_CONTROLS_HEIGHT = Button.DEFAULT_HEIGHT;
	private static final int SIDEBAR_MODS_LIST_WIDTH = 150;
	private static final int INFO_PANEL_WIDTH = 250;
	private static final int ICON_SIZE = 24;
	private static final int MAIN_PADDING = 4;
	private static final int BUTTON_PANEL_HEIGHT = 26;

	private final Screen parent;
	/** When set, the list shows only mods with injection failures and the pane shows their findings. */
	private final List<CompatibilityFinding> failures;
	/** True when this list asks a required-loss question; false for an ignorable notice. */
	private final boolean promptForLaunch;
	/** The catalogue rows, converted once into display data so the widgets never touch the boot-side API. */
	private final List<Display> all = new ArrayList<>();
	private final List<ModsList.Entry> allEntries = new ArrayList<>();
	private SortType currentSort = SortType.A_TO_Z;

	private HeaderAndFooterLayout layout;
	private EqualSpacingLayout fixedSidebarLayout;
	private ModsList list;
	private ModInfoPanel displayPanel;
	private EditBox search;

	/* Preserved for the client smoke harness: a screen is the one thing a unit test cannot prove works. */
	private static volatile int framesDrawn;
	private static volatile int rowsBuilt;

	public static int framesDrawn() { return framesDrawn; }
	public static int rowsBuilt() { return rowsBuilt; }

	public KernelModListScreen(Screen parent) {
		this(parent, List.of(), false);
	}

	private KernelModListScreen(Screen parent, List<CompatibilityFinding> failures, boolean promptForLaunch) {
		super(failures.isEmpty() ? failureTitle() : Component.translatable("neobric.screen.mods.failure_title"));
		this.parent = parent;
		this.failures = List.copyOf(failures);
		this.promptForLaunch = promptForLaunch;
	}

	/** Opens the same list layout over the mods whose injectors failed, with their reasons on the right. */
	public static KernelModListScreen createFailures(Screen parent, List<CompatibilityFinding> findings) {
		return new KernelModListScreen(parent, findings, false);
	}

	/** The same list as a required-loss question: Continue accepts, Quit declines. */
	public static KernelModListScreen createPrompt(Screen parent, List<CompatibilityFinding> findings, boolean forLaunch, int more) {
		return new KernelModListScreen(parent, findings, forLaunch);
	}

	private static Component failureTitle() {
		int failed = ModCatalog.failures().size();
		return failed == 0 ? Component.translatable("neobric.screen.mods.title")
				: Component.translatable("neobric.screen.mods.title").append("  ").append(
						Component.translatable("neobric.screen.mods.failed_count", failed).withStyle(ChatFormatting.RED));
	}

	/** The factory shape NeoForge's mods button calls, re-pointed here by ModsButtonRedirector. */
	public static KernelModListScreen create(Screen parent) {
		return new KernelModListScreen(parent);
	}

	/** Keeps pointer strings as their own bytecode constants so the report-pointer contract stays checkable. */
	private static String pointer(String text) { return text; }

	/** MC 26.3 moved this to Blaze3D; 26.2 still has Util.getPlatform(). Neither is compile-time safe across both. */
	private static void openPath(Path path) {
		try {
			Class.forName("com.mojang.blaze3d.Blaze3D").getMethod("openPath", Path.class).invoke(null, path);
			return;
		} catch (Throwable notThisVersion) { Caught.expected(notThisVersion); }
		try {
			Object platform = Class.forName("net.minecraft.util.Util").getMethod("getPlatform").invoke(null);
			platform.getClass().getMethod("openPath", Path.class).invoke(platform, path);
		} catch (Throwable notThisVersion) { Caught.expected(notThisVersion); }
	}

	/** Display-only copy of a catalogue row. */
	private record Display(String id, String name, String version, String authors, Component description,
			String icon, Component loader, Component status, boolean failed, ModListRows.Row row) { }

	@Override
	protected void init() {
		super.init();
		framesDrawn = 0;
		this.layout = new HeaderAndFooterLayout(this, 33, 40);
		// The title, drawn where vanilla puts it: centred in the header, above its own separator.
		this.layout.addTitleHeader(this.title, this.font);

		final LinearLayout footer = this.layout.addToFooter(new LinearLayout(0, 0, Orientation.HORIZONTAL));
		footer.spacing(8).defaultCellSetting().alignHorizontallyCenter().alignVerticallyBottom();
		if (this.failures.isEmpty()) {
			footer.addChild(Button.builder(Component.translatable("neoforge.screen.mods.button.open_folder"),
					ignored -> openPath(net.neoforged.fml.loading.FMLPaths.MODSDIR.get())).build());
			footer.addChild(Button.builder(CommonComponents.GUI_BACK, ignored -> this.onClose()).build());
		} else {
			// The failures screen is a decision, not a browser: only Continue and Quit belong at the bottom.
			footer.addChild(Button.builder(Component.translatable("neobric.screen.mods.quit"),
					ignored -> KernelCompatibilityPrompts.answerFromScreen(this.minecraft, false)).build());
			footer.addChild(Button.builder(Component.translatable("neobric.screen.mods.continue"),
					ignored -> KernelCompatibilityPrompts.answerFromScreen(this.minecraft, true)).build());
		}

		final GridLayout contentBase = this.layout.addToContents(new GridLayout()).columnSpacing(6);
		contentBase.defaultCellSetting().alignVerticallyTop().alignHorizontallyCenter().padding(0);
		final RowHelper helper = contentBase.createRowHelper(3);
		final LinearLayout sidebar = helper.addChild(LinearLayout.vertical());
		sidebar.spacing(6).defaultCellSetting().alignVerticallyTop();
		final LinearLayout main = helper.addChild(LinearLayout.vertical(), 2);

		this.fixedSidebarLayout = sidebar.addChild(new EqualSpacingLayout(SIDEBAR_CONTROLS_WIDTH,
				SIDEBAR_CONTROLS_HEIGHT, EqualSpacingLayout.Orientation.HORIZONTAL));
		this.search = this.fixedSidebarLayout.addChild(new EditBox(this.font,
				SIDEBAR_CONTROLS_WIDTH - SIDEBAR_SORT_BUTTON_WIDTH - 4, SIDEBAR_CONTROLS_HEIGHT,
				Component.translatable("neoforge.screen.mods.search")));
		this.search.setHint(Component.translatable("neoforge.screen.mods.search").withStyle(ChatFormatting.GRAY));
		this.search.setFocused(false);
		this.search.setCanLoseFocus(true);
		this.search.setResponder(ignored -> this.updateModsList());
		this.fixedSidebarLayout.addChild(CycleButton.builder(SortType::getName, this.currentSort)
				.displayOnlyValue()
				.withValues(SortType.values())
				.withTooltip(sort -> Tooltip.create(sort.getHover()))
				.create(0, 0, SIDEBAR_SORT_BUTTON_WIDTH, SIDEBAR_CONTROLS_HEIGHT,
						Component.translatable("neoforge.screen.mods.button.sort"), (ignored, value) -> {
							this.currentSort = value;
							this.updateModsList();
						}));
		this.fixedSidebarLayout.arrangeElements();
		this.list = sidebar.addChild(new ModsList(
				this.layout.getContentHeight() - this.fixedSidebarLayout.getHeight() - 5));

		this.displayPanel = new ModInfoPanel(INFO_PANEL_WIDTH, this.layout.getContentHeight());
		main.addChild(this.displayPanel.getMainLayout());

		this.all.clear();
		this.allEntries.clear();
		if (!this.failures.isEmpty()) {
			java.util.Set<String> ids = this.failures.stream().map(CompatibilityFinding::modId)
					.collect(java.util.stream.Collectors.toSet());
			for (ModListRows.Row row : KernelModConfigScreens.rows()) {
				ModCatalog.Entry entry = row.entry();
				if (entry == null || !ids.contains(entry.modId())) continue;
				this.all.add(toDisplay(row));
			}
		} else {
			for (ModListRows.Row row : KernelModConfigScreens.rows()) this.all.add(toDisplay(row));
		}
		this.all.sort(Comparator.comparing(d -> d.name().toLowerCase(Locale.ROOT)));
		for (Display display : this.all) this.allEntries.add(this.list.new Entry(display));
		this.updateModsList();

		this.layout.visitWidgets(this::addRenderableWidget);
		this.repositionElements();
	}

	/** Converts a catalogue row without losing the cross-loader facts this instance needs to show. */
	private Display toDisplay(ModListRows.Row row) {
		ModCatalog.Entry entry = row.entry();
		String name = row.name();
		String id = row.id();
		String version = entry == null ? "" : entry.version();
		String authors = entry == null ? "" : String.join(", ", entry.authors());
		Component description = Component.literal(entry == null ? row.description() : entry.description());
		String icon = entry == null ? "" : entry.iconPath();
		Component loader = loaderLabel(row, entry);
		boolean failed = entry != null && entry.status() != ModCatalog.Status.OK;
		MutableComponent status = Component.empty();
		if (!this.failures.isEmpty() && entry != null) {
			for (CompatibilityFinding finding : this.failures) {
				if (!finding.modId().equals(entry.modId())) continue;
				status = status.append("\n").append(Component.literal("[" + finding.feature() + "] " + finding.detail()));
			}
			return new Display(id, name, version, authors, description, icon, loader, status, true, row);
		}
		if (failed) {
			status = status.append(Component.translatable(entry.status() == ModCatalog.Status.FAILED
					? "neobric.screen.mods.failed.desc" : "neobric.screen.mods.degraded.desc"));
			if (!entry.statusDetail().isEmpty()) status = status.append(" \u2014 " + entry.statusDetail());
			for (CompatibilityFinding f : CompatibilityFindings.all().stream()
					.filter(f -> f.modId().equals(entry.modId())).limit(3).toList()) {
				status = status.append("\n[" + FailureReason.of(f).label(false) + "] " + f.detail());
			}
			status = status.append("\n" + pointer("see .neobric-kernel/load-report.txt"));
		}
		int suspected = (int) CompatibilityFindings.suspected().stream()
				.filter(f -> entry != null && f.modId().equals(entry.modId())).count();
		if (suspected > 0) status = status.append("\n").append(
				Component.literal(suspected + pointer(" more in .neobric-kernel/compatibility-report.json")));
		Component origin = origin(row);
		if (!origin.getString().isEmpty()) description = origin.copy().append("\n\n").append(description);
		int unattributed = CompatibilityFindings.unattributed().size();
		if (row.game() && unattributed > 0) status = status.append("\n").append(Component.literal(
				pointer(unattributed + " not tied to one mod (see .neobric-kernel/load-report.txt)")));
		return new Display(id, name, version, authors, description, icon, loader, status, failed, row);
	}

	private static Component loaderLabel(ModListRows.Row row, ModCatalog.Entry entry) {
		if (row.game()) return Component.translatable("neobric.screen.mods.game");
		if (row.family() == null) {
			if (entry != null && entry.refused()) return Component.literal(entry.loaderName());
			return Component.translatable("neobric.screen.mods.group");
		}
		Component loader = Component.literal(row.family().displayName());
		return entry != null && row.kind() == ModListRows.Kind.MOD && !entry.installed()
				? loader.copy().append(Component.translatable("neobric.screen.mods.carried")) : loader;
	}

	private static Component origin(ModListRows.Row row) {
		if (row.game()) return Component.translatable("neobric.screen.mods.origin.game");
		if (row.kind() == ModListRows.Kind.PLATFORM) return Component.translatable(
				"neobric.screen.mods.origin.platform", row.family().displayName());
		ModCatalog.Entry entry = row.entry();
		if (entry == null || entry.installed()) return Component.empty();
		if (entry.bundledBy().isEmpty()) return Component.translatable(
				"neobric.screen.mods.origin.unknown", entry.loaderName());
		return Component.translatable("neobric.screen.mods.origin.bundled", entry.bundledBy(), entry.loaderName());
	}

	@Override
	protected void repositionElements() {
		this.displayPanel.updateHeight(this.layout.getContentHeight());
		this.list.updateSizeAndPosition(SIDEBAR_MODS_LIST_WIDTH,
				this.layout.getContentHeight() - this.fixedSidebarLayout.getHeight() - 5, 0);
		this.displayPanel.getMainLayout().arrangeElements();
		this.layout.arrangeElements();
		this.list.setScrollAmount(this.list.scrollAmount());
	}

	@Override
	public void onClose() {
		final TextureManager textures = this.minecraft.getTextureManager();
		for (ModsList.Entry entry : this.allEntries) if (entry.iconData != null) textures.release(entry.iconData.sprite());
		this.displayPanel.close();
		if (!this.failures.isEmpty()) KernelCompatibilityPrompts.answerFromScreen(this.minecraft, !this.promptForLaunch);
		this.minecraft.gui.setScreen(this.parent);
	}

	private void updateModsList() {
		if (this.list == null) return;
		final List<ModsList.Entry> entries = new ArrayList<>(this.allEntries);
		this.currentSort.sort(entries);
		final String filter = this.search.getValue().toLowerCase(Locale.ROOT);
		if (!filter.isEmpty()) entries.removeIf(e -> !e.display.name().toLowerCase(Locale.ROOT).contains(filter));
		final ModsList.Entry selected = this.list.getSelected();
		this.list.replaceEntries(entries);
		rowsBuilt = entries.size();
		if (entries.contains(selected)) this.list.setSelected(selected);
		else if (entries.size() == 1) this.list.setSelected(entries.getFirst());
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(graphics, mouseX, mouseY, partialTick);
		framesDrawn++;
	}

	private record ImageData(Identifier sprite, int width, int height) { }

	/**
	 * A thin horizontal rule in vanilla's own grey, drawn with a plain {@code fill} so the information panel needs
	 * no NeoForge widget to separate the header from the description.
	 */
	private static final class Divider extends AbstractWidget {
		private static final int COLOR = 0xFF8B8B8B;

		Divider(int width, int height) {
			super(0, 0, width, height, Component.empty());
		}

		@Override protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
			graphics.fill(this.getX(), this.getY(), this.getX() + this.getWidth(), this.getY() + this.getHeight(), COLOR);
		}

		@Override protected void updateWidgetNarration(NarrationElementOutput output) { }
	}

	/**
	 * The information panel's backing plate: a translucent dark rectangle, the same tone vanilla puts behind a
	 * list, painted with {@code fill} instead of NeoForge's framed {@code BackgroundWithPipingWidget}. It sits
	 * behind the scrolling text, so a panel with no selection is still a clean empty box rather than bare backdrop.
	 */
	private static final class PanelBackground extends AbstractWidget {
		private static final int FILL = 0x66000000;
		private static final int BORDER = 0xFF000000;

		PanelBackground(int width, int height) {
			super(0, 0, width, height, Component.empty());
		}

		@Override protected void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float a) {
			int left = this.getX();
			int top = this.getY();
			int right = left + this.getWidth();
			int bottom = top + this.getHeight();
			graphics.fill(left, top, right, bottom, FILL);
			// A one-pixel darker edge, as vanilla frames its own boxes.
			graphics.fill(left, top, right, top + 1, BORDER);
			graphics.fill(left, bottom - 1, right, bottom, BORDER);
			graphics.fill(left, top, left + 1, bottom, BORDER);
			graphics.fill(right - 1, top, right, bottom, BORDER);
		}

		@Override protected void updateWidgetNarration(NarrationElementOutput output) { }
	}

	/** Best-effort icon lookup; a mod without a reachable icon simply has none, as on NeoForge. */
	private void openConfig(ModListRows.Row row) {
		Screen screen = KernelModConfigScreens.open(row, this);
		if (screen != null) this.minecraft.gui.setScreen(screen);
	}

	private ImageData loadImage(String type, String modId, String path) {
		// Boot-side catalogue read the icon straight out of the jar: a Fabric icon at the jar root is not a
		// resource-domain path and would never resolve through the resource manager.
		byte[] bundled = net.neobric.api.ModIconRegistry.get(modId);
		if (bundled != null && bundled.length > 0) {
			try {
				NativeImage image = NativeImage.read(new java.io.ByteArrayInputStream(bundled));
				TextureManager textures = this.minecraft.getTextureManager();
				Identifier sprite = Identifier.fromNamespaceAndPath("neobric", "mod/" + type + "/" + modId);
				textures.register(sprite, new DynamicTexture(sprite::toString, image));
				return new ImageData(sprite, image.getWidth(), image.getHeight());
			} catch (IOException unreadable) {
				Caught.expected(unreadable);
				return null;
			}
		}
		if (path == null || path.isBlank()) return null;
		List<Identifier> candidates = new ArrayList<>();
		try {
			if (path.startsWith("assets/")) {
				String rest = path.substring("assets/".length());
				int slash = rest.indexOf('/');
				if (slash > 0) candidates.add(Identifier.fromNamespaceAndPath(rest.substring(0, slash), rest.substring(slash + 1)));
			}
			candidates.add(Identifier.fromNamespaceAndPath(modId, path));
			String base = path.substring(path.lastIndexOf('/') + 1);
			candidates.add(Identifier.fromNamespaceAndPath(modId, base));
			candidates.add(Identifier.fromNamespaceAndPath(modId, "icon.png"));
		} catch (RuntimeException badPath) {
			Caught.expected(badPath);
			return null;
		}
		Identifier found = null;
		InputStream stream = null;
		for (Identifier id : candidates) {
			Optional<Resource> probe = this.minecraft.getResourceManager().getResource(id);
			if (probe.isPresent()) { found = id; try { stream = probe.get().open(); } catch (IOException e) { Caught.expected(e); stream = null; } break; }
		}
		if (stream == null) return null;
		final NativeImage image;
		try {
			image = NativeImage.read(stream);
		} catch (IOException e) {
			Caught.expected(e);
			return null;
		}
		TextureManager textures = this.minecraft.getTextureManager();
		Identifier sprite = Identifier.fromNamespaceAndPath("neobric", "mod/" + type + "/" + modId);
		textures.register(sprite, new DynamicTexture(sprite::toString, image));
		return new ImageData(sprite, image.getWidth(), image.getHeight());
	}

	private final class ModsList extends ObjectSelectionList<ModsList.Entry> {
		ModsList(int height) {
			super(KernelModListScreen.this.minecraft, SIDEBAR_MODS_LIST_WIDTH, height, 0, ICON_SIZE + 4);
		}

		@Override public void clearEntries() { super.clearEntries(); this.setSelected(null); }

		@Override public int getRowLeft() { return this.getX() + 3; }

		@Override public int getRowWidth() {
			int width = this.getWidth() - 6;
			if (this.scrollable()) width -= this.scrollbarWidth();
			return width;
		}

		@Override protected int scrollBarX() { return this.getRight() - this.scrollbarWidth(); }

		@Override public void setSelected(ModsList.Entry selected) {
			super.setSelected(selected);
			KernelModListScreen.this.displayPanel.updateSelected(selected);
		}

		final class Entry extends ObjectSelectionList.Entry<ModsList.Entry> {
			final Display display;
			final ModListRows.Row row;
			final ImageData iconData;

			Entry(Display display) {
				this.display = display;
				this.row = display.row();
				this.iconData = KernelModListScreen.this.loadImage("icon", display.id(), display.icon());
			}

			@Override public Component getNarration() {
				return Component.literal(this.display.name() + ", " + this.display.version());
			}

			@Override
			public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubled) {
				KernelModListScreen.this.list.setSelected(this);
				if (doubled) KernelModListScreen.this.openConfig(this.row);
				return true;
			}

			@Override
			public void extractContent(GuiGraphicsExtractor graphics, int mouseX, int mouseY, boolean hovered, float a) {
				final net.minecraft.client.gui.Font font = KernelModListScreen.this.font;
				final Language language = Language.getInstance();
				final int left = this.getContentX();
				final int top = this.getContentY();
				final int rowHeight = this.getContentHeight();
				// The icon sits on the row's vertical centre; the two text lines sit together on it too, so a row with
				// and a row without an icon read the same height.
				int textLeft = left + 2;
				if (this.iconData != null) {
					int iconTop = top + (rowHeight - ICON_SIZE) / 2;
					graphics.blit(this.iconData.sprite(), left, iconTop, left + ICON_SIZE, iconTop + ICON_SIZE,
							0.0F, 1.0F, 0.0F, 1.0F);
					textLeft += ICON_SIZE + 5;
				}
				// The failed marker is pinned to the row's right edge so it never rides over an ellipsized name.
				int rightLimit = ModsList.this.getRowWidth() - 4;
				int markerWidth = this.display.failed()
						? font.width(Component.translatable("neobric.screen.mods.failed")) + 4 : 0;
				int textRight = left + rightLimit - markerWidth;
				int maxWidth = textRight - textLeft;

				int lineOne = top + (rowHeight - font.lineHeight * 2) / 2;
				FormattedText nameText = font.ellipsize(Component.literal(this.display.name())
						.withStyle(ChatFormatting.BOLD), Math.max(1, maxWidth));
				graphics.text(font, language.getVisualOrder(nameText), textLeft, lineOne, 0xFFFFFFFF);

				int lineTwo = lineOne + font.lineHeight;
				String version = this.display.version();
				Component loaderName = this.display.loader();
				FormattedText sub = font.ellipsize(
						loaderName.getString().isEmpty() ? Component.literal(version)
								: Component.literal(version + "  \u00b7  ").append(loaderName),
						Math.max(1, maxWidth));
				graphics.text(font, language.getVisualOrder(sub), textLeft, lineTwo, 0xFF000000 + TextColor.GRAY.getValue());

				if (this.display.failed()) {
					graphics.text(font, Component.translatable("neobric.screen.mods.failed").withStyle(ChatFormatting.RED),
							left + rightLimit - markerWidth + 4, lineOne, 0xFFFF5555);
				}
			}
		}
	}

	private final class ModInfoPanel implements Closeable {
		private final int width;
		private final LinearLayout mainLayout;
		private final FrameLayout contentFrame;
		private final LinearLayout contentLayout;
		private final MultiLineTextWidget displayNameWidget;
		private final MultiLineTextWidget idAndVersionWidget;
		private final MultiLineTextWidget loaderWidget;
		private final MultiLineTextWidget licenseWidget;
		private final MultiLineTextWidget authorsWidget;
		private final MultiLineTextWidget descriptionWidget;
		private final Divider separator;
		private final Button homepageButton;
		private final Button issuesButton;
		private final Button configButton;
		private final PanelBackground background;
		private final ScrollableLayout scrollable;
		private ModsList.Entry selected;

		ModInfoPanel(int width, int height) {
			this.width = width;
			this.mainLayout = LinearLayout.vertical();
			this.mainLayout.defaultCellSetting().alignHorizontallyCenter();
			this.contentFrame = this.mainLayout.addChild(new FrameLayout(width, height - BUTTON_PANEL_HEIGHT));
			this.contentLayout = new LinearLayout(0, 0, Orientation.VERTICAL);
			this.contentLayout.defaultCellSetting().paddingHorizontal(MAIN_PADDING + 2);
			this.contentLayout.addChild(SpacerElement.width(contentWidth()));
			this.contentLayout.addChild(SpacerElement.height(MAIN_PADDING));

			this.displayNameWidget = buildTextWidget(this.contentLayout).setCentered(true);
			this.displayNameWidget.setComponentClickHandler(null);
			this.idAndVersionWidget = buildTextWidget(this.contentLayout).setCentered(true);
			this.loaderWidget = buildTextWidget(this.contentLayout);
			this.contentLayout.addChild(SpacerElement.height(MAIN_PADDING));
			this.licenseWidget = buildTextWidget(this.contentLayout);
			this.authorsWidget = buildTextWidget(this.contentLayout);
			this.separator = this.contentLayout.addChild(
					new Divider(contentWidth(), 1),
					this.contentLayout.newCellSettings().paddingVertical(MAIN_PADDING).alignHorizontallyCenter());
			this.descriptionWidget = buildTextWidget(this.contentLayout);

			// A plain, vanilla-dark panel behind the metadata, sized with the frame it fills.
			this.background = this.contentFrame.addChild(new PanelBackground(width, height - BUTTON_PANEL_HEIGHT),
					this.contentFrame.newChildLayoutSettings().alignVerticallyTop());
			this.scrollable = this.contentFrame.addChild(new ScrollableLayout(KernelModListScreen.this.minecraft,
					this.contentLayout, height - BUTTON_PANEL_HEIGHT),
					this.contentFrame.newChildLayoutSettings().alignVerticallyTop());

			EqualSpacingLayout buttons = this.mainLayout.addChild(
					new EqualSpacingLayout(width, BUTTON_PANEL_HEIGHT, EqualSpacingLayout.Orientation.HORIZONTAL));
			buttons.defaultChildLayoutSetting().alignVerticallyBottom().paddingHorizontal(2);
			int buttonWidth = (width - 8) / 3;
			this.homepageButton = buttons.addChild(Button.builder(
					Component.translatable("neoforge.screen.mods.button.homepage"), ignored -> { }).size(buttonWidth, Button.DEFAULT_HEIGHT).build());
			this.issuesButton = buttons.addChild(Button.builder(
					Component.translatable("neoforge.screen.mods.button.issues"), ignored -> { }).size(buttonWidth, Button.DEFAULT_HEIGHT).build());
			this.configButton = buttons.addChild(Button.builder(
					Component.translatable("neoforge.screen.mods.button.config"), ignored -> this.openConfig())
					.size(buttonWidth, Button.DEFAULT_HEIGHT).build());
			if (!KernelModListScreen.this.failures.isEmpty()) {
				this.homepageButton.visible = false;
				this.issuesButton.visible = false;
				this.configButton.visible = false;
			}
			this.reset();
		}

		private MultiLineTextWidget buildTextWidget(LinearLayout layout) {
			MultiLineTextWidget widget = layout.addChild(FocusableTextWidget.builder(Component.empty(),
					KernelModListScreen.this.font, 2).alwaysShowBorder(false)
					.backgroundFill(FocusableTextWidget.BackgroundFill.NEVER).maxWidth(contentWidth()).build()
					.setCentered(false));
			widget.setComponentClickHandler(this::handleClickEvent);
			return widget;
		}

		/** The usable text width: the panel minus the padding the content layout applies on both sides. */
		private int contentWidth() { return this.width - 2 * (MAIN_PADDING + 2); }

		private void handleClickEvent(Style style) {
			ClickEvent event = style.getClickEvent();
			if (event instanceof ClickEvent.CopyToClipboard(String value)) {
				KernelModListScreen.this.minecraft.keyboardHandler.setClipboard(value);
			}
		}

		LinearLayout getMainLayout() { return this.mainLayout; }

		void updateHeight(int height) {
			int infoHeight = height - BUTTON_PANEL_HEIGHT;
			this.contentFrame.setMinHeight(infoHeight);
			this.background.setHeight(infoHeight);
			this.scrollable.setMaxHeight(infoHeight);
		}

		void updateSelected(ModsList.Entry entry) {
			if (entry == this.selected) return;
			this.selected = entry;
			this.update();
			this.mainLayout.arrangeElements();
			KernelModListScreen.this.layout.arrangeElements();
			KernelModListScreen.this.repositionElements();
		}

		private void reset() {
			hide(this.displayNameWidget);
			hide(this.idAndVersionWidget);
			hide(this.loaderWidget);
			hide(this.licenseWidget);
			hide(this.authorsWidget);
			hide(this.descriptionWidget);
			this.separator.visible = false;
			this.homepageButton.active = false;
			this.issuesButton.active = false;
			this.configButton.active = false;
		}

		private static void hide(AbstractStringWidget widget) {
			widget.setMessage(Component.empty());
			widget.visible = false;
			widget.setHeight(0);
		}

		private void update() {
			this.reset();
			if (this.selected == null) return;
			Display display = this.selected.display;
			this.displayNameWidget.setMessage(Component.literal(display.name()));
			this.displayNameWidget.visible = true;
			this.idAndVersionWidget.setMessage(Component.translatable("neoforge.screen.mods.info.subtitle",
					Component.literal(display.id()).withStyle(style -> style.withItalic(true)
							.withHoverEvent(new HoverEvent.ShowText(Component.translatable("neoforge.screen.mods.info.subtitle.modid.click")))
							.withClickEvent(new ClickEvent.CopyToClipboard(display.id()))),
					Component.literal(display.version()).withStyle(style -> style
							.withHoverEvent(new HoverEvent.ShowText(Component.translatable("neoforge.screen.mods.info.subtitle.version.click")))
							.withClickEvent(new ClickEvent.CopyToClipboard(display.version()))))
					.withStyle(ChatFormatting.GRAY));
			this.idAndVersionWidget.visible = true;
			if (!display.loader().getString().isEmpty()) {
				this.loaderWidget.setMessage(Component.translatable("neobric.screen.mods.loader",
						display.loader().copy().withStyle(ChatFormatting.WHITE))
						.withStyle(ChatFormatting.GRAY));
				this.loaderWidget.visible = true;
			}
			if (!display.authors().isEmpty()) {
				this.authorsWidget.setMessage(Component.translatable("neoforge.screen.mods.info.authors",
						Component.literal(display.authors()).withStyle(ChatFormatting.WHITE))
						.withStyle(ChatFormatting.GRAY).withStyle(style -> style.withBold(true)));
				this.authorsWidget.visible = true;
			}
			this.licenseWidget.setMessage(display.status().copy().withStyle(ChatFormatting.RED));
			this.licenseWidget.visible = !display.status().getString().isEmpty();
			Component description = display.description();
			if (!description.getString().isEmpty() && !description.getString().equals("MISSING DESCRIPTION")) {
				this.separator.visible = true;
				this.descriptionWidget.setMessage(description);
				this.descriptionWidget.visible = true;
			}
			this.configButton.active = KernelModConfigScreens.has(this.selected.row);
		}

		private void openConfig() {
			if (this.selected == null) return;
			KernelModListScreen.this.openConfig(this.selected.row);
		}

		@Override public void close() { this.reset(); }
	}


	private enum SortType {
		A_TO_Z("neoforge.screen.mods.sort.a_to_z", list -> list.sort(Comparator.comparing(
				e -> e.display.name().toLowerCase(Locale.ROOT)))),
		Z_TO_A("neoforge.screen.mods.sort.z_to_a", list -> list.sort(Comparator.comparing(
				(ModsList.Entry e) -> e.display.name().toLowerCase(Locale.ROOT)).reversed()));

		private final String key;
		private final Consumer<List<ModsList.Entry>> sorter;

		SortType(String key, Consumer<List<ModsList.Entry>> sorter) { this.key = key; this.sorter = sorter; }

		Component getName() { return Component.translatable(this.key); }
		Component getHover() { return Component.translatable(this.key + ".hover"); }
		void sort(List<ModsList.Entry> list) { this.sorter.accept(list); }
	}
}
