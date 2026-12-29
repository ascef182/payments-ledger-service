package com.cazatech.payments.ai;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Problem details for the explanation endpoint only. */
@RestControllerAdvice(assignableTypes = ExplanationController.class)
class AiExceptionHandler {

    @ExceptionHandler(AiDisabledException.class)
    ProblemDetail disabled(AiDisabledException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
    }

    @ExceptionHandler(AiQuotaExceededException.class)
    ProblemDetail quota(AiQuotaExceededException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, e.getMessage());
    }

    @ExceptionHandler(AiOutputException.class)
    ProblemDetail badModelOutput(AiOutputException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, e.getMessage());
    }
}
