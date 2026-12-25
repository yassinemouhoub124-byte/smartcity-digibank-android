package com.example.smartcitydigibank;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Converts decimal wallet text to exact native minor units and back.
 * Fiat uses cents, BTC uses satoshis and the demo USDT wallet uses six places.
 * Balances stay local. The controller determines the service price.
 */
enum CryptoWalletAdapter {
    TRY(2), USD(2), BTC(8), USDT(6);

    private final int scale;

    CryptoWalletAdapter(int scale) {
        this.scale = scale;
    }

    static CryptoWalletAdapter currency(String code) {
        if (code == null) throw new IllegalArgumentException("Missing currency");
        return valueOf(code);
    }

    /** Accept zero balances and reject ambiguous formats, rounding and overflow. */
    long balanceUnits(String text) {
        if (text == null || text.length() > 28 ||
                !text.matches("(0|[1-9][0-9]*)([.][0-9]+)?")) {
            throw new IllegalArgumentException("Expected an unsigned decimal");
        }
        BigDecimal value = new BigDecimal(text);
        if (value.scale() > scale) throw new IllegalArgumentException("Too many decimal places");
        try {
            return value.movePointRight(scale).longValueExact();
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException("Balance too large", ex);
        }
    }

    /** A transfer must be positive and covered by the supplied wallet balance. */
    long amountUnits(String amount, String balance) {
        long units = balanceUnits(amount);
        if (units == 0 || units > balanceUnits(balance)) {
            throw new IllegalArgumentException("Amount outside available balance");
        }
        return units;
    }

    String decimal(long units) {
        if (units < 0) throw new IllegalArgumentException("Negative balance");
        return BigDecimal.valueOf(units, scale).toPlainString();
    }

    /** Only validated service, operation ID and currency cross the REST boundary. */
    Payment payment(String id, String service) {
        if (id == null || !UUID.fromString(id).toString().equalsIgnoreCase(id)
                || !("CHARGER".equals(service) || "TRANSIT".equals(service))) {
            throw new IllegalArgumentException("Invalid payment request");
        }
        return new Payment(id, service, name());
    }

    static final class Payment {
        final String id;
        final String service;
        final String currency;

        private Payment(String id, String service, String currency) {
            this.id = id;
            this.service = service;
            this.currency = currency;
        }
    }
}
