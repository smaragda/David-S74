package cz.s74.vouchers.email;

import cz.s74.vouchers.common.Money;
import cz.s74.vouchers.config.S74Properties;
import cz.s74.vouchers.offer.OfferService;
import cz.s74.vouchers.order.VoucherOrder;
import cz.s74.vouchers.voucher.Voucher;
import cz.s74.vouchers.voucher.VoucherCodes;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

/** Sestaví a odešle e-mail s voucherem (HTML + textová alternativa, QR jako inline obrázek). */
@Service
public class VoucherMailer {

    static final DateTimeFormatter CZ_DATE = DateTimeFormatter.ofPattern("d. M. yyyy", Locale.forLanguageTag("cs"));
    static final String QR_CID = "voucher-qr";
    private static final String ART_CID = "voucher-art";

    private final JavaMailSender sender;
    private final TemplateEngine templates;
    private final QrCodeService qr;
    private final S74Properties props;

    public VoucherMailer(JavaMailSender sender, TemplateEngine templates, QrCodeService qr, S74Properties props) {
        this.sender = sender;
        this.templates = templates;
        this.qr = qr;
        this.props = props;
    }

    /** Odešle e-mail a vrátí hlavičku Message-ID (pokud ji poskytovatel/knihovna nastavila). */
    public String send(Voucher voucher, VoucherOrder order, String recipient) throws Exception {
        MimeMessage message = build(voucher, order, recipient);
        sender.send(message);
        return message.getMessageID();
    }

    MimeMessage build(Voucher voucher, VoucherOrder order, String recipient) throws Exception {
        String value = Money.czkFromMinor(voucher.getAmountMinor());
        Context ctx = new Context(Locale.forLanguageTag("cs"));
        String productName = OfferService.productName(order.getOfferId());
        ctx.setVariable("productName", productName);
        ctx.setVariable("value", value);
        ctx.setVariable("price", Money.czkFromMinor(order.getAmountMinor()));
        ctx.setVariable("paid", CZ_DATE.withZone(props.zone()).format(order.getPaidAt()));
        ctx.setVariable("version", order.getTermsVersion());
        ctx.setVariable("code", VoucherCodes.format(voucher.getCode()));
        ctx.setVariable("validUntil", CZ_DATE.format(voucher.getValidUntil()));
        ctx.setVariable("orderRef", order.orderRef());
        ctx.setVariable("siteUrl", props.frontendBaseUrlNoSlash());
        ctx.setVariable("termsUrl", props.frontendBaseUrlNoSlash() + props.voucher().termsPath());
        ctx.setVariable("replyTo", props.mail().replyTo());
        ctx.setVariable("qrCid", QR_CID);
        String artId = productName == null ? Long.toString(voucher.getAmountMinor() / 100) : order.getOfferId();
        ClassPathResource art = new ClassPathResource("voucher-art/" + artId + ".jpg");
        boolean hasArt = (productName != null || voucher.getAmountMinor() % 100 == 0) && art.exists();
        if (hasArt) {
            ctx.setVariable("artCid", ART_CID);
        }
        String html = templates.process("mail/voucher", ctx);
        String text = templates.process("mail/voucher.txt", ctx);

        MimeMessage message = sender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
        helper.setFrom(new InternetAddress(props.mail().from(), false));
        helper.setReplyTo(new InternetAddress(props.mail().replyTo(), false));
        helper.setTo(recipient);
        helper.setSubject("Váš dárkový voucher do S74 wine&café – " + (productName == null ? value : productName));
        helper.setText(text, html);
        String document = "podminky-" + order.getTermsVersion() + ".pdf";
        helper.addAttachment(document, new ClassPathResource("legal/" + document), "application/pdf");
        String qrContent = props.publicBaseUrlNoSlash() + "/staff/v/" + voucher.getCode();
        helper.addInline(QR_CID, new ByteArrayResource(qr.png(qrContent, 600)), "image/png");
        if (hasArt) {
            helper.addInline(ART_CID, art, "image/jpeg");
        }
        return message;
    }
}
