package vn.dkdn.citizen.applications.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import vn.dkdn.citizen.applications.repository.UploadRepository;
import vn.dkdn.citizen.applications.repository.UploadRepository.Claim;
import vn.dkdn.citizen.applications.service.FileService.Probe;

@Component
public class FileReconciliationJob {
    private static final Logger log = LoggerFactory.getLogger(FileReconciliationJob.class);
    private final UploadRepository repo;
    private final FileService files;

    public FileReconciliationJob(UploadRepository repo, FileService files) {
        this.repo = repo;
        this.files = files;
    }

    @Scheduled(initialDelayString = "${FILES_RECONCILE_INITIAL_DELAY_MS:60000}",
               fixedDelayString = "${FILES_RECONCILE_DELAY_MS:60000}")
    public void reconcile() {
        for (int i = 0; i < 10; i++) {
            var pending = repo.claimPending(1);
            if (pending.isEmpty()) break;
            Claim claim = pending.get(0);
            try {
                if (!repo.claimActive(claim, "PENDING")) {
                    log.warn("Lease đối soát không còn hiệu lực: {}", claim.file().fileId());
                    continue;
                }
                Probe result = files.probe(claim.file());
                boolean updated;
                if (result == Probe.MATCH) {
                    updated = repo.finishClaim(claim, "READY", null);
                } else if (result == Probe.UNAVAILABLE && claim.attempts() >= 5) {
                    updated = repo.finishClaim(claim, "PENDING", null);
                    if (updated) log.warn("Tạm dừng đối soát file sau 5 lần lỗi S3: {}", claim.file().fileId());
                } else if (result != Probe.UNAVAILABLE && claim.attempts() >= 4) {
                    updated = repo.finishClaim(claim, "FAILED", null);
                    if (updated) log.warn("File thiếu hoặc sai nội dung sau đối soát: {}", claim.file().fileId());
                } else {
                    int delay = switch (claim.attempts()) {
                        case 2 -> 60;
                        case 3 -> 300;
                        default -> 900;
                    };
                    updated = repo.finishClaim(claim, "PENDING", delay);
                }
                if (!updated) log.warn("Không cập nhật được kết quả đối soát do lease/version thay đổi: {}", claim.file().fileId());
            } catch (RuntimeException error) {
                log.error("Đối soát file thất bại: {}", claim.file().fileId(), error);
                // Lease hết hạn thì worker khác có thể nhận lại theo version mới.
            }
        }
        for (int i = 0; i < 10; i++) {
            var purges = repo.claimPurge(1);
            if (purges.isEmpty()) break;
            Claim claim = purges.get(0);
            try {
                if (!repo.claimActive(claim, "FAILED")) {
                    log.warn("Lease dọn upload lỗi không còn hiệu lực: {}", claim.file().fileId());
                    continue;
                }
                files.purge(claim.file());
                if (!repo.completePurge(claim.file().fileId(), claim.claimVersion()))
                    log.warn("Không ghi được kết quả dọn upload lỗi do lease/version thay đổi: {}", claim.file().fileId());
            } catch (RuntimeException error) {
                int delay = claim.attempts() >= 5 ? -1 :
                        claim.attempts() == 2 ? 60 : claim.attempts() == 3 ? 300 : 900;
                try {
                    if (!repo.retryPurge(claim, delay < 0 ? null : delay))
                        log.warn("Không đặt được lịch retry do lease/version thay đổi: {}", claim.file().fileId());
                } catch (RuntimeException retryError) {
                    log.error("Không lưu được lịch retry dọn upload lỗi: {}", claim.file().fileId(), retryError);
                }
                log.warn("Chưa dọn được object của file: {}", claim.file().fileId(), error);
            }
        }
    }
}
