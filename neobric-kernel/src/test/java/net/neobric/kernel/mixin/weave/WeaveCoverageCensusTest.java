package net.neobric.kernel.mixin.weave;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * Which stages of the guest-mixin pipeline the real-Mixin weave tests actually exercise, read from the bytecode.
 *
 * <p>Three lists, all computed rather than typed in, so a new stage cannot be added without this test noticing:
 * <ul>
 *   <li>the classes {@code NeobricMixinService.getResourceAsStream} asks, with a guest config's bytes, which of its
 *       entries to leave out before Mixin reads the config;</li>
 *   <li>the adapters {@code NeobricMixinService.getClassNode} runs over every guest mixin before Mixin parses it;</li>
 *   <li>the stages {@code KernelMixinBootstrap.init} runs over every class after Mixin wove it.</li>
 * </ul>
 * Every stage is either {@link #WOVEN} — a weave test runs it and its off switch turns the behaviour off — or in
 * {@link #NOT_WOVEN_YET} with the reason. A stage in both, or an allowlist row whose stage no longer exists, fails.
 * The allowlist only shrinks: adding a weave scenario means deleting its row here, and the diff shows it.
 */
class WeaveCoverageCensusTest {
	private static final String SERVICE = "net/neobric/kernel/mixin/NeobricMixinService";
	private static final String BOOTSTRAP = "net/neobric/kernel/mixin/KernelMixinBootstrap";

	/**
	 * The off switches a stage's weave tests flip: constant {@code properties} declared by {@code owner} — the stage's
	 * own class unless the stage stands down on another class's switch. One per behaviour of the stage a test covers;
	 * none is an audit with no switch.
	 */
	record Switch(List<String> properties, String owner) {
		static Switch own(String... properties) {
			return new Switch(List.of(properties), null);
		}
	}

	/** stage (simple class name) -> the switch its weave test flips. The comment names the test. */
	static final Map<String, Switch> WOVEN = Map.ofEntries(
			// KernelGuestMixinAdapterWeaveTest; NativeAbsentTargetsWeaveTest flips NativeAbsentTargets' switch, which the
			// adapter's verdict reads, and this one as its native control.
			// The late judgment alone, by behaviour: PluginAddedRenameRetargetWeaveTest (a repair only MixinRetarget's plan makes).
			Map.entry("KernelGuestMixinAdapter", Switch.own("neobric.guestMixinAdapter", "neobric.lateMixinJudgment")), // + PluginAddedMixinRetargetWeaveTest
			Map.entry("FinalMixinApplications", Switch.own()), // WeaveHarnessSelfTest, MixinOutcomeWeaveTest
			// MixinOutcomeWeaveTest; the redirect of a widened static call in MixinAtWidenedRedirectWeaveTest.
			Map.entry("MixinAtWidenedCall", Switch.own("neobric.mixinAtWiden", "neobric.mixinAtWidenRedirect")),
			Map.entry("MixinStubRebind", Switch.own("neobric.mixinStubRebind")),
			// The whole retarget, and R3's census of carrier renames: MixinRetargetWeaveTest; its left exit:
			// MixinRetargetSleepPieceWeaveTest; its move into a renamed body nothing calls: MixinRetargetUncalledBodyWeaveTest;
			// R7 (a vanilla method the carrier replaced): MixinRetargetReplacedCallWeaveTest.
			Map.entry("MixinRetarget", Switch.own("neobric.mixinRetarget", "neobric.mixinRetarget.renameCensus",
					"neobric.mixinRetarget.renameCensus.leftExit", "neobric.mixinRetarget.renameCensus.uncalled",
					"neobric.mixinRetarget.replacedCall")),
			// The subtype pair in MixinSubtypeOwnerRetargetWeaveTest, the widened field in MixinRetypedFieldOwnerWeaveTest.
			Map.entry("MixinSubtypeOwnerRetarget", Switch.own("neobric.mixinSubtypeOwner", "neobric.mixinSubtypeOwner.retypedField")),
			Map.entry("MixinWrapOperationShim", Switch.own("neobric.wrapOperationShim")),
			Map.entry("MixinCollectionSourceAdapter", Switch.own("neobric.mixinCollectionSources")), // MixinCollectionSourceWeaveTest
			Map.entry("MixinSharedResultTransport", Switch.own("neobric.mixinSharedResults")), // MixinSharedResultTransportWeaveTest
			Map.entry("MixinDefaultPredicateAdapter", Switch.own("neobric.mixinDefaultPredicates")), // MixinDefaultPredicateAdapterWeaveTest
			Map.entry("MixinDefaultPredicateTransport", Switch.own("neobric.mixinDefaultPredicates")), // MixinDefaultPredicateTransportWeaveTest
			Map.entry("MixinReturnDecorationAdapter", Switch.own("neobric.mixinReturnDecorations")), // MixinReturnDecorationWeaveTest
			Map.entry("MixinDefaultCallbackTransport", Switch.own("neobric.mixinDefaultCallbacks")), // MixinDefaultCallbackTransportWeaveTest
			Map.entry("MixinNativePredicateSeam", Switch.own("neobric.nativePredicateSeams")), // MixinNativePredicateSeamWeaveTest
			Map.entry("MixinAbsorbedCallbackTransport", new Switch(List.of("neobric.mixinAbsorbedCall"), "net.neobric.kernel.mixin.MergedBaseAbsorbedCalls")), // MixinAbsorbedCallbackTransportWeaveTest
			Map.entry("MixinOperationSeamTransport", Switch.own("neobric.operationSeams", "neobric.operationSeams.locals", "neobric.operationSeams.additions")), // MixinOperationSeamTransportWeaveTest, NativeCallInliningRegisteredMixinsWeaveTest
			Map.entry("MixinSharedPredicateSeam", Switch.own("neobric.sharedPredicateSeams")), // MixinSharedPredicateSeamWeaveTest
			Map.entry("MixinCrossHostPredicateIsland", Switch.own("neobric.crossHostPredicateIslands")), // MixinCrossHostPredicateIslandWeaveTest
			Map.entry("MixinPredicateDelegateAdapter", Switch.own("neobric.mixinPredicateDelegates")), // MixinPredicateDelegateWeaveTest
			Map.entry("MixinResourceContinuationAdapter", Switch.own("neobric.mixinResourceContinuations")), // MixinResourceContinuationWeaveTest
			Map.entry("MixinNullableCompositeCallback", Switch.own("neobric.mixinNullableCompositeCallbacks")), // MixinNullableCompositeWeaveTest
			Map.entry("MixinDecodeScopeAdapter", Switch.own("neobric.decodeSourceScopes")), // MixinDecodeScopeWeaveTest
			Map.entry("MixinUnusedArgumentObserverAdapter", Switch.own("neobric.mixinUnusedArgumentObservers")), // MixinUnusedArgumentObserverWeaveTest
			Map.entry("MixinRelocatedCall", Switch.own("neobric.mixinRelocatedCall")),
			// soften() in MixinLocalsCaptureWeaveTest, softenRequirements() in MixinRequireFailSoftWeaveTest.
			Map.entry("MixinLocalsCapture", Switch.own("neobric.localsFailSoft", "neobric.requireFailSoft")),
			Map.entry("MixinAtShape", Switch.own("neobric.mixinAtShape")),
			Map.entry("MixinOverloadPin", Switch.own("neobric.mixinOverloadPin")),
			// MixinNativeTail stands down with VanillaEarlyReturns, whose split its test puts on the run's pre-Mixin chain.
			Map.entry("MixinNativeTail", new Switch(List.of("neobric.vanillaEarlyReturns"), "net.neobric.kernel.transform.VanillaEarlyReturns")),
			// MixinHandlerShimWeaveTest; its aside marks (run once, after every adapter): UncalledDecisionTwoMixinsWeaveTest.
			Map.entry("MixinHandlerShim", Switch.own("neobric.mixinHandlerShim", "neobric.mixinAsideMarks")),
			Map.entry("MixinAnonymousRetarget", Switch.own("neobric.mixinAnonymousDrift")),
			Map.entry("InterfaceDefaultConflictRepair", Switch.own("neobric.defaultConflictRepair")),
			Map.entry("MixinCameraRollAdapter", Switch.own("neobric.cameraRollCallbacks")),
			Map.entry("ReplacedCallRedirects", Switch.own("neobric.replacedCallRedirects")), // ReplacedCallRedirectsWeaveTest
			Map.entry("MixinTwinRebind", Switch.own("neobric.mixinTwinRebind")), // MixinTwinRebindWeaveTest
			Map.entry("ThinnedCallOrdinals", Switch.own("neobric.thinnedCallOrdinals")), // ThinnedCallOrdinalsWeaveTest
			Map.entry("AddedCallOccurrences", Switch.own("neobric.addedCallOccurrences")), // AddedCallOccurrencesWeaveTest
			Map.entry("NativeOccurrences", Switch.own("neobric.nativeOccurrences")), // NativeOccurrencePointWeaveTest
			Map.entry("MixinCapturedLocals", Switch.own("neobric.capturedLocals")), // MixinCapturedLocalsWeaveTest
			Map.entry("MixinExpressionThunks", Switch.own("neobric.expressionThunks")), // MixinExpressionThunksWeaveTest
			Map.entry("MixinRenamedBodyEdges", Switch.own("neobric.renamedBodyEdges")), // MixinRenamedBodyEdgesWeaveTest
			Map.entry("MixinSplitBodyEdges", Switch.own("neobric.splitBodyEdges")), // MixinSplitBodyEdgesWeaveTest
			Map.entry("MixinReturnOrdinals", Switch.own("neobric.returnOrdinals")), // MixinReturnOrdinalsWeaveTest
			Map.entry("MixinShiftedPoints", Switch.own("neobric.shiftedPoints")), // MixinShiftedPointsWeaveTest
			Map.entry("NativeCallInlining", Switch.own("neobric.nativeCallInlining", "neobric.nativeCallInlining.registeredMixins")), // NativeCallInliningWeaveTest, NativeCallInliningRegisteredMixinsWeaveTest
			Map.entry("NativeLocalMaterialization", Switch.own("neobric.nativeLocalMaterialization")), // NativeLocalMaterializationWeaveTest
			Map.entry("NativeLocalPins", Switch.own("neobric.nativeLocalPins")), // NativeLocalPinsWeaveTest
			Map.entry("UncalledDecisionEntries", Switch.own("neobric.uncalledDecisionEntries")), // UncalledDecisionEntriesWeaveTest
			Map.entry("NativeDecisionIsland", Switch.own("neobric.nativeDecisionIsland")), // NativeDecisionIslandWeaveTest
			Map.entry("NativeConsumerStores", Switch.own("neobric.nativeConsumerStores")), // NativeConsumerStoresWeaveTest
			Map.entry("NativeValueStores", Switch.own("neobric.nativeValueStores")), // NativeValueStoresWeaveTest
			Map.entry("ReplacedDecisionValues", Switch.own("neobric.replacedDecisionValues")), // ReplacedDecisionValuesWeaveTest
			Map.entry("CarrierDecisions", Switch.own("neobric.carrierDecisions")), // CarrierDecisionsWeaveTest
			Map.entry("CarrierGuardedPoints", Switch.own("neobric.carrierGuardedPoints")), // CarrierGuardedPointsWeaveTest
			Map.entry("CarrierDefaultChains", Switch.own("neobric.carrierDefaultChains")), // CarrierDefaultChainsWeaveTest
			Map.entry("CarrierReturnedCalls", Switch.own("neobric.carrierReturnedCalls")), // CarrierReturnedCallsWeaveTest
			Map.entry("NativeSliceOccurrences", Switch.own("neobric.nativeSliceOccurrences")), // NativeSliceOccurrencesWeaveTest
			Map.entry("MixinGuiItemCaptureAdapter", Switch.own("neobric.guiItemCaptureAnchor")),
			// The block rows: MixinShearsRelayWeaveTest; the sheep and snow golem rows: MixinShearsRelayMobsWeaveTest.
			Map.entry("MixinShearsRelay", Switch.own("neobric.shearsRelay", "neobric.shearsRelayMobs")),
			Map.entry("InsertedLambdaArgumentShim", Switch.own("neobric.insertedLambdaArguments")),
			Map.entry("MixinPlayerWorldCallbackAdapter", Switch.own("neobric.playerWorldCallbacks")),
			// The neighbour-change wrap, TAIL and reaction-point handler: CarpetFluidMixinAdapterWeaveTest, MixinFluidReactionWeaveTest;
			// HEAD handlers: FluidPairMixinAdaptersWeaveTest. The adapter also stands down with neobric.playerWorldCallbacks
			// (MixinPlayerWorldCallbackAdapter.PROPERTY, read through its enabled()), which no weave test flips: carpet-gate.py's
			// baseline run does, in a dedicated server.
			Map.entry("MixinFluidReactionAdapter", Switch.own("neobric.fluidReactionNeighbourChange", "neobric.fluidReactionNeighbourChange.head")),
			Map.entry("NativeCoremodParity", Switch.own("neobric.flowerPotRepair")), // NativeCoremodParityWeaveTest
			Map.entry("PostMixinFixups", Switch.own("neobric.postMixinFixups")), // PostMixinFixupsWeaveTest
			Map.entry("UncalledValueRelay", Switch.own("neobric.uncalledValueRelay")), // UncalledValueRelayWeaveTest
			Map.entry("PostMixinCodecReturnArbitration", Switch.own("neobric.postMixinCodecArbitration")), // PostMixinCodecReturnArbitrationWeaveTest
			Map.entry("PostMixinCallbackPriority", Switch.own()), // MixinNullableCompositeWeaveTest's absent installed-callback control
			// No switch: without it NeoForge's postRegisterEvents runs as shipped. RegisterEventsSeamWeaveTest weaves a guest on it.
			Map.entry("RegisterEventsSeam", Switch.own()),
			Map.entry("FabricRegistryInitializationMixinAdapter", Switch.own("neobric.fabricRegistryInitialization")),
			// FabricFreezeHookMixinAdapter stands down with FabricFreezePointInjector, whose hooks its test puts on the pre-Mixin chain.
			Map.entry("FabricFreezeHookMixinAdapter", new Switch(List.of("neobric.fabricFreezePoint"), "net.neobric.kernel.transform.FabricFreezePointInjector")),
			Map.entry("FabricCreativePagerMixinAdapter", Switch.own("neobric.fabricCreativeKeyboard")),
			Map.entry("FabricRegistryLoaderMixinAdapter", Switch.own("neobric.fabricRegistryLoader")),
			Map.entry("FabricBlockStateCodecMixinAdapter", Switch.own("neobric.blockStateModelFormats")),
			Map.entry("FabricCommonPayloadMixinAdapter", Switch.own("neobric.playPayloadFallThrough")), // FabricCommonPayloadMixinAdapterWeaveTest
			Map.entry("MixinPrivateDefaultCollision", Switch.own("neobric.mixinPrivateDefaults")), // MixinPrivateDefaultCollisionWeaveTest
			Map.entry("FabricItemDamageMixinAdapter", Switch.own("neobric.itemDamageHandler")), // FabricItemDamageMixinAdapterWeaveTest
			Map.entry("FabricClientMixinAnchors", Switch.own("neobric.fabricClientAnchors")),
			Map.entry("CarrierHelperResults", Switch.own("neobric.carrierHelperResults")), // CarrierHelperResultsWeaveTest
			Map.entry("CarrierMethodReferences", Switch.own("neobric.carrierMethodReferences")), // CarrierMethodReferencesWeaveTest
			Map.entry("MixinStructurePlacementAdapter", Switch.own("neobric.structurePlacementCallbacks")),
			// KeyActionExitsWeaveTest and CreateKeyboardMixinAdapterWeaveTest switch it off alone too: it alone is the whole
			// repair, and MixinReturnOrdinals alone is not (the release still reaches the final hooks).
			Map.entry("MixinKeyActionAdapter", Switch.own("neobric.keyActionCallbacks")),
			Map.entry("MixinSpriteLoaderCallbackAdapter", Switch.own("neobric.spriteLoaderCallbacks")),
			Map.entry("MixinCarrierCallbackAdapters", Switch.own("neobric.carrierCallbackAdapters")),
			Map.entry("MixinBlockInteractionAdapters", Switch.own("neobric.blockInteractionAdapters")),
			Map.entry("MixinBlockQueryAdapters", Switch.own("neobric.blockQueryAdapters")),
			Map.entry("MixinEntitySoundCallbackAdapter", Switch.own("neobric.entitySoundCallbacks")),
			Map.entry("MixinHudContextAdapter", Switch.own("neobric.hudContextCallbacks")),
			// The injectors Mixin rejects outright, taken out at the end of getClassNode: MixinRefusedBindingWeaveTest.
			Map.entry("GuestInjectorPruner", Switch.own("neobric.guestInjectorPruner.refused")),
			// Records each mixin's call-point injectors for the contention report; changes no mixin. Its off control
			// in ContendedCallSitesWeaveTest weaves the same bytes and reports nothing.
			Map.entry("ContendedCallSites", Switch.own("neobric.contendedCallSites")));

	private static final String NO_SCENARIO = "no weave scenario yet; ClassNode-level tests only";
	/**
	 * Only shrinks. Every row is a stage whose output no CI test has yet run through the real weave. Empty: the last row,
	 * FabricItemDamageMixinAdapter, has FabricItemDamageMixinAdapterWeaveTest.
	 */
	static final Map<String, String> NOT_WOVEN_YET = notWovenYet(
			// Tested at the ClassNode level (MixinFitHandlerFitTest, KernelGuestMixinAdapterRejectionTest); no real weave yet.
			"MixinRefusedBindingAdapter");

	@Test void everyPipelineStageIsWovenOrListedWithAReason() throws Exception {
		Set<String> configTime = configTimeStages();
		Set<String> preMixin = preMixinAdapters();
		Set<String> postMixin = postMixinStages();
		assertEquals(Set.of("KernelGuestMixinAdapter"), configTime, "the config-time stages changed; place the new one in a list");
		assertTrue(preMixin.size() >= 40, "the census could not read getClassNode's adapters: " + preMixin);
		assertEquals(Set.of("NativeCoremodParity", "PostMixinFixups", "UncalledValueRelay", "InterfaceDefaultConflictRepair",
				"PostMixinCodecReturnArbitration", "PostMixinCallbackPriority", "RegisterEventsSeam"), postMixin, "the post-Mixin stages changed; place the new one in a list");

		Set<String> stages = new TreeSet<>(configTime);
		stages.addAll(preMixin);
		stages.addAll(postMixin);
		assertEquals(List.of(), problems(stages, WOVEN.keySet(), NOT_WOVEN_YET.keySet()));
		for (var woven : WOVEN.entrySet()) {
			for (String property : woven.getValue().properties()) assertSwitchBelongsTo(woven.getKey(), property, woven.getValue().owner());
		}

		long config = configTime.stream().filter(WOVEN::containsKey).count();
		long pre = preMixin.stream().filter(WOVEN::containsKey).count();
		long post = postMixin.stream().filter(WOVEN::containsKey).count();
		System.out.printf("weave coverage: config-time %d/%d, getClassNode %d/%d, post-Mixin %d/%d%n", config,
				configTime.size(), pre, preMixin.size(), post, postMixin.size());
	}

	/** The census must be able to see an undeclared stage, an overlap and a stale row, or it proves nothing. */
	@Test void theCensusCanFail() {
		Set<String> stages = new TreeSet<>(NOT_WOVEN_YET.keySet());
		stages.addAll(WOVEN.keySet());
		stages.add("BrandNewAdapter");
		assertEquals(List.of("undeclared: BrandNewAdapter"), problems(stages, WOVEN.keySet(), NOT_WOVEN_YET.keySet()));

		Set<String> both = new TreeSet<>(NOT_WOVEN_YET.keySet());
		both.add("MixinAtWidenedCall");
		stages.remove("BrandNewAdapter");
		assertEquals(List.of("both woven and allowlisted: MixinAtWidenedCall"), problems(stages, WOVEN.keySet(), both));

		Set<String> gone = new TreeSet<>(stages);
		gone.remove("MixinShearsRelay");
		assertEquals(List.of("woven but no longer a stage: MixinShearsRelay"), problems(gone, WOVEN.keySet(), NOT_WOVEN_YET.keySet()));

		// An allowlist row whose stage is gone: the list only shrinks (it is empty now), so the row is one written for the check.
		Set<String> allowlisted = new TreeSet<>(NOT_WOVEN_YET.keySet());
		allowlisted.add("RetiredAdapter");
		assertEquals(List.of("allowlisted but no longer a stage: RetiredAdapter"), problems(stages, WOVEN.keySet(), allowlisted));
	}

	static List<String> problems(Set<String> stages, Set<String> woven, Set<String> allowlisted) {
		List<String> problems = new java.util.ArrayList<>();
		for (String stage : stages) {
			if (woven.contains(stage) && allowlisted.contains(stage)) problems.add("both woven and allowlisted: " + stage);
			else if (!woven.contains(stage) && !allowlisted.contains(stage)) problems.add("undeclared: " + stage);
		}
		for (String row : allowlisted) if (!stages.contains(row)) problems.add("allowlisted but no longer a stage: " + row);
		for (String row : woven) if (!stages.contains(row)) problems.add("woven but no longer a stage: " + row);
		return problems;
	}

	/**
	 * A scenario cannot claim adapter X while flipping Y's switch: the switch must be one of X's own constants, or of
	 * the one class X is declared to stand down with.
	 */
	private static void assertSwitchBelongsTo(String stage, String property, String owner) throws Exception {
		Class<?> type = owner != null ? Class.forName(owner) : stageClass(stage);
		for (Field field : type.getDeclaredFields()) {
			if (Modifier.isStatic(field.getModifiers()) && field.getType() == String.class) {
				field.setAccessible(true);
				if (property.equals(field.get(null))) return;
			}
		}
		fail(type.getSimpleName() + " declares no constant " + property + ", so the weave scenario for "
				+ stage + " does not switch it off");
	}

	private static Class<?> stageClass(String stage) throws ClassNotFoundException {
		try {
			return Class.forName("net.neobric.kernel.mixin." + stage);
		} catch (ClassNotFoundException notAnAdapter) {
			return Class.forName("net.neobric.kernel.transform." + stage); // a post-Mixin stage
		}
	}

	/**
	 * Every class getResourceAsStream hands a guest config's bytes to and takes back the entries to leave out — the
	 * rewrites the service makes itself (relaxation, the named suppression list) are not separate stages.
	 */
	static Set<String> configTimeStages() throws IOException {
		ClassNode service = read(SERVICE);
		MethodNode getResourceAsStream = service.methods.stream().filter(m -> m.name.equals("getResourceAsStream")
				&& m.desc.equals("(Ljava/lang/String;)Ljava/io/InputStream;")).findFirst().orElseThrow();
		Set<String> stages = new TreeSet<>();
		for (AbstractInsnNode insn : getResourceAsStream.instructions) {
			if (insn.getOpcode() == Opcodes.INVOKESTATIC && insn instanceof MethodInsnNode call
					&& call.owner.startsWith("net/neobric/kernel/mixin/") && !call.owner.equals(SERVICE)
					&& call.desc.contains("[B") && call.desc.endsWith(")Ljava/util/List;")) {
				stages.add(call.owner.substring(call.owner.lastIndexOf('/') + 1));
			}
		}
		return stages;
	}

	/** Every class getClassNode hands a guest mixin's ClassNode to, the transform package's pruner included. */
	static Set<String> preMixinAdapters() throws IOException {
		ClassNode service = read(SERVICE);
		MethodNode getClassNode = service.methods.stream().filter(m -> m.name.equals("getClassNode")
				&& m.desc.equals("(Ljava/lang/String;ZI)Lorg/objectweb/asm/tree/ClassNode;")).findFirst().orElseThrow();
		Set<String> adapters = new TreeSet<>();
		for (AbstractInsnNode insn : getClassNode.instructions) {
			if (insn.getOpcode() == Opcodes.INVOKESTATIC && insn instanceof MethodInsnNode call
					&& (call.owner.startsWith("net/neobric/kernel/mixin/") || call.owner.startsWith("net/neobric/kernel/transform/"))
					&& call.desc.contains("Lorg/objectweb/asm/tree/ClassNode;")) {
				adapters.add(call.owner.substring(call.owner.lastIndexOf('/') + 1));
			}
		}
		return adapters;
	}

	/** The stages of the (String, byte[]) -> byte[] lambda KernelMixinBootstrap.init installs after Mixin. */
	static Set<String> postMixinStages() throws IOException {
		ClassNode bootstrap = read(BOOTSTRAP);
		Set<String> stages = new TreeSet<>();
		for (MethodNode method : bootstrap.methods) {
			if (!method.name.startsWith("lambda$init$") || !method.desc.endsWith("Ljava/lang/String;[B)[B")) continue;
			for (AbstractInsnNode insn : method.instructions) {
				if (insn instanceof MethodInsnNode call && (call.owner.startsWith("net/neobric/kernel/transform/")
						|| call.owner.startsWith("net/neobric/kernel/mixin/")) && !call.owner.endsWith("/MixinWeaverSlot")) {
					stages.add(call.owner.substring(call.owner.lastIndexOf('/') + 1));
				}
			}
		}
		return stages;
	}

	private static Map<String, String> notWovenYet(String... stages) {
		Map<String, String> rows = new LinkedHashMap<>();
		for (String stage : stages) rows.put(stage, NO_SCENARIO);
		return rows;
	}

	private static ClassNode read(String internalName) throws IOException {
		try (InputStream in = WeaveCoverageCensusTest.class.getClassLoader().getResourceAsStream(internalName + ".class")) {
			assertNotNull(in, internalName + " is not on the test classpath");
			ClassNode node = new ClassNode();
			new ClassReader(in).accept(node, 0);
			return node;
		}
	}
}
