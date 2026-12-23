package vn.dkdn.citizen.applications.service;

import java.io.InputStream;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;
import vn.dkdn.citizen.applications.exception.ApplicationException;
import vn.dkdn.citizen.applications.repository.UploadRepository;
import vn.dkdn.citizen.applications.repository.UploadRepository.FileInfo;

@Service
public class FileService {
    public record Metadata(UUID fileId, String state, String originalName, String mediaType,
                           long sizeBytes, String sha256, java.time.Instant createdAt) {}
    public record Opened(Metadata metadata, InputStream stream) {}
    public enum Probe { MATCH, MISSING, CORRUPT, UNAVAILABLE }

    private final UploadRepository repo;
    private final S3Client s3;
    private final String bucket;

    public FileService(UploadRepository repo, S3Client s3, @Value("${app.s3.bucket}") String bucket) {
        this.repo = repo;
        this.s3 = s3;
        this.bucket = bucket;
    }

    public List<Metadata> list(UUID owner, UUID appId) {
        return repo.list(owner, appId).stream().filter(file -> file.purgeAt() == null)
                .map(this::metadata).toList();
    }

    public Metadata detail(UUID owner, UUID appId, UUID fileId) {
        FileInfo file = repo.find(owner, appId, fileId);
        if (file.purgeAt() != null)
            throw new ApplicationException(404, "FILE_NOT_FOUND", "Không tìm thấy file.");
        return metadata(file);
    }

    public void delete(UUID owner, UUID appId, UUID fileId) {
        try {
            repo.logicalDelete(owner, appId, fileId);
        } catch (ApplicationException error) {
            throw error;
        } catch (RuntimeException error) {
            throw new ApplicationException(503, "FILE_DELETE_FAILED", "Chưa xác nhận được việc xóa file.");
        }
    }

    public Opened open(UUID owner, UUID appId, UUID fileId) {
        FileInfo file = repo.find(owner, appId, fileId);
        if (file.purgeAt() != null || file.deletedAt() != null)
            throw new ApplicationException(404, "FILE_NOT_FOUND", "Không tìm thấy file.");
        if (!"READY".equals(file.state()))
            throw new ApplicationException(409, "FILE_NOT_READY", "File chưa sẵn sàng để tải.");
        try {
            var object = s3.getObject(GetObjectRequest.builder().bucket(bucket).key(file.objectKey()).build());
            if (object.response().contentLength() != file.sizeBytes()) {
                object.close();
                throw new ApplicationException(503, "FILE_CORRUPT", "File lưu trữ có kích thước không khớp.");
            }
            return new Opened(metadata(file), object);
        } catch (ApplicationException error) {
            throw error;
        } catch (RuntimeException | java.io.IOException error) {
            throw new ApplicationException(503, "STORAGE_UNAVAILABLE", "Không tải được file từ Object Storage.");
        }
    }

    public Probe probe(FileInfo file) {
        try (InputStream object = s3.getObject(GetObjectRequest.builder()
                .bucket(bucket).key(file.objectKey()).build())) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            long size = 0;
            int count;
            while ((count = object.read(buffer)) != -1) {
                size += count;
                if (size > file.sizeBytes()) return Probe.CORRUPT;
                digest.update(buffer, 0, count);
            }
            return size == file.sizeBytes() && HexFormat.of().formatHex(digest.digest()).equals(file.sha256())
                    ? Probe.MATCH : Probe.CORRUPT;
        } catch (S3Exception error) {
            return error.statusCode() == 404 && error.awsErrorDetails() != null
                    && "NoSuchKey".equals(error.awsErrorDetails().errorCode())
                    ? Probe.MISSING : Probe.UNAVAILABLE;
        } catch (Exception error) {
            return Probe.UNAVAILABLE;
        }
    }

    void purge(FileInfo file) {
        try {
            s3.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(file.objectKey()).build());
        } catch (S3Exception error) {
            if (error.statusCode() != 404) throw error;
        }
    }

    private Metadata metadata(FileInfo file) {
        return new Metadata(file.fileId(), file.state(), file.originalName(), file.mediaType(),
                file.sizeBytes(), file.sha256(), file.createdAt());
    }
}
