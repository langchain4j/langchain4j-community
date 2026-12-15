package dev.langchain4j.community.store.embedding.valkey;

import static org.assertj.core.api.Assertions.assertThat;

import glide.api.GlideClient;
import java.net.URI;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

class ValkeyGlideNativeJarTest {

    /**
     * Platform-classified valkey-glide jars only contain one OS family. The
     * published module must depend on the default jar so macOS and Windows
     * consumers are not pinned to the Linux artifact from the release machine.
     */
    @Test
    void valkeyGlideJarContainsNativesForEverySupportedOs() throws Exception {
        URI location = GlideClient.class
                .getProtectionDomain()
                .getCodeSource()
                .getLocation()
                .toURI();
        Path jar = Path.of(location);
        String fileName = jar.getFileName().toString();
        assertThat(jar).isRegularFile();
        // Classified artifacts are named valkey-glide-<version>-<os>.jar.
        // The default multi-platform jar has no OS classifier in the file name.
        assertThat(fileName).startsWith("valkey-glide-").endsWith(".jar");
        assertThat(fileName).doesNotContain("linux", "osx", "windows", "musl");

        try (var fs = FileSystems.newFileSystem(jar)) {
            Set<String> natives;
            try (Stream<Path> paths = Files.walk(fs.getPath("/natives"))) {
                natives = paths.filter(Files::isRegularFile).map(Path::toString).collect(Collectors.toSet());
            }
            assertThat(natives)
                    .contains(
                            "/natives/linux/x86_64/libglide_rs.so",
                            "/natives/linux/aarch64/libglide_rs.so",
                            "/natives/linux_musl/x86_64/libglide_rs.so",
                            "/natives/linux_musl/aarch64/libglide_rs.so",
                            "/natives/osx/x86_64/libglide_rs.dylib",
                            "/natives/osx/aarch64/libglide_rs.dylib",
                            "/natives/windows/x86_64/glide_rs.dll");
        }
    }
}
