package com.finlog.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.finlog.user.User;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

class AvatarServiceTest {

    @TempDir
    Path dir;

    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private AvatarStorage storage;
    private AvatarService service;
    private final User user = new User();
    private final Profile profile = new Profile();

    private static byte[] jpeg(int size) {
        byte[] bytes = new byte[size];
        bytes[0] = (byte) 0xFF;
        bytes[1] = (byte) 0xD8;
        bytes[2] = (byte) 0xFF;
        return bytes;
    }

    @BeforeEach
    void setUp() {
        storage = new AvatarStorage(dir, "https://api.finlog.ng/api/");
        service = new AvatarService(profiles, storage);
        user.setId(UUID.randomUUID());
        when(profiles.findByUserId(user.getId())).thenReturn(Optional.of(profile));
    }

    @Test
    void uploadStoresTheFileAndReturnsItsUrl() throws Exception {
        var result = service.upload(user, jpeg(1000));

        String url = (String) result.get("avatarUrl");
        assertThat(url).startsWith("https://api.finlog.ng/api/avatars/").endsWith(".jpg");
        assertThat(profile.getAvatarKey()).isNotNull();
        assertThat(Files.list(dir).toList()).hasSize(1);
        assertThat(storage.read(profile.getAvatarKey())).isPresent();
    }

    @Test
    void replacingThePhotoDeletesTheOldFile() throws Exception {
        service.upload(user, jpeg(100));
        String first = profile.getAvatarKey();
        service.upload(user, jpeg(100));

        assertThat(profile.getAvatarKey()).isNotEqualTo(first);
        assertThat(storage.read(first)).isEmpty();
        assertThat(Files.list(dir).toList()).hasSize(1);
    }

    @Test
    void notAJpegIsRejected() {
        assertThatThrownBy(() -> service.upload(user, new byte[] {1, 2, 3, 4, 5}))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(400));
    }

    @Test
    void overTwoMegabytesIsRejected() {
        assertThatThrownBy(() -> service.upload(user, jpeg(AvatarService.MAX_BYTES + 1)))
                .isInstanceOfSatisfying(ResponseStatusException.class, e -> assertThat(e.getStatusCode().value()).isEqualTo(413));
    }

    @Test
    void removeDeletesTheFileAndClearsTheKey() throws Exception {
        service.upload(user, jpeg(100));
        service.remove(user);

        assertThat(profile.getAvatarKey()).isNull();
        assertThat(Files.list(dir).toList()).isEmpty();
        assertThat(storage.urlFor(profile)).isNull();
    }

    @Test
    void keysThatLookLikePathsReadNothing() {
        assertThat(storage.read("../../etc/passwd")).isEmpty();
    }
}
