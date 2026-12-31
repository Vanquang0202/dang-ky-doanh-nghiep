package vn.dkdn.officer.forms;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import vn.dkdn.officer.forms.dto.Forms.*;
import vn.dkdn.officer.forms.exception.FormException;
import vn.dkdn.officer.forms.repository.FormRepository;
import vn.dkdn.officer.forms.service.FormService;
import vn.dkdn.officer.forms.validation.DraftValidator;

import java.util.List;
import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import org.mockito.ArgumentCaptor;

class FormServiceTest {
    private final FormRepository repo = mock(FormRepository.class);
    private final DraftValidator validator = new DraftValidator();
    private final FormService service = new FormService(repo, validator);
    private final ObjectMapper json = new ObjectMapper();

    @Test void validatesDynamicRulesFromSharedFixture() throws Exception {
        var fixture = json.readTree(Files.readString(Path.of("..", "..", "tests", "fixtures", "dynamic-rules.json")));
        assertDoesNotThrow(() -> validator.validate(new Draft(fixture.path("schema"), List.of(), "TEST"), List.of()));
        var invalid = fixture.path("schema").deepCopy();
        ((com.fasterxml.jackson.databind.node.ObjectNode) invalid.path("validationRules").get(0)).put("field", "unknown");
        assertThrows(FormException.class, () -> validator.validate(new Draft(invalid, List.of(), "TEST"), List.of()));
    }

    @Test void cloneKeepsDynamicRules() throws Exception {
        var fixture = json.readTree(Files.readString(Path.of("..", "..", "tests", "fixtures", "dynamic-rules.json")));
        UUID procedure = UUID.randomUUID(), original = UUID.randomUUID(), copy = UUID.randomUUID(), user = UUID.randomUUID();
        var source = new Detail(original, procedure, 1, "PUBLISHED", 2, fixture.path("schema"), List.of(), "TEST");
        when(repo.procedure("P01", true)).thenReturn(procedure);
        when(repo.find(original, true)).thenReturn(source);
        when(repo.insert(eq(procedure), eq(user), any(Draft.class))).thenReturn(copy);
        when(repo.find(copy, false)).thenReturn(new Detail(copy, procedure, 2, "DRAFT", 0,
                fixture.path("schema"), List.of(), "TEST"));
        service.create("P01", user, "{\"cloneFromId\":\"" + original + "\"}");
        var captured = ArgumentCaptor.forClass(Draft.class);
        verify(repo).insert(eq(procedure), eq(user), captured.capture());
        assertEquals(fixture.path("schema").path("validationRules"),
                captured.getValue().schemaJson().path("validationRules"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "RETIRED"})
    void immutableVersions(String state) {
        UUID id = UUID.randomUUID();
        when(repo.find(id, true)).thenReturn(new Detail(id, UUID.randomUUID(), 1, state, 5,
                json.createObjectNode(), List.of(), "TEST"));
        assertEquals(409, assertThrows(FormException.class, () -> service.save(id, "\"5\"", "{}")).status());
        verify(repo, never()).update(any(), anyLong(), any());
    }

    @Test
    void rejectsDuplicateJsonProperties() {
        assertEquals(400, assertThrows(FormException.class, () ->
                service.save(UUID.randomUUID(), "\"0\"", "{\"documents\":[],\"documents\":[]}")).status());
    }

    @Test
    void allowsOnlyOneGridLevel() throws Exception {
        var field = json.readTree("""
                {"type":"datagrid","label":"Rows","key":"rows","components":[]}
                """);
        var schema = json.createObjectNode();
        schema.putArray("components").add(field);
        var draft = new Draft(schema, List.of(), "TEST");
        assertDoesNotThrow(() -> validator.validate(draft, List.of()));
        ((com.fasterxml.jackson.databind.node.ArrayNode) field.get("components")).add(
                json.readTree("{\"type\":\"datagrid\",\"key\":\"inner\",\"components\":[],\"label\":\"Inner\"}"));
        assertThrows(FormException.class, () -> validator.validate(draft, List.of()));
    }
}
