package com.saravanan.erp.platform.security;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Every permission string the ERP checks (Phase 2, Section 5.3 naming: {@code area.resource.action}), with
 * the label shown on the role screen. Services check these with {@code @PreAuthorize}; the sign-in service
 * puts a user's role permissions in the token. Reads need any valid token unless a {@code .view} permission
 * is listed for the area.
 */
public final class PermissionCatalog {

    // Organisation and access
    public static final String ORG_LEGAL_ENTITY_MANAGE = "org.legal-entity.manage";
    public static final String ORG_TAX_REGISTRATION_MANAGE = "org.tax-registration.manage";
    public static final String ORG_LOCATION_MANAGE = "org.location.manage";
    public static final String ACCESS_USER_MANAGE = "access.user.manage";
    public static final String ACCESS_ROLE_MANAGE = "access.role.manage";
    public static final String SETTINGS_MANAGE = "settings.manage";

    // Catalog
    public static final String CATALOG_CATEGORY_MANAGE = "catalog.category.manage";
    public static final String CATALOG_BRAND_MANAGE = "catalog.brand.manage";
    public static final String CATALOG_PRODUCT_MANAGE = "catalog.product.manage";
    public static final String CATALOG_BARCODE_MANAGE = "catalog.barcode.manage";
    public static final String CATALOG_PRICE_MANAGE = "catalog.price.manage";

    // Partners
    public static final String VENDOR_MANAGE = "partner.vendor.manage";
    public static final String CUSTOMER_MANAGE = "partner.customer.manage";

    // Purchasing
    public static final String PURCHASE_ORDER_MANAGE = "purchase.order.manage";
    public static final String PURCHASE_ORDER_APPROVE = "purchase.order.approve";
    public static final String PURCHASE_GRN_POST = "purchase.grn.post";
    public static final String PURCHASE_QC_RECORD = "purchase.qc.record";
    public static final String PURCHASE_RETURN_MANAGE = "purchase.return.manage";
    public static final String PURCHASE_INVOICE_MANAGE = "purchase.invoice.manage";

    // Inventory
    public static final String INVENTORY_VIEW = "inventory.stock.view";
    public static final String INVENTORY_ADJUST = "inventory.stock.adjust";
    public static final String INVENTORY_ADJUST_APPROVE = "inventory.stock.adjust-approve";
    public static final String TRANSFER_MANAGE = "inventory.transfer.manage";
    public static final String TRANSFER_DISPATCH = "inventory.transfer.dispatch";
    public static final String TRANSFER_RECEIVE = "inventory.transfer.receive";

    // Manufacturing
    public static final String MFG_ORDER_MANAGE = "mfg.order.manage";
    public static final String MFG_ORDER_COMPLETE = "mfg.order.complete";

    // Point of sale
    public static final String POS_BILL_CREATE = "pos.bill.create";
    public static final String POS_DISCOUNT_OVERRIDE = "pos.bill.discount-override";
    public static final String POS_BILL_CANCEL = "pos.bill.cancel";
    public static final String POS_RETURN_CREATE = "pos.return.create";
    public static final String POS_DAY_CLOSE = "pos.day.close";

    // Finance and reports
    public static final String FINANCE_VIEW = "finance.ledger.view";
    public static final String FINANCE_PAYMENT_RECORD = "finance.payment.record";
    public static final String FINANCE_VOUCHER_EXPORT = "finance.voucher.export";
    public static final String REPORT_VIEW = "report.view";

    /** Group label to permission to label, in screen order. */
    public static final Map<String, Map<String, String>> GROUPS = groups();

    public static final List<String> ALL = GROUPS.values().stream().flatMap(group -> group.keySet().stream()).toList();

    private PermissionCatalog() {
    }

    private static Map<String, Map<String, String>> groups() {
        Map<String, Map<String, String>> groups = new LinkedHashMap<>();
        groups.put("Organisation and access", ordered(
                ORG_LEGAL_ENTITY_MANAGE, "Manage legal entities",
                ORG_TAX_REGISTRATION_MANAGE, "Manage tax registrations",
                ORG_LOCATION_MANAGE, "Manage locations",
                ACCESS_USER_MANAGE, "Manage users",
                ACCESS_ROLE_MANAGE, "Manage roles",
                SETTINGS_MANAGE, "Manage settings and number series"));
        groups.put("Catalog", ordered(
                CATALOG_CATEGORY_MANAGE, "Manage categories",
                CATALOG_BRAND_MANAGE, "Manage brands",
                CATALOG_PRODUCT_MANAGE, "Manage products and variants",
                CATALOG_BARCODE_MANAGE, "Issue and manage barcodes",
                CATALOG_PRICE_MANAGE, "Manage selling prices"));
        groups.put("Partners", ordered(
                VENDOR_MANAGE, "Manage vendors",
                CUSTOMER_MANAGE, "Manage customers"));
        groups.put("Purchasing", ordered(
                PURCHASE_ORDER_MANAGE, "Create and edit purchase orders",
                PURCHASE_ORDER_APPROVE, "Approve purchase orders",
                PURCHASE_GRN_POST, "Post goods receipts",
                PURCHASE_QC_RECORD, "Record quality checks",
                PURCHASE_RETURN_MANAGE, "Manage purchase returns",
                PURCHASE_INVOICE_MANAGE, "Manage vendor invoices and debit notes"));
        groups.put("Inventory", ordered(
                INVENTORY_VIEW, "View stock",
                INVENTORY_ADJUST, "Request stock adjustments",
                INVENTORY_ADJUST_APPROVE, "Approve stock adjustments",
                TRANSFER_MANAGE, "Create transfer requests",
                TRANSFER_DISPATCH, "Dispatch transfers",
                TRANSFER_RECEIVE, "Receive transfers"));
        groups.put("Manufacturing", ordered(
                MFG_ORDER_MANAGE, "Manage production orders",
                MFG_ORDER_COMPLETE, "Issue materials and complete production"));
        groups.put("Point of sale", ordered(
                POS_BILL_CREATE, "Create bills",
                POS_DISCOUNT_OVERRIDE, "Override discounts and prices",
                POS_BILL_CANCEL, "Cancel bills",
                POS_RETURN_CREATE, "Accept returns and exchanges",
                POS_DAY_CLOSE, "Close the day"));
        groups.put("Finance and reports", ordered(
                FINANCE_VIEW, "View ledgers",
                FINANCE_PAYMENT_RECORD, "Record payments and receipts",
                FINANCE_VOUCHER_EXPORT, "Export vouchers",
                REPORT_VIEW, "View reports"));
        return groups;
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return map;
    }
}
