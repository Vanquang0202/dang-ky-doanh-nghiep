package vn.dkdn.citizen.applications.service;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.Locale;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.apache.pdfbox.Loader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import vn.dkdn.citizen.applications.exception.ApplicationException;
import vn.dkdn.citizen.applications.repository.UploadRepository;
import vn.dkdn.citizen.applications.repository.UploadRepository.Reservation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
public class UploadService {
    public record Uploaded(UUID fileId, String state, String originalName,
            String mediaType, long sizeBytes, String sha256) {
    }

    private record Prepared(long size, String sha256, String mediaType) {
    }

    private final UploadRepository repo;
    private final S3Client s3;
    private final String bucket;
    private final long maxBytes;

    public UploadService(UploadRepository repo, S3Client s3,
            @Value("${app.s3.bucket}") String bucket,
            @Value("${app.upload.max-bytes}") long maxBytes) {
        this.repo = repo;
        this.s3 = s3;
        this.bucket = bucket;
        this.maxBytes = maxBytes;
    }

    private static final Logger log = LoggerFactory.getLogger(UploadService.class);

    public Uploaded upload(UUID owner, UUID appId, UUID documentId, MultipartFile file) {
        var rule = repo.rule(owner, appId, documentId);
        if (file == null || file.isEmpty())
            throw new ApplicationException(400, "EMPTY_FILE", "File không được để trống.");
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank() || name.length() > 200 ||
                name.chars().anyMatch(c -> c < 32 || c == 127 || c == '/' || c == '\\'))
            throw new ApplicationException(400, "INVALID_FILE_NAME", "Tên file không hợp lệ.");
        name = name.strip();
        if (file.getSize() > maxBytes || file.getSize() > rule.maxSize())
            throw new ApplicationException(413, "FILE_TOO_LARGE", "File vượt dung lượng cho phép.");

        Path temp = null;
        try {
            temp = Files.createTempFile("dkdn-upload-", ".bin");
            Prepared prepared = prepare(file, temp, Math.min(maxBytes, rule.maxSize()));
            if (!rule.formats().contains(prepared.mediaType()) || !extensionMatches(name, prepared.mediaType()))
                throw new ApplicationException(415, "FORMAT_NOT_ALLOWED",
                        "Định dạng thực tế hoặc đuôi file không được phép.");
            Reservation reserved = repo.reserve(owner, appId, documentId, name,
                    prepared.mediaType(), prepared.size(), prepared.sha256());
            try {
                s3.putObject(PutObjectRequest.builder().bucket(bucket).key(reserved.objectKey())
                        .contentType(prepared.mediaType()).build(), RequestBody.fromFile(temp));
                verifyObject(reserved.objectKey(), prepared);
            } catch (Exception error) {
                log.error("S3 upload or verification failed. fileId={}",
                        reserved.fileId(), error);
                // PUT có thể đã đến S3 trước khi timeout; giữ PENDING để task 5.4 kiểm tra key.
                throw new ApplicationException(503, "STORAGE_UNAVAILABLE",
                        "Không thể upload file lên Object Storage. Kiểm tra lại trước khi thử lại.");
            }
            try {
                repo.ready(appId, reserved.fileId());
            } catch (RuntimeException error) {
                try {
                    if ("READY".equals(repo.state(appId, reserved.fileId())))
                        return new Uploaded(reserved.fileId(), "READY", name,
                                prepared.mediaType(), prepared.size(), prepared.sha256());
                    compensate(appId, reserved);
                } catch (RuntimeException ignored) {
                    // Không rõ DB đã commit hay chưa: giữ PENDING để task 5.4 đối soát.
                }
                throw new ApplicationException(503, "FILE_CONFIRM_FAILED",
                        "Chưa xác nhận được trạng thái file. Kiểm tra lại trước khi thử lại.");
            }
            return new Uploaded(reserved.fileId(), "READY", name,
                    prepared.mediaType(), prepared.size(), prepared.sha256());
        } catch (ApplicationException error) {
            throw error;
        } catch (Exception error) {
            throw new ApplicationException(503, "UPLOAD_FAILED", "Không xử lý được file upload.");
        } finally {
            if (temp != null)
                try {
                    Files.deleteIfExists(temp);
                } catch (Exception ignored) {
                    /* temp còn lại cần dọn bởi môi trường chạy */ }
        }
    }

    private Prepared prepare(MultipartFile file, Path temp, long limit) throws Exception {
        MessageDigest digest = sha256();
        long size = 0;
        try (InputStream in = file.getInputStream(); var out = Files.newOutputStream(temp)) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = in.read(buffer)) != -1) {
                size += count;
                if (size > limit)
                    throw new ApplicationException(413, "FILE_TOO_LARGE", "File vượt dung lượng cho phép.");
                digest.update(buffer, 0, count);
                out.write(buffer, 0, count);
            }
        }
        if (size == 0)
            throw new ApplicationException(400, "EMPTY_FILE", "File không được để trống.");
        return new Prepared(size, HexFormat.of().formatHex(digest.digest()), detect(temp));
    }

    private String detect(Path path) throws Exception {
        byte[] header = new byte[8];
        try (InputStream in = Files.newInputStream(path)) {
            in.readNBytes(header, 0, header.length);
        }
        if (header[0] == '%' && header[1] == 'P' && header[2] == 'D' &&
                header[3] == 'F' && header[4] == '-' && validPdf(path))
            return "application/pdf";
        boolean jpeg = (header[0] & 255) == 255 && (header[1] & 255) == 216 && (header[2] & 255) == 255;
        boolean png = (header[0] & 255) == 137 && header[1] == 'P' && header[2] == 'N' && header[3] == 'G'
                && (header[4] & 255) == 13 && (header[5] & 255) == 10 && (header[6] & 255) == 26
                && (header[7] & 255) == 10;
        if ((jpeg || png) && validImage(path))
            return jpeg ? "image/jpeg" : "image/png";
        throw new ApplicationException(415, "INVALID_FORMAT", "Nội dung file không phải PDF, JPG hoặc PNG hợp lệ.");
    }

    private boolean validPdf(Path path) {
        try (var pdf = Loader.loadPDF(path.toFile())) {
            return pdf.getNumberOfPages() > 0;
        } catch (Exception error) {
            return false;
        }
    }

    private boolean validImage(Path path) {
        try (ImageInputStream input = ImageIO.createImageInputStream(path.toFile())) {
            if (input == null)
                return false;
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext())
                return false;
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                return pixels > 0 && pixels <= 16_000_000 && reader.read(0) != null;
            } finally {
                reader.dispose();
            }
        } catch (Exception error) {
            return false;
        }
    }

    private boolean extensionMatches(String name, String mime) {
        String lower = name.toLowerCase(Locale.ROOT);
        return switch (mime) {
            case "application/pdf" -> lower.endsWith(".pdf");
            case "image/jpeg" -> lower.endsWith(".jpg") || lower.endsWith(".jpeg");
            case "image/png" -> lower.endsWith(".png");
            default -> false;
        };
    }

    private void compensate(UUID appId, Reservation reserved) {
        if (!repo.prepareCompensation(appId, reserved.fileId())) return;
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(reserved.objectKey()).build());
        } catch (RuntimeException error) {
            return; // FAILED có purge_at để job thử xóa lại.
        }
        if (!repo.completePurge(reserved.fileId(), 1))
            log.warn("Đã dọn object nhưng chưa xác nhận metadata do lease/version thay đổi: {}", reserved.fileId());
    }

    private void verifyObject(String key, Prepared prepared) throws Exception {
        MessageDigest digest = sha256();
        long size = 0;
        try (InputStream object = s3.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build())) {
            byte[] buffer = new byte[8192];
            int count;
            while ((count = object.read(buffer)) != -1) {
                size += count;
                if (size > prepared.size())
                    throw new IllegalStateException("S3 object có kích thước sai.");
                digest.update(buffer, 0, count);
            }
        }
        if (size != prepared.size() || !HexFormat.of().formatHex(digest.digest()).equals(prepared.sha256()))
            throw new IllegalStateException("S3 object có checksum sai.");
    }

    private MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }
}
