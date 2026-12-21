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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FormServiceTest {
    private final FormRepository repo = mock(FormRepository.class);
    private final DraftValidator validator = new DraftValidator();
    private final FormService service = new FormService(repo, validator);
    private final ObjectMapper json = new ObjectMapper();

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
