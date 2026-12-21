package cz.s74.vouchers.withdrawal;

import cz.s74.vouchers.audit.AuditService;
import cz.s74.vouchers.common.BusinessRuleException;
import cz.s74.vouchers.config.S74Properties;
import cz.s74.vouchers.staff.StaffPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/withdrawals")
public class WithdrawalAdmin {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final AuditService audit;
    private final Clock clock;
    private final S74Properties props;

    public WithdrawalAdmin(JdbcTemplate db, TransactionTemplate tx, AuditService audit, Clock clock, S74Properties props) {
        this.db = db;
        this.tx = tx;
        this.audit = audit;
        this.clock = clock;
        this.props = props;
    }

    @GetMapping
    public String list(Model model, @RequestParam(defaultValue = "0") int page) {
        int current = Math.max(0, page);
        model.addAttribute("page", current);
        model.addAttribute("rows", db.queryForList("""
                select w.*, v.id as voucher_id, v.status as voucher_status, v.withdrawal_hold,
                    upper(left(w.order_id::text,8)) as ref, o.status as payment, o.refunded_amount_minor as refunded,
                    to_char(w.submitted_at at time zone 'Europe/Prague','DD.MM.YYYY HH24:MI:SS') as submitted,
                    (w.attempts >= ? and w.sent_at is null and w.next_attempt <= ?) as failed
                from withdrawal w left join voucher_order o on w.order_id=o.id
                left join voucher v on v.order_id=o.id
                order by (w.closed_at is not null), w.submitted_at desc, w.id limit 30 offset ?
                """, props.mail().maxAttempts(), Timestamp.from(clock.instant()), current * 30L));
        return "admin/withdrawals";
    }

    @PostMapping("/{id}")
    public String change(@PathVariable UUID id, @RequestParam String action, @RequestParam String note,
            @RequestParam(defaultValue = "") String ref, @AuthenticationPrincipal StaffPrincipal me,
            HttpServletRequest request, RedirectAttributes redirect) {
        try {
            tx.executeWithoutResult(status -> review(id, action, note.strip(), ref.strip(), me.getId(), request.getRemoteAddr()));
            redirect.addFlashAttribute("info", "Změna byla uložena.");
        } catch (BusinessRuleException ex) {
            redirect.addFlashAttribute("error", ex.getMessage());
        } catch (DuplicateKeyException ex) {
            redirect.addFlashAttribute("error", "Tuto objednávku už řeší jiné odstoupení.");
        }
        return "redirect:/admin/withdrawals";
    }

    private void review(UUID id, String action, String note, String ref, UUID actor, String ip) {
        if (note.length() < 3 || note.length() > 255) throw new BusinessRuleException("Uveďte důvod zásahu.");
        var rows = db.queryForList("select * from withdrawal where id=? and closed_at is null for update", id);
        if (rows.isEmpty()) throw new BusinessRuleException("Případ již není otevřený.");
        var row = rows.getFirst();
        UUID order = (UUID) row.get("order_id");
        Timestamp now = Timestamp.from(clock.instant());
        switch (action) {
            case "VERIFY" -> {
                if (order != null || !ref.matches("[a-fA-F0-9]{8}")) throw new BusinessRuleException("Ověřte číslo objednávky.");
                var matches = db.queryForList("""
                        select id from voucher_order where left(id::text,8)=lower(?) and paid_at is not null for update
                        """, UUID.class, ref);
                if (matches.size() != 1) throw new BusinessRuleException("Nenalezena jednoznačná zaplacená objednávka.");
                order = matches.getFirst();
                db.update("update withdrawal set order_id=? where id=?", order, id);
                // Zachováme stav. Blokace musí chránit i před reaktivací a vrácením uplatnění.
                db.update("""
                        update voucher set withdrawal_hold=?, version=version+1
                        where order_id=? and withdrawal_hold is null
                        """, id, order);
            }
            case "RETRY" -> {
                if (db.update("""
                        update withdrawal set attempts=0, next_attempt=? where id=? and sent_at is null
                            and attempts>=? and next_attempt<=?
                        """, now, id, props.mail().maxAttempts(), now) != 1)
                    throw new BusinessRuleException("Doručení ještě probíhá nebo bylo úspěšné.");
            }
            case "MANUAL" -> {
                if (db.update("""
                        update withdrawal set sent_at=?, manual_confirmation=true where id=? and sent_at is null
                            and attempts>=? and next_attempt<=?
                        """, now, id, props.mail().maxAttempts(), now) != 1)
                    throw new BusinessRuleException("Nejdříve vyčkejte na automatické doručení.");
            }
            case "CLOSE" -> {
                if (row.get("sent_at") == null)
                    throw new BusinessRuleException("Nejdříve vyřešte doručení potvrzení.");
                db.update("update voucher set withdrawal_hold=null, version=version+1 where withdrawal_hold=?", id);
                db.update("update withdrawal set closed_at=? where id=?", now, id);
            }
            default -> throw new BusinessRuleException("Neplatná operace.");
        }
        db.update("update withdrawal set reviewed_by=?, note=? where id=?", actor, note, id);
        audit.staff(actor, "WITHDRAWAL_" + action, null, order, ip, Map.of("case", id, "reason", note));
    }
}
