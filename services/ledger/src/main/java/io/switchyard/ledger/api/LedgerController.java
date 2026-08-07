package io.switchyard.ledger.api;

import io.switchyard.ledger.domain.Account;
import io.switchyard.ledger.domain.AccountType;
import io.switchyard.ledger.domain.Balance;
import io.switchyard.ledger.domain.Direction;
import io.switchyard.ledger.domain.Hold;
import io.switchyard.ledger.domain.LedgerTransaction;
import io.switchyard.ledger.repository.AccountRepository;
import io.switchyard.ledger.service.InvariantVerifier;
import io.switchyard.ledger.service.LedgerService;
import io.switchyard.ledger.service.command.NewEntry;
import io.switchyard.ledger.service.command.PlaceHoldCommand;
import io.switchyard.ledger.service.command.PostTransactionCommand;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class LedgerController {

    private final LedgerService ledger;
    private final AccountRepository accounts;
    private final InvariantVerifier verifier;

    public LedgerController(LedgerService ledger, AccountRepository accounts,
                            InvariantVerifier verifier) {
        this.ledger = ledger;
        this.accounts = accounts;
        this.verifier = verifier;
    }

    // ---- accounts ----------------------------------------------------

    @PostMapping("/accounts")
    @ResponseStatus(HttpStatus.CREATED)
    public Account createAccount(@Valid @RequestBody CreateAccountRequest request) {
        return accounts.create(request.code(), request.name(), request.type(),
                request.currency(), Boolean.TRUE.equals(request.allowNegativeAvailable()));
    }

    @GetMapping("/accounts")
    public List<Account> listAccounts() {
        return accounts.findAll();
    }

    @GetMapping("/accounts/{code}/balance")
    public BalanceResponse balance(@PathVariable String code) {
        Balance balance = ledger.balanceOf(code);
        return new BalanceResponse(code, balance.postedMinor(), balance.heldMinor(),
                balance.availableMinor());
    }

    // ---- transactions ------------------------------------------------

    @PostMapping("/transactions")
    @ResponseStatus(HttpStatus.CREATED)
    public LedgerTransaction post(@Valid @RequestBody PostTransactionRequest request) {
        return ledger.postTransaction(request.toCommand());
    }

    @GetMapping("/transactions/{id}")
    public LedgerTransaction get(@PathVariable UUID id) {
        return ledger.getTransaction(id);
    }

    // ---- holds -------------------------------------------------------

    @PostMapping("/holds")
    @ResponseStatus(HttpStatus.CREATED)
    public Hold placeHold(@Valid @RequestBody PlaceHoldRequest request) {
        return ledger.placeHold(new PlaceHoldCommand(request.idempotencyKey(),
                request.accountCode(), request.amountMinor(), request.expiresAt()));
    }

    @PostMapping("/holds/{id}/release")
    public Hold release(@PathVariable UUID id) {
        return ledger.releaseHold(id);
    }

    @PostMapping("/holds/{id}/capture")
    public LedgerService.CaptureResult capture(@PathVariable UUID id,
                                               @Valid @RequestBody PostTransactionRequest settlement) {
        return ledger.captureHold(id, settlement.toCommand());
    }

    // ---- admin -------------------------------------------------------

    @PostMapping("/admin/holds/expire")
    public ExpiredResponse expireHolds(@RequestParam(required = false) Instant asOf) {
        return new ExpiredResponse(ledger.expireHolds(asOf == null ? Instant.now() : asOf));
    }

    @GetMapping("/admin/invariants")
    public InvariantVerifier.Report invariants() {
        return verifier.verify();
    }

    // ---- request/response records ------------------------------------

    public record CreateAccountRequest(
            @NotBlank String code,
            @NotBlank String name,
            @NotNull AccountType type,
            @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
            Boolean allowNegativeAvailable) {
    }

    public record EntryRequest(
            @NotBlank String accountCode,
            @NotNull Direction direction,
            @Positive long amountMinor) {
    }

    public record PostTransactionRequest(
            @NotBlank String idempotencyKey,
            String description,
            @NotEmpty List<@Valid EntryRequest> entries) {

        PostTransactionCommand toCommand() {
            List<NewEntry> newEntries = entries.stream()
                    .map(e -> new NewEntry(e.accountCode(), e.direction(), e.amountMinor()))
                    .toList();
            return new PostTransactionCommand(idempotencyKey, description, newEntries);
        }
    }

    public record PlaceHoldRequest(
            @NotBlank String idempotencyKey,
            @NotBlank String accountCode,
            @Positive long amountMinor,
            Instant expiresAt) {
    }

    public record BalanceResponse(String accountCode, long postedMinor, long heldMinor,
                                  long availableMinor) {
    }

    public record ExpiredResponse(int expired) {
    }
}
