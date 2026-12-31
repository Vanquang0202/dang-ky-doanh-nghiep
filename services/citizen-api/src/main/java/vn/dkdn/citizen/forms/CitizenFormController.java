package vn.dkdn.citizen.forms;

import com.fasterxml.jackson.databind.JsonNode;
import vn.dkdn.domain.forms.DynamicRules;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/procedures")
@PreAuthorize("hasRole('CITIZEN')")
class CitizenFormController {
    private final PublishedForms forms;
    CitizenFormController(PublishedForms forms){this.forms=forms;}
    @GetMapping public Object list(){return Map.of("items",forms.list());}
    @GetMapping("/{code}") public ResponseEntity<?> detail(@PathVariable String code){
        var form=forms.find(code);
        return form.isPresent()?ResponseEntity.ok(form.get()):error(404,"PROCEDURE_NOT_FOUND");
    }
    @PostMapping("/{code}/validate") public ResponseEntity<?> validate(@PathVariable String code,@RequestBody JsonNode body){
        if(!body.isObject() || body.size()!=2 || !body.has("data") || !body.path("schemaId").isTextual()) return error(400,"INVALID_REQUEST");
        UUID id;
        try {id=UUID.fromString(body.get("schemaId").textValue());}
        catch(IllegalArgumentException ex){return error(400,"INVALID_SCHEMA_ID");}
        var form=forms.find(code).orElse(null);
        if(form==null)return error(404,"PROCEDURE_NOT_FOUND");
        if(!id.equals(form.schemaId()))return error(409,"PUBLISHED_CHANGED");
        var data=body.get("data");
        var issues=InputValidator.validate(form.schemaJson(),data);
        if(!issues.isEmpty())return ResponseEntity.unprocessableEntity().body(Map.of("code","VALIDATION_FAILED","errors",issues));
        List<String> required=new ArrayList<>();
        for(var doc:form.documents()){
            String mode=doc.path("mode").asText();
            if (mode.equals("CONDITIONAL") && form.schemaJson().path("ruleVersion").asInt(0) == 1) {
                var issue = DynamicRules.missingConditionIssue(doc.path("conditionJson"), data);
                if (issue != null) return ResponseEntity.unprocessableEntity().body(
                        Map.of("code", "VALIDATION_FAILED", "errors", List.of(issue)));
            }
            if(mode.equals("REQUIRED") || (mode.equals("CONDITIONAL") && InputValidator.matches(doc.path("conditionJson"),data)))
                required.add(doc.path("id").asText());
        }
        return ResponseEntity.ok(Map.of("valid",true,"requiredDocumentIds",required));
    }
    private ResponseEntity<?> error(int status,String code){return ResponseEntity.status(status).body(Map.of("code",code));}
}
