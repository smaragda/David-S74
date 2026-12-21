package cz.s74.vouchers.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import cz.s74.vouchers.staff.*;
import cz.s74.vouchers.support.AbstractIT;
import cz.s74.vouchers.voucher.RedemptionService;
import cz.s74.vouchers.withdrawal.*;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.ResultActions;

class WithdrawalTest extends AbstractIT {
    @RegisterExtension static GreenMailExtension smtp = new GreenMailExtension(ServerSetupTest.SMTP);
    @Autowired VoucherAdminService adminService;
    @Autowired WithdrawalMail mail;
    @Autowired RedemptionService redemption;
    @Autowired Retention retention;

    private final UUID id = UUID.randomUUID();
    private final String admin = "/admin/withdrawals";

    private ResultActions submit(String contract) throws Exception {
        return mvc.perform(post("/api/public/withdrawals").contentType("application/json").content("""
                {"id":"%s","name":"Jana Nová","contract":"%s","email":"jana@example.com"}
                """.formatted(id, contract)));
    }

    @Test
    void openCasePreventsReversalEvenIfVoucherWasAlreadyUsed() throws Exception {
        var voucher = issueVoucher("CZK_500", "jana@example.com");
        var manager = new StaffPrincipal(createStaff("manager", "secret123456", StaffRole.MANAGER));
        String ref = voucher.getOrderId().toString().substring(0,8);
        assertThat(redemption.redeem(voucher.getId(),manager.getId(),null,null)).isEqualTo(RedemptionService.Result.REDEEMED);
        submit(ref).andExpect(status().isAccepted());
        mvc.perform(post(admin + "/" + id).with(user(manager)).with(csrf()).param("action","VERIFY")
                .param("ref",ref).param("note","Ověřeno")).andExpect(status().is3xxRedirection());
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                adminService.revertRedemption(manager.getId(),voucher.getId(),"Oprava",null))
                .isInstanceOf(cz.s74.vouchers.common.BusinessRuleException.class);
    }

    @Test
    void limitsRepeatedReceiptsAndRejectsLinks() throws Exception {
        submit("https://example.com").andExpect(status().isBadRequest());
        for (int i=0; i<6; i++) submit("ABC12345").andExpect(status().isAccepted());
        submit("ABC12345").andExpect(status().isTooManyRequests());
    }

    @Test
    void receiptAndRetention() throws Exception {
        submit(" ").andExpect(status().isBadRequest());
        submit("nákup v pátek").andExpect(status().isAccepted());
        submit("nákup v pátek").andExpect(status().isAccepted());
        submit("jiný").andExpect(status().isBadRequest());
        mail.processDue();
        mail.processDue();
        assertThat(smtp.getReceivedMessages()).hasSize(1);
        assertThat(smtp.getReceivedMessages()[0].getContent().toString()).contains("Jana Nová", "nákup v pátek",
                "jana@example.com", "odstupuji", String.valueOf(java.time.LocalDate.now(clock).getYear()));
        clock.advance(Duration.ofDays(1200));
        retention.cleanup();
        assertThat(jdbc.queryForObject("select count(*) from withdrawal", Integer.class)).isOne();
    }

    @Test
    void requiresManagerVerificationAndProtectsRedemption() throws Exception {
        var voucher = issueVoucher("CZK_500", "jana@example.com");
        var manager = new StaffPrincipal(createStaff("manager", "secret123456", StaffRole.MANAGER));
        String ref = voucher.getOrderId().toString().substring(0,8);
        submit(ref).andExpect(status().isAccepted());
        assertThat(vouchers.findById(voucher.getId()).orElseThrow().isOnHold()).isFalse();
        mvc.perform(get(admin).with(user("staff").roles("STAFF"))).andExpect(status().isForbidden());
        mvc.perform(post(admin + "/" + id).with(user(manager))).andExpect(status().isForbidden());
        mail.processDue();
        mvc.perform(get(admin).with(user(manager))).andExpect(status().isOk()).andExpect(content().string(containsString("Jana Nová")));
        mvc.perform(post(admin + "/" + id).with(user(manager)).with(csrf()).param("action","VERIFY")
                .param("ref",ref).param("note","Ověřeno")).andExpect(status().is3xxRedirection());
        mvc.perform(get(admin).with(user(manager))).andExpect(content().string(containsString("Pozastaveno")));
        assertThat(redemption.redeem(voucher.getId(),manager.getId(),null,null)).isEqualTo(RedemptionService.Result.REJECTED);
        mvc.perform(post(admin + "/" + id).with(user(manager)).with(csrf()).param("action","CLOSE")
                .param("note","Chybná žádost")).andExpect(status().is3xxRedirection());
        assertThat(vouchers.findById(voucher.getId()).orElseThrow().isOnHold()).isFalse();
        clock.advance(Duration.ofDays(1200));
        retention.cleanup();
        assertThat(jdbc.queryForObject("select count(*) from withdrawal", Integer.class)).isZero();
    }

    @Test
    void closingAfterRefundNeverReactivatesTheVoucher() throws Exception {
        var voucher = issueVoucher("CZK_500", "jana@example.com");
        var manager = new StaffPrincipal(createStaff("manager", "secret123456", StaffRole.MANAGER));
        String ref = voucher.getOrderId().toString().substring(0,8);
        submit(ref).andExpect(status().isAccepted());
        mail.processDue();
        mvc.perform(post(admin + "/" + id).with(user(manager)).with(csrf()).param("action","VERIFY")
                .param("ref",ref).param("note","Ověřeno")).andExpect(status().is3xxRedirection());
        assertThat(vouchers.findById(voucher.getId()).orElseThrow().isOnHold()).isTrue();
        String pi = gateway.paymentIntentOf(gateway.lastSessionId());
        assertThat(sendWebhook("charge.refunded", """
                {"id":"ch_1","object":"charge","payment_intent":"%s","amount":50000,"amount_refunded":50000}
                """.formatted(pi))).isEqualTo(200);
        mvc.perform(post(admin + "/" + id).with(user(manager)).with(csrf()).param("action","CLOSE")
                .param("note","Vráceno")).andExpect(status().is3xxRedirection());
        assertThat(vouchers.findById(voucher.getId()).orElseThrow().isOnHold()).isFalse();
        assertThat(redemption.redeem(voucher.getId(),manager.getId(),null,null)).isEqualTo(RedemptionService.Result.REJECTED);
    }

    @Test
    void retriesAfterMailOutageWithoutLosingDeclaration() throws Exception {
        submit("nákup v pátek").andExpect(status().isAccepted());
        smtp.stop();
        try {
            mail.processDue();
            mail.processDue();
            assertThat(jdbc.queryForObject("select attempts from withdrawal", Integer.class)).isOne();
        } finally {
            smtp.start();
        }
        clock.advance(Duration.ofMinutes(3));
        mail.processDue();
        assertThat(smtp.getReceivedMessages()).hasSize(1);
    }
}
