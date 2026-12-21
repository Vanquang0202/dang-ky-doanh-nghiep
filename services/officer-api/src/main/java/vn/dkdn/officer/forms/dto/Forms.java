package vn.dkdn.officer.forms.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.UUID;

public final class Forms {
    private Forms() {}
    public record Page<T>(List<T> items, Integer nextCursor) {}

    public record CatalogItem(UUID id, String code, String name) {}
    public record RevisionPage(List<Revision> items, Integer nextCursor, Revision published) {}
    public record Publish(@com.fasterxml.jackson.annotation.JsonProperty(required = true) UUID expectedPublishedId) {}
    public record Create(UUID cloneFromId) {}
    public record Revision(UUID id, int revisionNo, String state, long version) {}
    public record Document(UUID typeId, String label, String mode, JsonNode conditionJson,
                           Integer minFiles, Integer maxFiles, Long maxFileSize,
                           List<String> allowedFormats, String sourceRef) {}
    public record Draft(JsonNode schemaJson, List<Document> documents, String sourceRef) {}
    public record Detail(UUID id, UUID procedureId, int revisionNo, String state, long version,
                         JsonNode schemaJson, List<Document> documents, String sourceRef) {}
}
