package com.finlog.profile;

import com.finlog.config.FinLogProperties;
import java.io.IOException;
import jakarta.annotation.PostConstruct;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Profile photos on disk. Files are named by a random key, so a link can't be guessed from a user id. */
@Component
public class AvatarStorage {

    static final Pattern KEY = Pattern.compile("[0-9a-f]{32}");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Path dir;
    private final String publicUrl;

    @Autowired
    public AvatarStorage(FinLogProperties properties) {
        this(Path.of(properties.storage().avatarDir()), properties.publicUrl());
    }

    AvatarStorage(Path dir, String publicUrl) {
        this.dir = dir.toAbsolutePath().normalize();
        this.publicUrl = publicUrl.replaceAll("/+$", "");
    }

    /** Fails startup if the avatar directory can't be written, instead of failing on the first upload. */
    @PostConstruct
    void verifyWritable() {
        try {
            Files.createDirectories(dir);
            Path probe = Files.createTempFile(dir, "startup-check-", ".tmp");
            Files.delete(probe);
        } catch (IOException e) {
            throw new IllegalStateException("Avatar directory " + dir
                    + " is not writable by the application user; fix its ownership/permissions"
                    + " or set AVATAR_DIR to a writable path", e);
        }
    }

    /** Writes the photo and returns its new key. */
    public String save(byte[] jpeg) {
        String key = HexFormat.of().formatHex(randomBytes());
        try {
            Files.createDirectories(dir);
            Path tmp = Files.createTempFile(dir, "upload-", ".tmp");
            Files.write(tmp, jpeg);
            Files.move(tmp, fileFor(key), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return key;
    }

    public void delete(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            return;
        }
        try {
            Files.deleteIfExists(fileFor(key));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The photo bytes, or empty for an unknown or malformed key. */
    public Optional<byte[]> read(String key) {
        if (key == null || !KEY.matcher(key).matches()) {
            return Optional.empty();
        }
        try {
            Path file = fileFor(key);
            return Files.exists(file) ? Optional.of(Files.readAllBytes(file)) : Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String urlFor(Profile profile) {
        return profile.getAvatarKey() == null ? null : publicUrl + "/avatars/" + profile.getAvatarKey() + ".jpg";
    }

    private Path fileFor(String key) {
        return dir.resolve(key + ".jpg");
    }

    private static byte[] randomBytes() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return bytes;
    }
}
