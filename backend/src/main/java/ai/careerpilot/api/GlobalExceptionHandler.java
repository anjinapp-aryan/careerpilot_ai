package ai.careerpilot.api;

import ai.careerpilot.ai.AiGatewayException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** Messages that look like infrastructure/parser internals are never echoed to clients. */
    private static boolean looksInternal(String m) {
        if (m == null) return true;
        String l = m.toLowerCase(java.util.Locale.ROOT);
        return m.isBlank() || m.length() > 300 || l.contains("sql") || l.contains("constraint")
                || l.contains("java.") || l.contains("org.") || l.contains("exception")
                || l.contains("jdbc") || l.contains("hibernate") || l.contains("at ai.careerpilot");
    }

    private String safe(String m, String fallback, Exception e) {
        if (looksInternal(m)) {
            log.warn("Suppressed internal-looking error message from {}: {}", e.getClass().getSimpleName(), m);
            return fallback;
        }
        return m;
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            ServletRequestBindingException.class, MissingServletRequestPartException.class})
    public ResponseEntity<Map<String, Object>> malformedRequest(Exception e) {
        log.debug("Malformed request: {}", e.toString());
        return body(HttpStatus.BAD_REQUEST, "Malformed or invalid request");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> methodNotAllowed(HttpRequestMethodNotSupportedException e) {
        return body(HttpStatus.METHOD_NOT_ALLOWED, "Method not allowed");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<Map<String, Object>> unsupportedMediaType(HttpMediaTypeNotSupportedException e) {
        return body(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type");
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<Map<String, Object>> noResource(NoResourceFoundException e) {
        return body(HttpStatus.NOT_FOUND, "Resource not found");
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> rse(ResponseStatusException e) {
        return body(HttpStatus.valueOf(e.getStatusCode().value()), e.getReason());
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<Map<String, Object>> notFound(NoSuchElementException e) {
        return body(HttpStatus.NOT_FOUND, "Resource not found");
    }

    @ExceptionHandler(SecurityException.class)
    public ResponseEntity<Map<String, Object>> forbidden(SecurityException e) {
        return body(HttpStatus.FORBIDDEN, safe(e.getMessage(), "Forbidden", e));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, Object>> conflict(IllegalStateException e) {
        return body(HttpStatus.CONFLICT, safe(e.getMessage(), "Request conflicts with the current state", e));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> badRequest(IllegalArgumentException e) {
        return body(HttpStatus.BAD_REQUEST, safe(e.getMessage(), "Invalid request", e));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> invalid(MethodArgumentNotValidException e) {
        String msg = e.getBindingResult().getFieldErrors().stream()
                .map(f -> f.getField() + ": " + f.getDefaultMessage())
                .findFirst().orElse("validation failed");
        return body(HttpStatus.BAD_REQUEST, msg);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<Map<String, Object>> cv(ConstraintViolationException e) {
        return body(HttpStatus.BAD_REQUEST, "Validation failed");
    }

    /**
     * Total AI outage — every configured provider failed. Returns a structured
     * 503 the UI can render gracefully (never a stack trace), listing which
     * providers were attempted. Only reached when no provider could serve the
     * request; a single provider success never lands here.
     */
    @ExceptionHandler(AiGatewayException.class)
    public ResponseEntity<Map<String, Object>> aiUnavailable(AiGatewayException e) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("timestamp", Instant.now().toString());
        b.put("status", "AI_PROVIDER_UNAVAILABLE");
        b.put("message", "All configured AI providers are currently unavailable.");
        b.put("providerAttempts", e.getProviderAttempts());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(b);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, Object>> generic(Exception e) {
        // Never echo the raw message (SQL fragments, hostnames, type names). Detail goes to the log only.
        log.error("Unhandled exception", e);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");
    }

    private ResponseEntity<Map<String, Object>> body(HttpStatus status, String message) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("timestamp", Instant.now().toString());
        b.put("status", status.value());
        b.put("error", status.getReasonPhrase());
        b.put("message", message == null ? "" : message);
        return ResponseEntity.status(status).body(b);
    }
}
