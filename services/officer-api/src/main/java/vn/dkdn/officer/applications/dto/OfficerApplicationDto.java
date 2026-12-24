package vn.dkdn.officer.applications.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class OfficerApplicationDto {
    private OfficerApplicationDto() {}

    public record Summary(UUID id, String code, String procedureCode, String procedureName,
                          String enterpriseName, String status, long version, int latestRound,
                          Instant updatedAt) {}

    public record Page(List<Summary> items, String nextCursor) {}

    public record ActionResult(String status, long version) {}

    public record Submission(UUID id, int round, UUID submittedBy, Instant submittedAt,
                             JsonNode data) {}

    public record Attachment(UUID documentId, String documentLabel, UUID fileId,
                             String originalName, String mediaType, long sizeBytes, String sha256) {}

    public record Detail(Summary application, UUID schemaId, int revisionNo, String sourceRef,
                         JsonNode schemaJson, JsonNode documents, Submission submission,
                         List<Attachment> files) {}
}
