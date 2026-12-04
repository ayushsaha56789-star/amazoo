package app.shop.platform;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.util.DisconnectedClientHelper;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Turns every failure into one shape with a sentence a person can read. No error codes, no inner details. */
@RestControllerAdvice
class Problems extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(Problems.class);

    static final String UNKEEPABLE = "Please leave out the unusual characters.";

    /** What PostgreSQL says of a text it cannot keep: "character not in repertoire", "untranslatable character". */
    private static final Set<String> NOT_TEXT = Set.of("22021", "22P05");

    @ExceptionHandler
    ProblemDetail notFound(NotFound e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, message(e));
    }

    @ExceptionHandler
    ProblemDetail refused(Refused e) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, message(e));
        problem.setProperty("fields", Map.of(e.field(), message(e)));
        return problem;
    }

    /** Not for us: the security filters answer these. */
    @ExceptionHandler({AccessDeniedException.class, AuthenticationException.class})
    void forTheSecurityFilters(RuntimeException e) {
        throw e;
    }

    /**
     * A text the database cannot keep, such as one with a nul character in it. Nobody types one, and the texts sent as
     * JSON lose them first ({@link PlainText}), so whoever sent it made it up: refused in a sentence, and no failure
     * of ours. Not written in the log either, as the database's words quote what was sent.
     */
    @ExceptionHandler
    @Nullable ProblemDetail database(DataAccessException e) {
        if (unkeepable(e)) {
            log.debug("Refused a text the database cannot keep");
            return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, UNKEEPABLE);
        }
        return anythingElse(e);
    }

    @ExceptionHandler
    @Nullable ProblemDetail anythingElse(Exception e) {
        // a browser that went away before its answer came: nobody is left to answer, and nothing went wrong here
        if (DisconnectedClientHelper.isClientDisconnectedException(e)) {
            log.debug("The browser went away before its answer came: {}", e.getClass().getName());
            return null;
        }
        log.error("Unexpected failure", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Something went wrong on our side. Please try again in a moment.");
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var fields = new LinkedHashMap<String, String>();
        e.getBindingResult().getFieldErrors().forEach(x -> {
            var text = x.getDefaultMessage();
            fields.putIfAbsent(x.getField(), text == null ? "Please check this." : text);
        });
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, "Please check the marked fields.");
        problem.setProperty("fields", fields);
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(problem);
    }

    @Override
    protected @Nullable ResponseEntity<Object> handleMaxUploadSizeExceededException(MaxUploadSizeExceededException e,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONTENT_TOO_LARGE, "This file is too large.");
        return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(problem);
    }

    /** Whether the database refused a text it cannot keep, as any of the causes or any statement of a batch says. */
    private static boolean unkeepable(Throwable e) {
        var causes = 0;
        for (Throwable cause = e; cause != null && causes < 10; cause = cause.getCause(), causes++) {
            var statements = 0;
            for (var sql = cause instanceof SQLException x ? x : null; sql != null && statements < 10;
                    sql = sql.getNextException(), statements++) {
                var state = sql.getSQLState();
                if (state != null && NOT_TEXT.contains(state)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String message(RuntimeException e) {
        return e.getMessage() == null ? "" : e.getMessage();
    }
}
