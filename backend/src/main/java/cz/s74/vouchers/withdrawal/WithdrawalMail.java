package cz.s74.vouchers.withdrawal;

import cz.s74.vouchers.config.S74Properties;
import jakarta.mail.internet.InternetAddress;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class WithdrawalMail {
    private final JdbcTemplate db;
    private final JavaMailSender mail;
    private final Clock clock;
    private final S74Properties props;

    public WithdrawalMail(JdbcTemplate db, JavaMailSender mail, Clock clock, S74Properties props) {
        this.db = db;
        this.mail = mail;
        this.clock = clock;
        this.props = props;
    }

    private record Receipt(UUID id, String name, String contract, String email, Timestamp submitted, int attempt) {}

    @Scheduled(fixedDelay = 3000)
    public void processDue() {
        for (int i = 0; i < 10; i++) {
            Timestamp now = Timestamp.from(clock.instant());
            // Krátký pronájem v DB přežije restart. SMTP běží mimo transakci.
            var batch = db.query("""
                    update withdrawal set attempts=attempts+1, next_attempt=?::timestamptz + interval '2 minutes'
                    where id=(select id from withdrawal where sent_at is null and attempts < ?
                        and next_attempt <= ? order by next_attempt limit 1 for update skip locked)
                    returning id, full_name, contract, email, submitted_at, attempts
                    """, (rs, iRow) -> new Receipt(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                            rs.getString(4), rs.getTimestamp(5), rs.getInt(6)), now, props.mail().maxAttempts(), now);
            if (batch.isEmpty()) return;
            Receipt r = batch.getFirst();
            try {
                var message = mail.createMimeMessage();
                var helper = new MimeMessageHelper(message, "UTF-8");
                helper.setFrom(new InternetAddress(props.mail().from(), false));
                helper.setReplyTo(props.mail().replyTo());
                helper.setTo(r.email());
                helper.setSubject("S74 – potvrzení přijetí odstoupení od smlouvy");
                helper.setText("""
                        Potvrzujeme přijetí následujícího prohlášení odeslaného %s.

                        Já, %s, odstupuji od smlouvy o zakoupení voucheru.
                        Identifikace smlouvy: %s
                        E-mail pro potvrzení: %s

                        Toto potvrzení dokládá přijetí prohlášení. O vyřízení vás budeme informovat zvlášť.
                        S74 wine&café, s.r.o., IČO 23035111
                        Slezská 856/74, 130 00 Praha 3
                        Městský soud v Praze, oddíl C, vložka 420325
                        +420 603 103 793 · %s
                        """.formatted(DateTimeFormatter.ofPattern("d. M. yyyy HH:mm:ss XXX")
                        .format(r.submitted().toInstant().atZone(clock.getZone())), r.name(), r.contract(),
                        r.email(), props.mail().replyTo()));
                mail.send(message);
            } catch (Exception failure) {
                // Bez osobních údajů z chyb SMTP. Po posledním pokusu je nutný zásah vedoucího.
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Withdrawal mail {} attempt {} failed", r.id(), r.attempt());
                continue;
            }
            db.update("update withdrawal set sent_at=? where id=?", Timestamp.from(clock.instant()), r.id());
        }
    }
}
