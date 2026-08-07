package io.switchyard.ledger.api;

import io.switchyard.ledger.service.LedgerException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(LedgerException.UnknownAccount.class)
    public ProblemDetail unknownAccount(LedgerException.UnknownAccount e) {
        return problem(HttpStatus.NOT_FOUND, e);
    }

    @ExceptionHandler(LedgerException.UnknownHold.class)
    public ProblemDetail unknownHold(LedgerException.UnknownHold e) {
        return problem(HttpStatus.NOT_FOUND, e);
    }

    @ExceptionHandler({
            LedgerException.UnbalancedTransaction.class,
            LedgerException.InvalidEntry.class
    })
    public ProblemDetail badRequest(LedgerException e) {
        return problem(HttpStatus.UNPROCESSABLE_ENTITY, e);
    }

    @ExceptionHandler(LedgerException.InsufficientAvailableBalance.class)
    public ProblemDetail insufficient(LedgerException.InsufficientAvailableBalance e) {
        return problem(HttpStatus.CONFLICT, e);
    }

    @ExceptionHandler({
            LedgerException.IdempotencyConflict.class,
            LedgerException.HoldNotActive.class
    })
    public ProblemDetail conflict(LedgerException e) {
        return problem(HttpStatus.CONFLICT, e);
    }

    private ProblemDetail problem(HttpStatus status, Exception e) {
        ProblemDetail detail = ProblemDetail.forStatus(status);
        detail.setDetail(e.getMessage());
        return detail;
    }
}
