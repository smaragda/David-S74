package cz.s74.vouchers.withdrawal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.ZonedDateTime;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class Retention {
    private final JdbcTemplate db;
    private final Clock clock;

    public Retention(JdbcTemplate db, Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    @Scheduled(cron = "0 15 3 * * *", zone = "Europe/Prague")
    @Transactional
    public void cleanup() {
        var now = ZonedDateTime.now(clock);
        var year = Timestamp.from(now.minusYears(1).toInstant());
        db.update("delete from audit_log where occurred_at < ?", year);
        db.update("delete from email_delivery where status='SENT' and sent_at < ?", year);
        db.update("delete from withdrawal where closed_at < ?", Timestamp.from(now.minusYears(3).toInstant()));
        db.update("""
                update voucher_order set customer_email='anonymous@invalid.invalid'
                where status in ('FAILED','EXPIRED') and paid_at is null and not attention_required
                and customer_email <> 'anonymous@invalid.invalid' and updated_at < ?
                """, Timestamp.from(now.minusDays(90).toInstant()));
    }
}
