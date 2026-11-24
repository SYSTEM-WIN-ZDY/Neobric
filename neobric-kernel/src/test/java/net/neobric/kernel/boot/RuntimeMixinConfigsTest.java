package net.neobric.kernel.boot;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import net.neobric.api.Ecosystem;
import net.neobric.kernel.TestFixtures;
import net.neobric.kernel.TestFixtures.Fixture;
import net.neobric.kernel.mixin.MixinConfigOwners;

/** NeoForge's own jar declares a mixin config; the kernel registers it as the genuine loader does. */
class RuntimeMixinConfigsTest {
	private static final Path STAGED = TestFixtures.stagedRoot();

	@Test void neoForgesRuntimeJarContributesItsOwnAccessorConfig() {
		Path neo = STAGED.resolve(TestFixtures.NEO_CARRIER_JAR);
		TestFixtures.requireFile(Fixture.STAGED, neo, "staged NeoForge runtime absent");
		List<KernelForgeFamilyMixins.ForgeMixinConfig> configs = KernelBoot.discoverForgeMixinConfigs(List.of(neo), "runtime jar");
		assertEquals(List.of(new KernelForgeFamilyMixins.ForgeMixinConfig("neoforge.mixins.json", "neoforge", neo, Ecosystem.NEOFORGE)), configs);
		assertEquals(List.of("neoforge.mixins.json"),
				KernelForgeFamilyMixins.select(configs).stream().map(MixinConfigOwners.Owned::config).toList(),
				"nothing arbitrates NeoForge's own jar away");
	}

}
