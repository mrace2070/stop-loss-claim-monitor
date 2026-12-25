package com.stoploss.monitor.common.error;

import java.util.List;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import com.stoploss.monitor.ingest.UnknownLayoutException;

import lombok.extern.slf4j.Slf4j;

/**
 * Translates application exceptions into RFC 7807 problem JSON. Spring Security
 * handles 401 via the {@code AuthenticationEntryPoint} wired in
 * {@link com.stoploss.monitor.config.SecurityConfig}; {@code ResponseStatusException}
 * is already serialized as problem JSON by Spring 6, so it is not re-handled here.
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler {

    @ExceptionHandler(UnknownLayoutException.class)
    public ResponseEntity<ProblemDetail> onUnknownLayout(UnknownLayoutException e) {
        return problem(HttpStatus.BAD_REQUEST, "Unknown file layout", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> onIllegalArgument(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> onValidation(MethodArgumentNotValidException e) {
        List<String> details = e.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.toList());
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed");
        body.setProperty("errors", details);
        return ResponseEntity.badRequest().body(body);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ProblemDetail> onUploadTooBig(MaxUploadSizeExceededException e) {
        return problem(HttpStatus.PAYLOAD_TOO_LARGE, "File too large", e.getMessage());
    }

    // Preserve the status set by callers (GroupAccess.assertCanRead throws
    // ResponseStatusException(FORBIDDEN); AuthController throws UNAUTHORIZED).
    // Without this, the Exception catch-all below would turn every such throw
    // into a 500.
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ProblemDetail> onResponseStatus(ResponseStatusException e) {
        return problem(HttpStatus.valueOf(e.getStatusCode().value()),
                e.getReason() == null ? "Request refused" : e.getReason(),
                e.getReason());
    }

    // @PreAuthorize on a controller method throws AccessDeniedException when a
    // caller lacks the required role (e.g. a broker trying to hit the
    // analyst-only upload). Return 403, not 500.
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> onAccessDenied(AccessDeniedException e) {
        return problem(HttpStatus.FORBIDDEN, "Forbidden", e.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> onUnexpected(Exception e) {
        log.error("Unhandled exception", e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Internal error", "An unexpected error occurred");
    }

    private static ResponseEntity<ProblemDetail> problem(HttpStatus status, String title, String detail) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(status, detail);
        body.setTitle(title);
        return ResponseEntity.status(status).body(body);
    }
}
