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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Pins which registered configs get relaxed. The distinction is invisible until exactly one injector fails to
 * patch, at which point it decides between a soft skip and a fatal {@code MixinApplyError} that aborts the launch.
 */
class NeobricMixinServiceTest {
	private static final List<String> SAMPLE = List.of(
			"forge.mixins.json",
			"neoforge.mixins.json",
			"minecraft.mixins.json",
			"neobric-kernel.mixins.json",
			"bookshelf.common.mixins.json",
			"geckolib.mixins.json");

	@AfterEach
	void reset() {
		System.clearProperty("neobric.relaxGuestMixins");
		System.clearProperty("neobric.relaxMixinOverwrites");
		System.clearProperty("neobric.suppressMixins");
		System.clearProperty("neobric.keepMixins");
		System.clearProperty(net.neobric.kernel.transform.GuestInjectorPruner.PROPERTY);
		System.clearProperty(FabricRegistryInitializationMixinAdapter.PROPERTY);
		NeobricMixinService.setGuestConfigs(List.of());
	}

	/**
	 * No configuration is suppressed by name, with the pruner on or off. Leaving the reader-deserializer pair out
	 * whole while the pruner is off is decided from the mixin's source (PrunerOffWholeMixinRefusalTest), not from a
	 * config identity listed here.
	 */
    @Test void noConfigurationIdentityIsSuppressedWithoutItsSourceProtocol() {
        MergedBaseMixinCompat.reset();
        assertTrue(MergedBaseMixinCompat.SUPPRESSED_UNLESS_PRUNED.isEmpty());
        assertTrue(NeobricMixinService.suppressedMixinsFor("fabric-model-loading-api-v1.mixins.json").isEmpty());
        System.setProperty(net.neobric.kernel.transform.GuestInjectorPruner.PROPERTY,"off");
        assertTrue(NeobricMixinService.suppressedMixinsFor("fabric-model-loading-api-v1.mixins.json").isEmpty());
    }

	/**
	 * {@code -Dneobric.keepMixins} has to reach the SHIPPED suppression list, not just the adapter's derived one.
	 * It did not, and the failure mode is the expensive kind: re-testing a hand-pinned entry changed nothing while
	 * looking exactly like the mixin having been tried and re-suppressed. Both former pins
	 * ({@code SynchronizeRegistriesTaskMixin}, jade's {@code FogRendererMixin}) were diagnosed only once this
	 * worked.
	 */
	/**
	 * A hand-listed or property-listed suppression removes the mixin before Mixin reads the config, so it never
	 * runs — and it used to leave one log line and nothing in the report. It is a confirmed removal the kernel
	 * made on purpose: in the ledger, on the mod's row, and not a continue-or-quit question.
	 */
	@Test
	void aSuppressionByNameIsAConfirmedFindingThatAsksNothing(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
			throws Exception {
		System.setProperty(FabricRegistryInitializationMixinAdapter.PROPERTY, "off");
		String config = "fabric-registry-sync-v0.mixins.json";
		String pkg = "net.fabricmc.fabric.mixin.registry.sync";
		System.setProperty("neobric.suppressMixins",config+":BootstrapMixin,"+config+":PropertyListedMixin");
		java.nio.file.Path jar = dir.resolve("registry-sync.jar");
		try (var out = new java.util.jar.JarOutputStream(java.nio.file.Files.newOutputStream(jar))) {
			out.putNextEntry(new java.util.jar.JarEntry(config));
			out.write(("{\"required\":true,\"package\":\"" + pkg + "\",\"mixins\":[\"BootstrapMixin\",\"StillRunsMixin\","
					+ "\"PropertyListedMixin\"]}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
			out.closeEntry();
		}
		System.setProperty("neobric.suppressMixins", config + ":BootstrapMixin," + config + ":PropertyListedMixin");
		net.neobric.api.CompatibilityFindings.reset();
		try (var loader = new net.neobric.kernel.classloading.NeobricClassLoader(new java.net.URL[] {jar.toUri().toURL()},
				getClass().getClassLoader())) {
			NeobricMixinService.bind(loader, net.fabricmc.api.EnvType.CLIENT);
			String rewritten;
			try (var in = new NeobricMixinService().getResourceAsStream(config)) {
				rewritten = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
			}
			assertFalse(rewritten.contains("BootstrapMixin") || rewritten.contains("PropertyListedMixin"), rewritten);

			var findings = net.neobric.api.CompatibilityFindings.all();
			var hand = findings.stream().filter(f -> f.id().equals(MixinCompatibility.id(config, pkg + ".BootstrapMixin")))
					.findFirst().orElseThrow(() -> new AssertionError("no finding for the hand-listed mixin: " + findings));
			assertTrue(hand.confidence() == net.neobric.api.CompatibilityFinding.Confidence.CONFIRMED && !hand.required(),
					hand.toString());
			assertTrue(hand.evidence().contains("source=-Dneobric.suppressMixins"), hand.evidence().toString());
			assertTrue(hand.evidence().contains("config required=true"), "the mod's own declaration is kept: " + hand.evidence());
			var property = findings.stream().filter(f -> f.id().equals(MixinCompatibility.id(config, pkg + ".PropertyListedMixin")))
					.findFirst().orElseThrow();
			assertTrue(property.evidence().contains("source=-Dneobric.suppressMixins"), property.evidence().toString());
			assertTrue(findings.stream().noneMatch(f -> f.id().contains("StillRunsMixin")), "a kept mixin is not reported");
			assertTrue(net.neobric.api.CompatibilityFindings.confirmedRequired().isEmpty());
		} finally {
			NeobricMixinService.bind(null, net.fabricmc.api.EnvType.SERVER);
			net.neobric.api.CompatibilityFindings.reset();
		}
	}

	/**
	 * What MixinOverlapLint reads: the config as Mixin was served it, so a mixin the kernel dropped is not half of an
	 * overlap, and the jar's own bytes for a config nothing rewrote.
	 */
	@Test
	void theServedConfigIsTheOneMixinReadNotTheJars(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
			throws Exception {
		String config = "overlap-served.mixins.json";
		String untouched = "overlap-untouched.mixins.json";
		String json = "{\"package\":\"x.y\",\"mixins\":[\"Kept\",\"Dropped\"]}";
		java.nio.file.Path jar = dir.resolve("served.jar");
		try (var out = new java.util.jar.JarOutputStream(java.nio.file.Files.newOutputStream(jar))) {
			for (String name : List.of(config, untouched)) {
				out.putNextEntry(new java.util.jar.JarEntry(name));
				out.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
				out.closeEntry();
			}
		}
		System.setProperty("neobric.suppressMixins", config + ":Dropped");
		try (var loader = new net.neobric.kernel.classloading.NeobricClassLoader(new java.net.URL[] {jar.toUri().toURL()},
				getClass().getClassLoader())) {
			NeobricMixinService.bind(loader, net.fabricmc.api.EnvType.CLIENT);
			byte[] read;
			try (var in = new NeobricMixinService().getResourceAsStream(config)) {
				read = in.readAllBytes();
			}
			assertFalse(new String(read, java.nio.charset.StandardCharsets.UTF_8).contains("Dropped"), "precondition");
			assertArrayEquals(read, NeobricMixinService.servedConfig(config));
			assertEquals(json, new String(NeobricMixinService.servedConfig(untouched), java.nio.charset.StandardCharsets.UTF_8));
		} finally {
			NeobricMixinService.bind(null, net.fabricmc.api.EnvType.SERVER);
			net.neobric.api.CompatibilityFindings.reset();
		}
	}

	/**
	 * What NativeCallInlining reads as the registered mixins an inline may conflict with: only the ones Mixin applies. A
	 * mixin named as suppressed is not listed; one the list named is asked again later, so a config served afterwards
	 * without it (here a property-named drop, as a derived one would be) takes it out of the conflicts too.
	 */
	@Test
	void theRegisteredMixinsAnInlineConflictsWithAreTheOnesMixinApplies(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir)
			throws Exception {
		String early = "registered-early.mixins.json", late = "registered-late.mixins.json";
		java.nio.file.Path jar = dir.resolve("registered.jar");
		try (var out = new java.util.jar.JarOutputStream(java.nio.file.Files.newOutputStream(jar))) {
			for (var config : java.util.Map.of(early, List.of("Kept", "Named"), late, List.of("Late", "DroppedLater")).entrySet()) {
				out.putNextEntry(new java.util.jar.JarEntry(config.getKey()));
				out.write(("{\"package\":\"x.y\",\"mixins\":[\"" + String.join("\",\"", config.getValue()) + "\"]}")
						.getBytes(java.nio.charset.StandardCharsets.UTF_8));
				out.closeEntry();
				for (String mixin : config.getValue()) {
					out.putNextEntry(new java.util.jar.JarEntry("x/y/" + mixin + ".class"));
					org.objectweb.asm.ClassWriter writer = new org.objectweb.asm.ClassWriter(0);
					writer.visit(org.objectweb.asm.Opcodes.V21, org.objectweb.asm.Opcodes.ACC_PUBLIC, "x/y/" + mixin, null, "java/lang/Object", null);
					writer.visitEnd();
					out.write(writer.toByteArray());
					out.closeEntry();
				}
			}
		}
		System.setProperty("neobric.suppressMixins", early + ":Named");
		NeobricMixinService.setGuestConfigs(List.of(early, late));
		try (var loader = new net.neobric.kernel.classloading.NeobricClassLoader(new java.net.URL[] {jar.toUri().toURL()},
				getClass().getClassLoader())) {
			NeobricMixinService.bind(loader, net.fabricmc.api.EnvType.CLIENT);
			assertEquals(List.of("x/y/Kept", "x/y/Late", "x/y/DroppedLater"),
					NeobricMixinService.registeredMixins().stream().map(m -> m.name).toList(), "a mixin named as suppressed is not listed");
			assertFalse(NeobricMixinService.registeredMixinApplies("x/y/Named"));
			assertTrue(NeobricMixinService.registeredMixinApplies("x/y/DroppedLater"), "listed, and its config not served yet");

			System.setProperty("neobric.suppressMixins", late + ":DroppedLater");
			try (var in = new NeobricMixinService().getResourceAsStream(late)) {
				assertFalse(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).contains("DroppedLater"), "precondition");
			}
			System.clearProperty("neobric.suppressMixins");
			assertFalse(NeobricMixinService.registeredMixinApplies("x/y/DroppedLater"), "its config was served without it");
			assertTrue(NeobricMixinService.registeredMixinApplies("x/y/Late"));
			assertTrue(NeobricMixinService.registeredMixinApplies("x/y/NeverListed"), "a mixin the list never named is applied");
		} finally {
			NeobricMixinService.bind(null, net.fabricmc.api.EnvType.SERVER);
			net.neobric.api.CompatibilityFindings.reset();
		}
	}

	@Test
	void keepMixinsOverridesTheShippedSuppressionList() {
		System.setProperty(FabricRegistryInitializationMixinAdapter.PROPERTY, "off");
		String config = "discovered.mixins.json";
        MergedBaseMixinCompat.SUPPRESSED_MIXINS.addAll(List.of(config+":BootstrapMixin",config+":MainMixin"));
		assertTrue(NeobricMixinService.suppressedMixinsFor(config).contains("BootstrapMixin"),
				"precondition: this entry ships in MergedBaseMixinCompat.SUPPRESSED_MIXINS");

		System.setProperty("neobric.keepMixins", config + ":BootstrapMixin");
		assertFalse(NeobricMixinService.suppressedMixinsFor(config).contains("BootstrapMixin"),
				"an explicit keepMixins must beat the shipped default");
		assertTrue(NeobricMixinService.suppressedMixinsFor(config).contains("MainMixin"),
				"and must not disturb its siblings — it names one mixin, not the config");
	}

	@Test
	void keepMixinsAlsoOverridesAnExplicitSuppressMixins() {
		String config = "example.mixins.json";
		System.setProperty("neobric.suppressMixins", config + ":SomeMixin");
		assertTrue(NeobricMixinService.suppressedMixinsFor(config).contains("SomeMixin"));

		System.setProperty("neobric.keepMixins", config + ":SomeMixin");
		assertFalse(NeobricMixinService.suppressedMixinsFor(config).contains("SomeMixin"),
				"keepMixins subtracts last, so it wins over suppressMixins too");
	}

	@Test
	void keepMixinsForAnUnrelatedConfigChangesNothing() {
		System.setProperty(FabricRegistryInitializationMixinAdapter.PROPERTY, "off");
		String config = "discovered.mixins.json";
        MergedBaseMixinCompat.SUPPRESSED_MIXINS.add(config+":BootstrapMixin");
		System.setProperty("neobric.keepMixins", "other.mixins.json:BootstrapMixin");
		assertTrue(NeobricMixinService.suppressedMixinsFor(config).contains("BootstrapMixin"),
				"the config name is part of the key — a same-named mixin elsewhere must not unpin this one");
	}

	@Test
	void restoredRegistryMixinsRunByDefaultAndExplicitSuppressionsStillWin() {
		String config = "fabric-registry-sync-v0.mixins.json";
		assertFalse(NeobricMixinService.suppressedMixinsFor(config).contains("BootstrapMixin"));
		assertFalse(NeobricMixinService.suppressedMixinsFor(config).contains("RegistryDataLoaderMixin"));
		System.setProperty("neobric.suppressMixins", config + ":BootstrapMixin");
		assertTrue(NeobricMixinService.suppressedMixinsFor(config).contains("BootstrapMixin"));
	}

	@Test
	void aGuestConfigNamedAfterAnEcosystemIsStillRelaxed() {
		// The exclusion used to be a PREFIX match on forge./neoforge./minecraft., which was harmless only while the
		// registered set was Fabric-only. A guest mod may legitimately name its config forge.mixins.json, and
		// leaving it strict turns one moved anchor into a fatal apply error.
		NeobricMixinService.setGuestConfigs(SAMPLE);

		assertTrue(NeobricMixinService.isRelaxedConfig("forge.mixins.json"));
		assertTrue(NeobricMixinService.isRelaxedConfig("neoforge.mixins.json"));
		assertTrue(NeobricMixinService.isRelaxedConfig("minecraft.mixins.json"));
		assertTrue(NeobricMixinService.isRelaxedConfig("bookshelf.common.mixins.json"));
		assertTrue(NeobricMixinService.isRelaxedConfig("geckolib.mixins.json"));
	}

	/**
	 * A config is a mixin config because a mod declared it, not because of how it is named: the boot's registration says
	 * so whatever the file is called (a renamed Mod Menu's {@code modmenu_mixins.modmenu.json} was never read by the
	 * guest-mixin adapter, so no pass knew which family wrote its mixins). An undeclared resource still needs the usual name.
	 */
	@Test
	void aDeclaredConfigIsAMixinConfigWhateverItIsCalled() {
		NeobricMixinService.setGuestConfigs(List.of("modmenu_mixins.modmenu.json"));
		assertTrue(NeobricMixinService.isMixinConfigName("modmenu_mixins.modmenu.json"));
		assertFalse(NeobricMixinService.isMixinConfigName("assets/modmenu/lang/en_us.json"));
		assertTrue(NeobricMixinService.isMixinConfigName("other.mixins.json"), "a config registered later keeps the usual name");
		NeobricMixinService.setGuestConfigs(List.of());
		assertFalse(NeobricMixinService.isMixinConfigName("modmenu_mixins.modmenu.json"), "only while declared");
	}

	/**
	 * A relaxed config's parent is relaxed too: Mixin reads it right after the child names it, and the child inherits
	 * the options it leaves out — C2ME's module configs take their injectors' defaultRequire of 1 from
	 * {@code c2me.mixins.json}, which no mod declares, and one injector that found nothing failed its whole target class.
	 */
	@Test
	void aParentThatARelaxedConfigNamesIsRelaxedToo() {
		NeobricMixinService.setGuestConfigs(List.of("c2me-base.mixins.json"));
		assertFalse(NeobricMixinService.isRelaxedConfig("c2me.mixins.json"), "never declared by itself");
		NeobricMixinService.noteParent("{ \"parent\" : \"c2me.mixins.json\", \"required\": true, \"package\": \"a.b\" }");
		assertTrue(NeobricMixinService.isRelaxedConfig("c2me.mixins.json"));
		NeobricMixinService.noteParent("{\"parent\":\"neobric-kernel.mixins.json\"}");
		assertFalse(NeobricMixinService.isRelaxedConfig("neobric-kernel.mixins.json"), "the kernel's own stays strict");
		NeobricMixinService.setGuestConfigs(List.of("c2me-base.mixins.json"));
		assertFalse(NeobricMixinService.isRelaxedConfig("c2me.mixins.json"), "a new registration starts over");
	}

	/**
	 * A config a mod registers after the boot ({@code Mixins.addConfiguration} from {@code preLaunch}) is a guest config:
	 * Essential's loader registers fabric-networking's for the jar it injects, whose accessor met NeoForge's own
	 * {@code getConnection} under the strict {@code @Overwrite} rule and failed the class.
	 */
	@Test
	void aConfigAModRegistersAfterTheBootIsAGuestConfigToo() {
		NeobricMixinService.setGuestConfigs(SAMPLE);
		assertFalse(NeobricMixinService.isRelaxedConfig("fabric-networking-api-v1.mixins.json"));
		NeobricMixinService.noteLateGuest("fabric-networking-api-v1.mixins.json");
		assertTrue(NeobricMixinService.isRelaxedConfig("fabric-networking-api-v1.mixins.json"), "read through the service after the boot");
		NeobricMixinService.noteLateGuest("neobric-kernel.mixins.json");
		assertFalse(NeobricMixinService.isRelaxedConfig("neobric-kernel.mixins.json"), "the kernel's own stays strict");
		NeobricMixinService.noteLateGuest("not-a-config.txt");
		assertFalse(NeobricMixinService.isRelaxedConfig("not-a-config.txt"));
		NeobricMixinService.setGuestConfigs(SAMPLE);
		assertFalse(NeobricMixinService.isRelaxedConfig("fabric-networking-api-v1.mixins.json"), "a new registration starts over");
	}

	@Test
	void theKernelsOwnConfigIsNeverRelaxed() {
		// The kernel authors no mixins today, but a failure in one it did author must crash loudly rather than be
		// silently skipped.
		NeobricMixinService.setGuestConfigs(SAMPLE);

		assertFalse(NeobricMixinService.isRelaxedConfig("neobric-kernel.mixins.json"));
	}

	@Test
	void aConfigThatWasNeverRegisteredIsNotRelaxed() {
		NeobricMixinService.setGuestConfigs(SAMPLE);

		assertFalse(NeobricMixinService.isRelaxedConfig("something-else.mixins.json"));
	}

	@Test
	void relaxGuestMixinsOffRestoresStrictBehaviourForEveryone() {
		System.setProperty("neobric.relaxGuestMixins", "off");
		NeobricMixinService.setGuestConfigs(SAMPLE);

		assertFalse(NeobricMixinService.isRelaxedConfig("bookshelf.common.mixins.json"));
		assertFalse(NeobricMixinService.isRelaxedConfig("geckolib.mixins.json"));
	}

	@Test
	void relaxMixinOverwritesStillWorksAsAnExplicitOverride() {
		NeobricMixinService.setGuestConfigs(List.of());

		System.setProperty("neobric.relaxMixinOverwrites", "explicit.mixins.json,prefixed.*");
		assertTrue(NeobricMixinService.isRelaxedConfig("explicit.mixins.json"));
		assertTrue(NeobricMixinService.isRelaxedConfig("prefixed.anything.json"));
		assertFalse(NeobricMixinService.isRelaxedConfig("unlisted.mixins.json"));
	}
}
