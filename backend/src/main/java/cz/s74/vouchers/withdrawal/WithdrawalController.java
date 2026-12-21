package cz.s74.vouchers.withdrawal;

import cz.s74.vouchers.common.ApiException;
import cz.s74.vouchers.common.EmailAddresses;
import cz.s74.vouchers.config.RateLimits;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.UUID;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
public class WithdrawalController {
    private final JdbcTemplate db;
    private final Clock clock;
    private final RateLimits limits;

    public WithdrawalController(JdbcTemplate db, Clock clock, RateLimits limits) {
        this.db = db;
        this.clock = clock;
        this.limits = limits;
    }

    public record Declaration(UUID id, String name, String contract, String email) {}

    @PostMapping("/api/public/withdrawals")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public void submit(@RequestBody Declaration form, HttpServletRequest request) {
        if (!limits.withdrawals.tryAcquire(request.getRemoteAddr())) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LIMIT", "Zkuste to později nebo použijte e-mail.");
        }
        String email = EmailAddresses.normalize(form.email()).orElseThrow(WithdrawalController::invalid);
        if (form.id() == null || !valid(form.name(), 120) || !valid(form.contract(), 300)) throw invalid();
        if (!limits.receiptsPerRecipient.tryAcquire(email.toLowerCase(Locale.ROOT))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "LIMIT", "Zkuste to později nebo použijte e-mail.");
        }
        Timestamp now = Timestamp.from(clock.instant());
        // Žádné informace o existenci objednávky. Opakování stejného požadavku po výpadku je bezpečné.
        int rows = db.update("""
                insert into withdrawal(id, full_name, contract, email, submitted_at, next_attempt)
                values (?, ?, ?, ?, ?, ?) on conflict(id) do nothing
                """, form.id(), form.name().strip(), form.contract().strip(), email, now, now);
        if (rows == 0 && !Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from withdrawal where id=? and full_name=? and contract=? and email=?)
                """, Boolean.class, form.id(), form.name().strip(), form.contract().strip(), email))) throw invalid();
    }

    private static boolean valid(String text, int length) {
        return text != null && !text.isBlank() && text.length() <= length && text.chars().noneMatch(Character::isISOControl)
                && !text.contains("://") && !text.toLowerCase(Locale.ROOT).contains("www.");
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Zkontrolujte jméno, údaje o smlouvě a e-mail. Nevkládejte odkazy.");
    }
}
