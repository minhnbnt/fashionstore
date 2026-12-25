package com.minhnbnt.fashionstore.test;

import java.util.Map;
import java.util.Set;

/**
 * Single source of truth for the 67 app tables and their domain schema —
 * mirrors {@code docs/data.md}. Consumed by {@code DbSchemaQualificationTest}
 * (static source scan) and {@code DbDomainSchemaTest} (live-database invariant),
 * so the pin list cannot drift between the two guards.
 *
 * <p>History note: the inventory counts 67 because {@code product_review} was
 * dropped by V11 — CREATE TABLE scans of V1..V53 alone over-count by one —
 * V65/V66 added payment_gateway, payment_transaction,
 * payment_transaction_order, payment_transfer, shop_voucher and
 * shop_voucher_product; V67 added product_garment; V68 added admin_voucher;
 * and V69 added buyer_wallet, buyer_wallet_transaction, buyer_withdrawal and
 * refund_request.
 */
public final class DomainSchemas {

    public static final Map<String, String> TABLE_DOMAIN = Map.ofEntries(
        Map.entry("address", "identity"),
        Map.entry("admin_config_audit", "settings"),
        Map.entry("admin_voucher", "shop"),
        Map.entry("ai_conversation", "ai"),
        Map.entry("ai_message", "ai"),
        Map.entry("banned_keyword", "ai"),
        Map.entry("buyer_wallet", "payment"),
        Map.entry("buyer_wallet_transaction", "payment"),
        Map.entry("buyer_withdrawal", "payment"),
        Map.entry("cart", "cart"),
        Map.entry("cart_item", "cart"),
        Map.entry("category", "catalog"),
        Map.entry("chat_conversation", "chat"),
        Map.entry("chat_message", "chat"),
        Map.entry("faq_item", "content"),
        Map.entry("holiday_sync", "holiday"),
        Map.entry("order_item", "orders"),
        Map.entry("orders", "orders"),
        Map.entry("order_status_history", "orders"),
        Map.entry("order_tracking_event", "orders"),
        Map.entry("payment_gateway", "payment"),
        Map.entry("payment_transaction", "payment"),
        Map.entry("payment_transaction_order", "payment"),
        Map.entry("payment_transfer", "payment"),
        Map.entry("product", "catalog"),
        Map.entry("product_answer", "qna"),
        Map.entry("product_audit_log", "catalog"),
        Map.entry("product_embedding", "catalog"),
        Map.entry("product_garment", "catalog"),
        Map.entry("product_image", "catalog"),
        Map.entry("product_moderation_history", "catalog"),
        Map.entry("product_question", "qna"),
        Map.entry("product_report", "qna"),
        Map.entry("product_variant", "catalog"),
        Map.entry("province", "location"),
        Map.entry("public_holiday", "holiday"),
        Map.entry("refund_request", "payment"),
        Map.entry("return_evidence", "orders"),
        Map.entry("return_request", "orders"),
        Map.entry("review", "review"),
        Map.entry("review_helpful", "review"),
        Map.entry("review_media", "review"),
        Map.entry("review_reply_template", "review"),
        Map.entry("seller_settlement", "shop"),
        Map.entry("seller_withdrawal", "shop"),
        Map.entry("shop", "shop"),
        Map.entry("shop_decoration", "shop"),
        Map.entry("shop_follower", "shop"),
        Map.entry("shop_invitation", "shop"),
        Map.entry("shop_member", "shop"),
        Map.entry("shop_member_audit", "shop"),
        Map.entry("shop_role", "shop"),
        Map.entry("shop_status_history", "shop"),
        Map.entry("shop_voucher", "shop"),
        Map.entry("shop_voucher_product", "shop"),
        Map.entry("shop_visit_log", "shop"),
        Map.entry("site_banner", "content"),
        Map.entry("site_page", "content"),
        Map.entry("site_popup", "content"),
        Map.entry("stock_movement", "catalog"),
        Map.entry("system_setting", "settings"),
        Map.entry("upload", "upload"),
        Map.entry("user_notification", "notification"),
        Map.entry("user_profile", "identity"),
        Map.entry("user_status_history", "identity"),
        Map.entry("ward", "location"),
        Map.entry("wishlist_item", "wishlist")
    );

    public static final Set<String> DOMAINS = Set.of(
        "identity", "shop", "catalog", "orders", "review", "qna", "cart",
        "wishlist", "chat", "ai", "notification", "upload", "location",
        "holiday", "content", "settings", "payment"
    );

    private DomainSchemas() {
    }
}
