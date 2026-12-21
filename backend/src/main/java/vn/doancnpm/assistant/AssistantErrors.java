package vn.doancnpm.assistant;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = AssistantController.class)
public class AssistantErrors {
    @ExceptionHandler(OllamaAssistant.Failure.class)
    ResponseEntity<AssistantController.Error> failed(OllamaAssistant.Failure failure){return AssistantController.error(failure.status,failure.code);}
    @ExceptionHandler({HttpMessageNotReadableException.class,org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class})
    ResponseEntity<AssistantController.Error> invalid() { return AssistantController.error(400, "INVALID_REQUEST"); }
    @ExceptionHandler(Exception.class)
    ResponseEntity<AssistantController.Error> unexpected() { return AssistantController.error(503, "ASSISTANT_UNAVAILABLE"); }
}
