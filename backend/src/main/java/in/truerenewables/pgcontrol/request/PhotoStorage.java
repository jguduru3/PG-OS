package in.truerenewables.pgcontrol.request;

import in.truerenewables.pgcontrol.common.ApiException;
import in.truerenewables.pgcontrol.config.AppProperties;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.util.UUID;

/**
 * Local-disk photo storage (a mounted volume in Docker). File type is decided by
 * magic bytes, never by the client's name or content type; names are random.
 */
@Component
public class PhotoStorage {
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private final Path root;

    public PhotoStorage(AppProperties props) throws IOException {
        this.root = Paths.get(props.storageDir()).toAbsolutePath().normalize().resolve("requests");
        Files.createDirectories(root);
    }

    public String save(MultipartFile file) {
        if (file == null || file.isEmpty()) return null;
        if (file.getSize() > MAX_BYTES) throw ApiException.badRequest("FILE_TOO_LARGE", "Photo must be under 5 MB");
        try {
            byte[] head = new byte[12];
            int n;
            try (InputStream in = file.getInputStream()) { n = in.readNBytes(head, 0, 12); }
            String ext = sniff(head, n);
            if (ext == null) throw ApiException.badRequest("BAD_PHOTO", "Upload a JPG, PNG or WebP photo");
            String name = UUID.randomUUID() + "." + ext;
            Path target = root.resolve(name);
            try (InputStream in = file.getInputStream()) { Files.copy(in, target); }
            return name;
        } catch (IOException e) {
            throw new IllegalStateException("Could not store photo", e);
        }
    }

    public Path resolve(String name) {
        Path p = root.resolve(name).normalize();
        if (!p.startsWith(root) || !Files.exists(p)) throw ApiException.notFound("Photo");
        return p;
    }

    static String sniff(byte[] b, int n) {
        if (n >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) return "jpg";
        if (n >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return "png";
        if (n >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F' && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') return "webp";
        return null;
    }

    public static String contentType(String name) {
        if (name.endsWith(".png")) return "image/png";
        if (name.endsWith(".webp")) return "image/webp";
        return "image/jpeg";
    }
}
