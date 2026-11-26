/* Copyright 2026 The Neobric Project. Licensed under the Apache License, Version 2.0. */
package net.neobric.kernel.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.IincInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

import net.neobric.kernel.util.NeobricLog;

/**
 * Gives a name-only {@code @Inject} the shape of the method Mixin actually binds when the only difference is that the
 * carrier re-typed, or appended, parameters the handler never reads.
 *
 * <p>This is the common cause of the "Invalid descriptor" refusals the kernel used to answer by deleting the injector:
 * the mod was compiled against a method whose parameters play the same roles as the ones the merged base declares, but a
 * carrier changed a parameter's type or added one at the end. The handler's body is unchanged — it does not read the
 * parameter that changed — so the only thing wrong is the method descriptor Mixin checks it against. No game, mod, class
 * or method identity is involved; the decision is made from the handler's own bytecode and the method its selector binds.
 *
 * <p>Proof demanded of every wrap:
 * <ul>
 *   <li>one {@code @Inject}, a bare-name selector that binds exactly one method in the one target, no group and no
 *       annotated parameters (a {@code @Local}, {@code @Share} or {@code @Coerce} would read the base's locals);</li>
 *   <li>the handler does not fit that method, and the method has at least one injection point the injector names;</li>
 *   <li>the handler's value parameters form a prefix of the bound method's parameters; a parameter whose type differs
 *       is never read by the handler body, and the extra parameters are all trailing;</li>
 *   <li>the callback is a {@code CallbackInfo}/{@code CallbackInfoReturnable} matching the bound method's return.</li>
 * </ul>
 * The original handler is moved aside under its mixin's mark and a wrapper of the original name carries the annotation.
 * The wrapper takes the bound method's parameters, hands the original exactly the values it asked for, and returns.
 * The mod's own code is untouched. {@link MixinHandlerShim#markAsides} re-points any self-references afterwards.
 *
 * <p>{@code -Dneobric.refusedBindingAdapt=off} leaves every refusal as it was (reported, then pruned by
 * {@link net.neobric.kernel.transform.GuestInjectorPruner}). Kept out of the decision whenever the shape evidence of
 * {@link MixinHandlerShim} already speaks for the injector: a reordered lambda is that rule's business, not a padding.
 */
public final class MixinRefusedBindingAdapter {
	public static final String PROPERTY = "neobric.refusedBindingAdapt";

	private static final String INJECT = "Lorg/spongepowered/asm/mixin/injection/Inject;";
	private static final String CALLBACK_INFO = "org/spongepowered/asm/mixin/injection/callback/CallbackInfo";
	private static final String CALLBACK_INFO_RETURNABLE =
			"org/spongepowered/asm/mixin/injection/callback/CallbackInfoReturnable";

	private MixinRefusedBindingAdapter() {
	}

	static boolean enabled() {
		// The handler-shim's own control must keep meaning "shut every shape adaptation off": a negative control
		// that flips only the older rule still has to see the unadapted, left-out mixin.
		return !"off".equalsIgnoreCase(System.getProperty(PROPERTY, "on"))
				&& !"off".equalsIgnoreCase(System.getProperty(MixinHandlerShim.PROPERTY, "on"))
				&& !"off".equalsIgnoreCase(System.getProperty(MixinHandlerShim.TABLE_PROPERTY, "on"));
	}

	/**
	 * The method {@code handler} will bind after this rule, for {@link MixinFit#refusedBinding} to consult before it
	 * reports a refusal the driver would prune. Null when nothing would be wrapped. Reads declarations only, so the
	 * target may have been parsed with {@code SKIP_CODE}.
	 */
	static MethodNode destination(MethodNode handler, ClassNode target) {
		if (!enabled() || handler == null || target == null || target.methods == null) return null;
		AnnotationNode inject = MixinFit.injectorOf(handler);
		if (inject == null || !INJECT.equals(inject.desc) || MixinFit.groupOf(handler) != null) return null;
		if (!annotated(handler).isEmpty()) return null;
		Plan plan = plan(handler, inject, target, false);
		return plan == null ? null : plan.bound();
	}

	/** Wraps every injector of {@code mixin} this rule can prove; returns how many. */
	public static int adapt(ClassNode mixin, Function<String, ClassNode> targets) {
		if (!enabled() || mixin == null || mixin.methods == null || targets == null) return 0;
		List<String> owners = MixinFit.mixinTargets(mixin);
		if (owners.size() != 1) return 0;
		ClassNode target = targets.apply(owners.getFirst());
		if (target == null) return 0;
		List<MethodNode> added = new ArrayList<>();
		int wrapped = 0;
		for (MethodNode handler : new ArrayList<>(mixin.methods)) {
			AnnotationNode inject = MixinFit.injectorOf(handler);
			if (inject == null || !INJECT.equals(inject.desc) || MixinFit.groupOf(handler) != null) continue;
			Plan plan = plan(handler, inject, target, false);
			if (plan == null) continue;
			MethodNode outer = wrap(mixin, handler, plan);
			added.add(outer);
			wrapped++;
			NeobricLog.info("[Neobric/Mixin] %s.%s was written for %s%s; this base binds the name to %s%s. The handler "
					+ "never reads the parameter(s) the carrier changed or added, so it now takes the bound method's shape "
					+ "and hands its own body the values it asked for", mixin.name.replace('/', '.'), outer.name, handler.name,
					handler.desc, plan.bound().name, plan.bound().desc);
		}
		mixin.methods.addAll(added);
		return wrapped;
	}

	/** The one shape this rule can hand over, or null. */
	private record Plan(AnnotationNode inject, boolean visible, MethodNode bound, int[] mapping) {
	}

	private static Plan plan(MethodNode handler, AnnotationNode inject, ClassNode target, boolean declarationsOnly) {
		List<String> selectors = MixinFit.stringList(MixinFit.value(inject, "method"));
		if (selectors.size() != 1) return null;
		MixinTargetSelectors.Pinned pinned = MixinTargetSelectors.pinned(selectors.getFirst(), target);
		// A descriptor in the selector is already the mod pinning a shape: moving it would be a guess about a method
		// the mod did not select. A bare name is the one form Mixin resolves to the first declaration.
		if (pinned == null || pinned.name() == null || pinned.desc() != null) return null;
		MethodNode bound = MixinTargetSelectors.one(handler, target);
		if (bound == null) return null;
		if (MixinFit.handlerFits(handler, bound.desc)) return null;
		if (MixinHandlerShim.destination(handler, target) != null) return null;
		Type[] wanted = Type.getArgumentTypes(handler.desc);
		Type[] available = Type.getArgumentTypes(bound.desc);
		if (wanted.length == 0 || wanted.length - 1 > available.length) return null;
		Type callback = wanted[wanted.length - 1];
		String callbackName = callback.getInternalName();
		boolean returnsValue = Type.getReturnType(bound.desc).getSort() != Type.VOID;
		if (!CALLBACK_INFO.equals(callbackName) && !CALLBACK_INFO_RETURNABLE.equals(callbackName)) return null;
		if (returnsValue != CALLBACK_INFO_RETURNABLE.equals(callbackName)) return null;
		boolean targetStatic = (bound.access & Opcodes.ACC_STATIC) != 0;
		if (targetStatic && (handler.access & Opcodes.ACC_STATIC) == 0) return null;
		int[] mapping = new int[wanted.length - 1];
		for (int i = 0; i < mapping.length; i++) {
			if (!available[i].equals(wanted[i]) && reads(handler, i)) return null;
			mapping[i] = i;
		}
		if (!declarationsOnly && !MixinFit.findsAPoint(inject, bound)) return null;
		boolean visible = handler.visibleAnnotations != null && contains(handler.visibleAnnotations, inject);
		return new Plan(inject, visible, bound, mapping);
	}

	/** Annotated parameters carry their own meaning in the base's locals; leave them to the other adapters. */
	private static List<AnnotationNode> annotated(MethodNode handler) {
		List<AnnotationNode> out = new ArrayList<>();
		for (List<AnnotationNode>[] side : List.of(handler.visibleParameterAnnotations == null ? new List[0]
				: handler.visibleParameterAnnotations, handler.invisibleParameterAnnotations == null ? new List[0]
				: handler.invisibleParameterAnnotations)) {
			for (List<AnnotationNode> at : side) if (at != null) out.addAll(at);
		}
		return out;
	}

	/** Whether the handler body reads parameter {@code index} (a differing type is safe only when it does not). */
	private static boolean reads(MethodNode handler, int index) {
		int slot = (handler.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
		Type[] params = Type.getArgumentTypes(handler.desc);
		for (int i = 0; i < index; i++) slot += params[i].getSize();
		if (handler.instructions == null) return false;
		for (org.objectweb.asm.tree.AbstractInsnNode insn : handler.instructions) {
			if (insn instanceof VarInsnNode var && var.var == slot
					&& var.getOpcode() >= Opcodes.ILOAD && var.getOpcode() <= Opcodes.ALOAD) return true;
			if (insn instanceof IincInsnNode iinc && iinc.var == slot) return true;
		}
		return false;
	}

	/** The outer handler takes the bound method's parameters and hands the original its own. */
	private static MethodNode wrap(ClassNode mixin, MethodNode handler, Plan plan) {
		MethodNode bound = plan.bound();
		Type[] inner = Type.getArgumentTypes(handler.desc);
		Type callback = inner[inner.length - 1];
		Type[] available = Type.getArgumentTypes(bound.desc);
		boolean targetStatic = (bound.access & Opcodes.ACC_STATIC) != 0;
		boolean handlerStatic = (handler.access & Opcodes.ACC_STATIC) != 0;
		String innerName = MixinHandlerShim.asideName(mixin.name, handler.name, CarrierDecisions.SUFFIX);
		Type[] outerParams = new Type[available.length + 1];
		System.arraycopy(available, 0, outerParams, 0, available.length);
		outerParams[available.length] = callback;
		MethodNode outer = new MethodNode(Opcodes.ASM9,
				(handler.access & ~Opcodes.ACC_STATIC) | (targetStatic ? Opcodes.ACC_STATIC : 0),
				handler.name, Type.getMethodDescriptor(Type.VOID_TYPE, outerParams), null, null);
		if (plan.visible()) outer.visibleAnnotations = new ArrayList<>(List.of(plan.inject()));
		else outer.invisibleAnnotations = new ArrayList<>(List.of(plan.inject()));
		int slot = targetStatic ? 0 : 1;
		int[] slots = new int[available.length + 1];
		for (int i = 0; i < available.length; i++) { slots[i] = slot; slot += available[i].getSize(); }
		slots[available.length] = slot;
		int stack = 0;
		if (!handlerStatic) { outer.instructions.add(new VarInsnNode(Opcodes.ALOAD, 0)); stack++; }
		for (int i = 0; i < plan.mapping().length; i++) {
			Type type = inner[i];
			if (available[plan.mapping()[i]].equals(type)) {
				outer.instructions.add(new VarInsnNode(type.getOpcode(Opcodes.ILOAD), slots[plan.mapping()[i]]));
			} else {
				// The original body never reads this parameter (that is the proof above), so hand it a value of the type
				// it was compiled for rather than the carrier's object: the call still verifies, and no behaviour changes.
				outer.instructions.add(defaultValue(type));
			}
			stack += type.getSize();
		}
		outer.instructions.add(new VarInsnNode(Opcodes.ALOAD, slots[available.length]));
		stack++;
		outer.instructions.add(MixinHandlerShim.callOwn(mixin, handlerStatic, innerName, handler.desc));
		outer.instructions.add(new InsnNode(Opcodes.RETURN));
		outer.maxStack = stack;
		outer.maxLocals = slot + 1;
		handler.name = innerName;
		handler.visibleAnnotations = without(handler.visibleAnnotations);
		handler.invisibleAnnotations = without(handler.invisibleAnnotations);
		return outer;
	}

	/** A value of {@code type} for a parameter the original body never reads. */
	private static org.objectweb.asm.tree.AbstractInsnNode defaultValue(Type type) {
		return switch (type.getSort()) {
			case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> new InsnNode(Opcodes.ICONST_0);
			case Type.LONG -> new InsnNode(Opcodes.LCONST_0);
			case Type.FLOAT -> new InsnNode(Opcodes.FCONST_0);
			case Type.DOUBLE -> new InsnNode(Opcodes.DCONST_0);
			default -> new InsnNode(Opcodes.ACONST_NULL);
		};
	}

	private static boolean contains(List<AnnotationNode> annotations, AnnotationNode wanted) {
		for (AnnotationNode annotation : annotations) if (annotation == wanted) return true;
		return false;
	}

	private static List<AnnotationNode> without(List<AnnotationNode> annotations) {
		if (annotations == null) return null;
		List<AnnotationNode> out = new ArrayList<>();
		for (AnnotationNode annotation : annotations) if (!INJECT.equals(annotation.desc)) out.add(annotation);
		return out;
	}
}
