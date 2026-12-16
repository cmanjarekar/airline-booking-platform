package dev.chetan.airline.shopping;

import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Returns Spring's own errors (bad parameters, unknown paths) as RFC 9457 problem details. */
@RestControllerAdvice
class ProblemDetails extends ResponseEntityExceptionHandler {
}
