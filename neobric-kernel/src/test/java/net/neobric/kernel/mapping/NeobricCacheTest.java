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

package net.neobric.kernel.mapping;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NeobricCacheTest {
	@Test
	void keyIsStableAndCollisionResistant() throws Exception {
		assertEquals(NeobricCache.key("a", "b"), NeobricCache.key("a", "b"));
		assertNotEquals(NeobricCache.key("a", "b"), NeobricCache.key("ab"));
		assertNotEquals(NeobricCache.key("a", "b"), NeobricCache.key("b", "a"));
	}

	@Test
	void keyDependsOnFileContents(@TempDir Path dir) throws Exception {
		Path a = Files.writeString(dir.resolve("a.bin"), "hello");
		Path b = Files.writeString(dir.resolve("b.bin"), "world");

		assertNotEquals(NeobricCache.key("1.21.11", a), NeobricCache.key("1.21.11", b));
		assertEquals(NeobricCache.sha256(a), NeobricCache.sha256(a));
	}

	@Test
	void resolveAndIsCached(@TempDir Path dir) throws Exception {
		NeobricCache cache = new NeobricCache(dir.resolve("cache"));
		String key = NeobricCache.key("mymod", "1.0");
		Path out = cache.resolve("mymod", key, ".jar");

		assertTrue(out.startsWith(cache.dir()));
		assertFalse(NeobricCache.isCached(out));

		Files.writeString(out, "x");
		assertTrue(NeobricCache.isCached(out));
	}
}
