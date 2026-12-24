package vn.dkdn.citizen.applications.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class ApplicationDto {
    private ApplicationDto() {}

    public record AttachedFile(UUID documentId, UUID fileId, String originalName,
                               String mediaType, long sizeBytes, String sha256) {}

    public record Summary(UUID id, String code, String procedureCode, String procedureName,
                          UUID schemaId, int revisionNo, String enterpriseName, String status,
                          long version, Integer latestRound, List<String> allowedActions,
                          Instant createdAt, Instant updatedAt) {}

    public record Detail(UUID id, String code, String procedureCode, String procedureName,
                         UUID schemaId, int revisionNo, String enterpriseName, String status,
                         long version, Integer latestRound, List<String> allowedActions,
                         Instant createdAt, Instant updatedAt, String sourceRef,
                         JsonNode schemaJson, JsonNode data, List<AttachedFile> files,
                         JsonNode documents) {
        public Detail withFiles(List<AttachedFile> attached) {
            return new Detail(id, code, procedureCode, procedureName, schemaId, revisionNo,
                    enterpriseName, status, version, latestRound, allowedActions, createdAt,
                    updatedAt, sourceRef, schemaJson, data, attached, documents);
        }

        public Detail withDocuments(JsonNode rules) {
            return new Detail(id, code, procedureCode, procedureName, schemaId, revisionNo,
                    enterpriseName, status, version, latestRound, allowedActions, createdAt,
                    updatedAt, sourceRef, schemaJson, data, files, rules);
        }
    }

    public record Page(List<Summary> items, String nextCursor) {}
    public record SubmitResult(String status, long version, int round, UUID submissionId) {}
}
