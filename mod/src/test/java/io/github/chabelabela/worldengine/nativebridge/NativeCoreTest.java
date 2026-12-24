package io.github.chabelabela.worldengine.nativebridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class NativeCoreTest {
    /** Set by the Gradle test task to the freshly built library (see build.gradle). */
    private static final String LIBRARY_PROPERTY = "worldengine.native.path";

    private static NativeCore core;

    @BeforeAll
    static void loadCore() {
        String path = System.getProperty(LIBRARY_PROPERTY);
        assertNotNull(path, "the Gradle test task must set " + LIBRARY_PROPERTY);
        core = NativeCore.load(Path.of(path));
    }

    @Test
    void reportsAbiVersion() {
        assertEquals(NativeCore.EXPECTED_ABI_VERSION, core.abiVersion());
    }

    @Test
    void reportsTerrainVersion() {
        assertEquals(1, core.terrainVersion());
    }

    @Test
    void wrapsLoadFailuresInNativeCoreException(@TempDir Path dir) throws IOException {
        Path notALibrary = Files.writeString(dir.resolve("not-a-library.bin"), "hello");
        assertThrows(NativeCoreException.class, () -> NativeCore.load(notALibrary));
    }
}
