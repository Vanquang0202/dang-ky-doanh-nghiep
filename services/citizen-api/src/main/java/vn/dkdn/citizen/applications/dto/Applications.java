package vn.dkdn.citizen.applications.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class Applications {
    private Applications() {}

    public record Summary(UUID id, String code, String procedureCode, String procedureName,
                          UUID schemaId, int revisionNo, String enterpriseName, String status,
                          long version, Integer latestRound, List<String> allowedActions,
                          Instant createdAt, Instant updatedAt) {}

    public record Detail(UUID id, String code, String procedureCode, String procedureName,
                         UUID schemaId, int revisionNo, String enterpriseName, String status,
                         long version, Integer latestRound, List<String> allowedActions,
                         Instant createdAt, Instant updatedAt, String sourceRef,
                         JsonNode schemaJson, JsonNode data, List<?> files) {}

    public record Page(List<Summary> items, String nextCursor) {}
}
