package cz.s74.vouchers.offer;

import cz.s74.vouchers.common.Money;
import cz.s74.vouchers.config.S74Properties;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Service;

/** Ceník z konfigurace – cena se bere výhradně odtud, nikdy z požadavku. */
@Service
public class OfferService {

    public static final String WINE_OFFER_ID = "wine-gritsch-magnum";

    private final S74Properties props;

    public OfferService(S74Properties props) {
        this.props = props;
    }

    public Optional<S74Properties.Offer> find(String offerId) {
        if (offerId == null) {
            return Optional.empty();
        }
        return props.voucher().offers().stream().filter(this::available).filter(o -> o.id().equals(offerId)).findFirst();
    }

    public OffersResponse offers() {
        List<OfferDto> offers = props.voucher().offers().stream()
                .filter(this::available)
                .map(o -> new OfferDto(o.id(), o.amountCzk(), label(o), productName(o.id())))
                .toList();
        return new OffersResponse(
                "CZK",
                props.voucher().validityMonths(),
                props.voucher().termsVersion(),
                props.frontendBaseUrlNoSlash() + props.voucher().termsPath(),
                !props.stripe().expectedLivemode(),
                offers);
    }

    private boolean available(S74Properties.Offer offer) {
        return !props.stripe().expectedLivemode() || !WINE_OFFER_ID.equals(offer.id());
    }

    public static String productName(String offerId) {
        return WINE_OFFER_ID.equals(offerId)
                ? "Roman Gritsch – Grüner Veltliner Ried Setzberg Smaragd, Magnum 1,5 l"
                : null;
    }

    public static String label(S74Properties.Offer o) {
        String product = productName(o.id());
        return product == null ? "Voucher v hodnotě " + Money.czk(o.amountCzk()) : product;
    }

    /** {@code testMode}: platby jdou přes Stripe test/sandbox (STRIPE_LIVEMODE=false); web podle toho zobrazí upozornění. */
    public record OffersResponse(
            String currency,
            int validityMonths,
            String termsVersion,
            String termsUrl,
            boolean testMode,
            List<OfferDto> offers) {}

    public record OfferDto(String id, long amountCzk, String label, String productName) {}
}
