package com.stoploss.monitor.common.error;

import java.util.List;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import com.stoploss.monitor.ingest.UnknownLayoutException;

import lombok.extern.slf4j.Slf4j;

/**
 * Translates exceptions into RFC 7807 problem JSON.
 *
 * <p>Extends Spring's {@link ResponseEntityExceptionHandler}, which maps Spring
 * MVC's own exceptions to their proper status: malformed JSON and missing or
 * mistyped parameters → 400, unknown path → 404, wrong method → 405, oversized
 * upload → 413. Without it the catch-all below turned every one of those
 * client mistakes into a 500 and logged it as a server error.
 *
 * <p>Spring Security handles 401 via the {@code AuthenticationEntryPoint} wired
 * in {@link com.stoploss.monitor.config.SecurityConfig}.
 */
@RestControllerAdvice
@Slf4j
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(UnknownLayoutException.class)
    public ResponseEntity<ProblemDetail> onUnknownLayout(UnknownLayoutException e) {
        return problem(HttpStatus.BAD_REQUEST, "Unknown file layout", e.getMessage());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ProblemDetail> onIllegalArgument(IllegalArgumentException e) {
        return problem(HttpStatus.BAD_REQUEST, "Invalid request", e.getMessage());
    }

    /** Bean Validation failures keep their per-field list under {@code errors}. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<String> details = e.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .toList();
        ProblemDetail body = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Validation failed");
        body.setProperty("errors", details);
        return ResponseEntity.badRequest().body(body);
    }

    // Preserve the status set by callers (GroupAccess.assertCanRead throws
    // ResponseStatusException(FORBIDDEN); AuthController throws UNAUTHORIZED).
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<ProblemDetail> onResponseStatus(ResponseStatusException e) {
        return problem(HttpStatus.valueOf(e.getStatusCode().value()),
                e.getReason() == null ? "Request refused" : e.getReason(),
                e.getReason());
    }

    // @PreAuthorize throws AccessDeniedException when a caller lacks the role
    // (e.g. a broker hitting the analyst-only upload). Return 403, not 500.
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
