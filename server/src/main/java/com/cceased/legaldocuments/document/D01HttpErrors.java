package com.cceased.legaldocuments.document;

import com.cceased.legaldocuments.auth.JdbcSessionService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice(assignableTypes = {D01BusinessController.class, D01ModelController.class})
final class D01HttpErrors {
    @ExceptionHandler(JdbcSessionService.Rejected.class)
    ResponseEntity<?> unauthenticated() {
        return D01Http.error(401, "UNAUTHENTICATED", "Authentication required");
    }

    @ExceptionHandler(JdbcSessionService.Unavailable.class)
    ResponseEntity<?> unavailable() {
        return D01Http.error(503, "SERVICE_UNAVAILABLE", "Service unavailable");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<?> invalid() {
        return command(D01Http.invalid());
    }

    @ExceptionHandler(DocumentCommandException.class)
    ResponseEntity<?> command(DocumentCommandException failure) {
        int status = switch (failure.code()) {
            case INVALID_REQUEST, IDEMPOTENCY_KEY_REQUIRED -> 400;
            case UNAUTHENTICATED -> 401;
            case ACTION_FORBIDDEN -> 403;
            case NOT_FOUND -> 404;
            case REVISION_CONFLICT, ILLEGAL_STATE, ACTIVE_TASK_EXISTS, IDEMPOTENCY_KEY_REUSED -> 409;
            case VALIDATION_FAILED, TEMPLATE_NOT_APPLICABLE, REJECTION_REASON_REQUIRED, REVIEWER_INELIGIBLE -> 422;
            case SERVICE_UNAVAILABLE -> 503;
            case INTERNAL_ERROR -> 500;
        };
        return D01Http.error(status, failure.code().name(), failure.getMessage());
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<?> unexpected() {
        return D01Http.error(500, "INTERNAL_ERROR", "Request failed");
    }
}
