package dev.chetan.airline.order;

import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/** Returns errors as RFC 9457 problem details. */
@RestControllerAdvice
class ProblemDetails extends ResponseEntityExceptionHandler {
}
