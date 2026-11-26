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

package net.neobric.kernel.mixin;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;

import net.neobric.api.Ecosystem;
import net.neobric.kernel.util.NeobricLog;

/**
 * Turns a guest mixin's {@code @Inject(locals = CAPTURE_FAILHARD)} into {@code CAPTURE_FAILSOFT}.
 *
 * <p>A locals-capturing injector is written against ONE method body's local variable table. On the base
 * the body a mixin targets can carry the other family's patch — architectury's {@code MixinServerPlayerGameMode}
 * captures {@code (BlockEntity, BlockState)} from {@code destroyBlock}, and the current method has NeoForge's
 * {@code BreakBlockEvent} local in between. FAIL_HARD makes that an {@code InjectionError}, an {@link Error} no
 * mixin error handler sees, thrown from inside the class load of the target: the popular-set server died in
 * {@code WorldLoader}. FAIL_SOFT is Mixin's own answer to exactly this: the one injection is skipped with a WARN
 * that names the mixin and the mod, and everything else the mixin does still applies. {@code -Dneobric.localsFailSoft=off}
 * keeps the compiled value.
 */
public final class MixinLocalsCapture {
	public static final String PROPERTY = "neobric.localsFailSoft";
	static final String INJECT_DESC = "Lorg/spongepowered/asm/mixin/injection/Inject;";
	static final String LOCAL_CAPTURE_DESC = "Lorg/spongepowered/asm/mixin/injection/callback/LocalCapture;";

	private MixinLocalsCapture() {
	}

	public static boolean enabled() {
		return !"off".equalsIgnoreCase(System.getProperty(PROPERTY, "on"));
	}

	/** {@code -Dneobric.requireFailSoft=off} keeps a guest injector's own require/allow as compiled. */
	public static final String REQUIRE_PROPERTY = "neobric.requireFailSoft";

	/**
	 * Lowers an explicit {@code require} of 1 or more to 0, and drops {@code allow}, on the injectors of a guest mixin
	 * whose every owning config the kernel relaxed; returns how many.
	 *
	 * <p>The config-level relaxation cannot reach these: Mixin takes an injector's own {@code require} over the
	 * config's {@code defaultRequire}, and a count it misses (or an {@code allow} it overshoots) throws
	 * {@code InjectionError} from {@code postInject} — an Error, not an {@code InvalidMixinException}, so neither
	 * {@code required:false} nor any error handler sees it. Mixin wraps it as "An unexpected critical error" and
	 * abandons the TARGET class, for every mod. creativecore's {@code @Redirect(require=1)} on a
	 * {@code RegistryFriendlyByteBuf.decorator} call NeoForge widened did exactly that to
	 * {@code ServerConfigurationPacketListenerImpl}: fabric-api's configuration events could not initialise, and
	 * the main entrypoints of fabric-registry-sync, fabric-recipe-api, fabric-particles, fabric-data-attachment,
	 * puzzleslib, fzzy_config and forgeconfigapiport all threw.
	 *
	 * <p>The author's number is not lost: {@link FinalMixinApplications#remember} records it before this runs, and
	 * an injector below it in the defined class is still a CONFIRMED required finding on the mod that declared it.
	 * The mod fails; the class, and every other mod, does not. An injector that does attach produces identical code.
	 */
	public static int softenRequirements(ClassNode mixin, java.util.function.Predicate<String> relaxedOwner) {
		if ("off".equalsIgnoreCase(System.getProperty(REQUIRE_PROPERTY, "on")) || mixin == null || mixin.methods == null
				|| relaxedOwner == null || !relaxedOwner.test(mixin.name.replace('/', '.'))) return 0;
		int softened = 0;
		for (MethodNode m : mixin.methods) {
			softened += softenRequirements(m.visibleAnnotations, mixin.name, m.name);
			softened += softenRequirements(m.invisibleAnnotations, mixin.name, m.name);
		}
		return softened;
	}

	private static int softenRequirements(List<AnnotationNode> annotations, String mixinName, String handler) {
		if (annotations == null) return 0;
		int softened = 0;
		for (AnnotationNode injector : annotations) {
			if (!FinalMixinApplications.isInjector(injector.desc) || injector.values == null) continue;
			boolean changed = false;
			Object before = null;
			for (int i = 0; i + 1 < injector.values.size(); i += 2) {
				Object key = injector.values.get(i), value = injector.values.get(i + 1);
				if ("require".equals(key) && value instanceof Number n && n.intValue() >= 1) {
					before = n;
					injector.values.set(i + 1, Integer.valueOf(0));
					changed = true;
				} else if ("allow".equals(key)) {
					injector.values.remove(i + 1);
					injector.values.remove(i);
					i -= 2;
					changed = true;
				}
			}
			if (!changed) continue;
			softened++;
			NeobricLog.info("[Neobric/Mixin] %s.%s: require %s → 0 — if the game no longer has what it injects into, "
					+ "this one injector goes unattached and its mod is reported, instead of Mixin abandoning the target "
					+ "class for every mod", mixinName.replace('/', '.'), handler, before == null ? "(allow dropped)" : before);
		}
		return softened;
	}

	/** {@code -Dneobric.localsUnbindableFailSoft=off}: a locals capture that cannot be mapped keeps its own count. */
	public static final String UNBINDABLE_PROPERTY = "neobric.localsUnbindableFailSoft";

	/**
	 * Lowers the count of a locals capture the bodies prove cannot bind: the point still exists in both the class the
	 * mod was compiled against and the merged base, but one of the values it captures has no counterpart in the base's
	 * local variable table. {@link MixinCapturedLocals} has already had its chance to map every captured value to a slot
	 * (it removes the {@code locals} attribute when it succeeds), so whatever still carries {@code CAPTURE_*} here is one
	 * Mixin will skip with a warning. Without this, an author's {@code require} on that one injector makes Mixin throw an
	 * {@code InjectionError} and abandon the whole target class — every other mod on it loses its injections. The count is
	 * recorded before it is lowered ({@link FinalMixinApplications}), and the final-class check still reports the miss on
	 * this mod, so this is the same safe degradation the kernel gives any other injector whose target is gone.
	 *
	 * <p>Nothing is softened when there is no native reference to compare against, when the selector binds several
	 * methods, or when the injection point itself is gone (those are ordinary misses, judged by the verdict). A handler
	 * whose {@code @Local}s were rewritten into working slots no longer carries {@code CAPTURE_*} and is left alone.
	 */
	public static int softenUnbindable(ClassNode mixin, Function<String, ClassNode> targets,
			BiFunction<Ecosystem, String, ClassNode> references) {
		if ("off".equalsIgnoreCase(System.getProperty(UNBINDABLE_PROPERTY, "on")) || mixin == null || mixin.methods == null
				|| targets == null || references == null) return 0;
		Ecosystem ecosystem = MixinStubRebind.ecosystemOf(mixin.name);
		List<String> owners = MixinFit.mixinTargets(mixin);
		if (ecosystem == null || owners.size() != 1) return 0;
		String owner = owners.getFirst();
		ClassNode original = references.apply(ecosystem, owner), merged = null;
		if (original == null) return 0;
		int softened = 0;
		for (MethodNode handler : mixin.methods) {
			AnnotationNode injector = injectorWithCapture(handler);
			if (injector == null) continue;
			List<AnnotationNode> points = MixinFit.atNodes(injector);
			if (points.size() != 1) continue;
			if (merged == null) merged = targets.apply(owner);
			if (merged == null) break;
			MethodNode before = MixinTargetSelectors.one(handler, original), after = MixinTargetSelectors.one(handler, merged);
			if (before == null || after == null || !before.name.equals(after.name) || !before.desc.equals(after.desc)) continue;
			if (MixinCallbackProofs.points(before, points.getFirst()).size() != 1
					|| MixinCallbackProofs.points(after, points.getFirst()).size() != 1) continue;
			if (MixinCapturedLocals.convert(handler, points.getFirst(), original, before, merged, after) != null) continue;
			softened += lowerRequire(injector, mixin.name, handler.name);
		}
		return softened;
	}

	private static AnnotationNode injectorWithCapture(MethodNode handler) {
		List<AnnotationNode> annotations = handler.visibleAnnotations == null ? handler.invisibleAnnotations
				: handler.visibleAnnotations;
		if (annotations == null) return null;
		for (AnnotationNode injector : annotations) {
			if (!INJECT_DESC.equals(injector.desc) || injector.values == null) continue;
			for (int i = 0; i + 1 < injector.values.size(); i += 2) {
				if ("locals".equals(injector.values.get(i))
						&& injector.values.get(i + 1) instanceof String[] e && e.length == 2
						&& LOCAL_CAPTURE_DESC.equals(e[0]) && e[1].startsWith("CAPTURE_")) return injector;
			}
		}
		return null;
	}

	private static int lowerRequire(AnnotationNode injector, String mixin, String handler) {
		Object written = "defaultRequire";
		for (int i = 0; i + 1 < injector.values.size(); i += 2) {
			if (!"require".equals(injector.values.get(i))) continue;
			if (injector.values.get(i + 1) instanceof Number n) written = n;
			injector.values.set(i + 1, Integer.valueOf(0));
			NeobricLog.info("[Neobric/Mixin] %s.%s: require %s → 0 — its locals capture cannot be mapped to the current "
					+ "body's variable table; this one injector goes unattached with Mixin's warning instead of Mixin "
					+ "abandoning the target class for every mod", mixin.replace('/', '.'), handler, written);
			return 1;
		}
		// No explicit count: the config's defaultRequire would apply, so say 0 here instead.
		injector.values.add("require");
		injector.values.add(Integer.valueOf(0));
		NeobricLog.info("[Neobric/Mixin] %s.%s: %s → require 0 — its locals capture cannot be mapped to the current "
				+ "body's variable table; this one injector goes unattached with Mixin's warning instead of Mixin "
				+ "abandoning the target class for every mod", mixin.replace('/', '.'), handler, written);
		return 1;
	}

	/** Softens every FAIL_HARD locals capture on {@code mixin}'s injectors; returns how many. */
	public static int soften(ClassNode mixin) {
		if (!enabled() || mixin == null || mixin.methods == null) return 0;
		int softened = 0;
		for (MethodNode m : mixin.methods) {
			softened += soften(m.visibleAnnotations, mixin.name);
			softened += soften(m.invisibleAnnotations, mixin.name);
		}
		return softened;
	}

	private static int soften(List<AnnotationNode> annotations, String mixinName) {
		if (annotations == null) return 0;
		int softened = 0;
		for (AnnotationNode injector : annotations) {
			if (!INJECT_DESC.equals(injector.desc) || injector.values == null) continue;
			for (int i = 0; i + 1 < injector.values.size(); i += 2) {
				if (!"locals".equals(injector.values.get(i))) continue;
				if (injector.values.get(i + 1) instanceof String[] enumValue && enumValue.length == 2
						&& LOCAL_CAPTURE_DESC.equals(enumValue[0]) && "CAPTURE_FAILHARD".equals(enumValue[1])) {
					injector.values.set(i + 1, new String[] { LOCAL_CAPTURE_DESC, "CAPTURE_FAILSOFT" });
					softened++;
					NeobricLog.info("[Neobric/Mixin] %s: @Inject.locals CAPTURE_FAILHARD → CAPTURE_FAILSOFT — if the current "
							+ "method's locals differ from the ones this mixin was written against, that one injection is "
							+ "skipped with Mixin's own warning instead of killing the game", mixinName.replace('/', '.'));
				}
			}
		}
		return softened;
	}
}
