package com.saravanan.erp.financereporting.support;

import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Finance settings ({@code erp.finance.*}). <b>[PENDING-P4]</b> The ledger codes are neutral placeholders until
 * the accounting package and chart of accounts are chosen; the export carries whatever is configured here, so
 * renaming a ledger needs no code change. <b>[PROVISIONAL]</b> ageing buckets until finance confirms them.
 *
 * @param ledgers ledger code per role: purchases, input-tax, purchase-expenses, purchase-returns, creditors, sales,
 *                sales-returns, round-off, credit-notes, bank
 * @param methodLedgers ledger code per payment method code (CASH, UPI, CARD, CREDIT_NOTE and so on); a method not
 *                      listed posts to the {@code bank} ledger
 * @param ageingDays upper bounds of the overdue buckets in days, ascending; the last bucket is open ended
 */
@ConfigurationProperties("erp.finance")
public record FinanceProperties(Map<String, String> ledgers, Map<String, String> methodLedgers, List<Integer> ageingDays) {

    private static final Map<String, String> DEFAULT_LEDGERS = Map.ofEntries(
            Map.entry("purchases", "PURCHASES"), Map.entry("input-tax", "INPUT_TAX"),
            Map.entry("purchase-expenses", "PURCHASE_EXPENSES"), Map.entry("purchase-returns", "PURCHASE_RETURNS"),
            Map.entry("creditors", "SUNDRY_CREDITORS"), Map.entry("sales", "SALES"), Map.entry("sales-returns", "SALES_RETURNS"),
            Map.entry("round-off", "ROUND_OFF"), Map.entry("credit-notes", "CREDIT_NOTES_PAYABLE"), Map.entry("bank", "BANK"));

    private static final Map<String, String> DEFAULT_METHOD_LEDGERS = Map.of("CASH", "CASH", "CREDIT_NOTE", "CREDIT_NOTES_PAYABLE");

    public FinanceProperties {
        ledgers = merge(DEFAULT_LEDGERS, ledgers);
        methodLedgers = merge(DEFAULT_METHOD_LEDGERS, methodLedgers);
        ageingDays = ageingDays == null || ageingDays.isEmpty() ? List.of(30, 60, 90) : List.copyOf(ageingDays);
        for (int i = 1; i < ageingDays.size(); i++) {
            if (ageingDays.get(i) <= ageingDays.get(i - 1)) {
                throw new IllegalArgumentException("erp.finance.ageing-days must be ascending: " + ageingDays);
            }
        }
    }

    /** The ledger code for a role such as {@code sales}. */
    public String ledger(String role) {
        String code = ledgers.get(role);
        if (code == null) {
            throw new IllegalStateException("No ledger configured for " + role);
        }
        return code;
    }

    /** The ledger money of a payment method goes to: its own mapping, else the bank ledger. */
    public String methodLedger(String methodCode) {
        return methodLedgers.getOrDefault(methodCode, ledger("bank"));
    }

    private static Map<String, String> merge(Map<String, String> defaults, Map<String, String> configured) {
        if (configured == null || configured.isEmpty()) {
            return defaults;
        }
        java.util.HashMap<String, String> merged = new java.util.HashMap<>(defaults);
        configured.forEach((key, value) -> {
            if (value != null && !value.isBlank()) {
                merged.put(key, value.strip());
            }
        });
        return Map.copyOf(merged);
    }
}
