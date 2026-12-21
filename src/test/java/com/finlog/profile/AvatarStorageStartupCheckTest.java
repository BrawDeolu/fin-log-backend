package com.finlog.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AvatarStorageStartupCheckTest {

    @TempDir
    Path tmp;

    @Test
    void createsMissingDirectoryAndLeavesNoProbeFile() throws Exception {
        Path dir = tmp.resolve("avatars");
        new AvatarStorage(dir, "https://api.finlog.ng").verifyWritable();
        assertThat(dir).isDirectory();
        try (var files = Files.list(dir)) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void failsWithClearMessageWhenDirectoryIsNotWritable() throws Exception {
        assumeFalse("root".equals(System.getProperty("user.name")));
        Path dir = Files.createDirectory(tmp.resolve("ro"));
        assertThat(dir.toFile().setWritable(false)).isTrue();
        try {
            assertThatThrownBy(() -> new AvatarStorage(dir, "https://api.finlog.ng").verifyWritable())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("not writable")
                    .hasMessageContaining("AVATAR_DIR");
        } finally {
            dir.toFile().setWritable(true);
        }
    }
}
