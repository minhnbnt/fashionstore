package com.minhnbnt.fashionstore.features.order;

import com.minhnbnt.fashionstore.dto.order.ApproveReturnRequest;
import com.minhnbnt.fashionstore.dto.order.CreateReturnRequest;
import com.minhnbnt.fashionstore.dto.order.RejectReturnRequest;
import com.minhnbnt.fashionstore.dto.order.ReturnEvidenceResponse;
import com.minhnbnt.fashionstore.dto.order.ReturnRequestResponse;
import com.minhnbnt.fashionstore.features.catalog.ProductStockService;
import com.minhnbnt.fashionstore.features.notification.NotificationCategory;
import com.minhnbnt.fashionstore.features.notification.NotificationService;
import com.minhnbnt.fashionstore.features.order.repository.OrderItemRepository;
import com.minhnbnt.fashionstore.features.order.repository.OrderRepository;
import com.minhnbnt.fashionstore.features.order.repository.ReturnEvidenceRepository;
import com.minhnbnt.fashionstore.features.order.repository.ReturnRequestRepository;
import com.minhnbnt.fashionstore.features.payment.PaymentTransactionService;
import com.minhnbnt.fashionstore.features.payment.RefundRequestService;
import com.minhnbnt.fashionstore.features.shop.ShopAuditService;
import com.minhnbnt.fashionstore.features.shop.ShopService;
import com.minhnbnt.fashionstore.features.upload.S3UrlService;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.model.Order;
import com.minhnbnt.fashionstore.model.OrderStatus;
import com.minhnbnt.fashionstore.model.PaymentMethod;
import com.minhnbnt.fashionstore.model.RefundSourceType;
import com.minhnbnt.fashionstore.model.ReturnEvidence;
import com.minhnbnt.fashionstore.model.ReturnRequest;
import com.minhnbnt.fashionstore.model.ReturnStatus;
import com.minhnbnt.fashionstore.model.ShopPermission;
import com.minhnbnt.fashionstore.security.ShopAccessChecker;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ReturnRequestService {

    private static final List<String> ALLOWED_REASONS = List.of(
        "WRONG_ITEM",
        "DAMAGED",
        "NOT_AS_DESCRIBED",
        "CHANGE_MIND",
        "OTHER"
    );

    private final ReturnRequestRepository returns;

    private final ReturnEvidenceRepository evidence;

    private final OrderRepository orders;

    private final OrderItemRepository orderItems;

    private final ProductStockService productStock;

    private final RevenueService revenue;

    private final PaymentTransactionService paymentTransactions;

    private final RefundRequestService refundRequests;

    private final ShopService shops;

    private final ShopAccessChecker access;

    private final ShopAuditService audit;

    private final NotificationService notifications;

    private final UploadRepository uploads;

    private final S3UrlService s3Urls;

    @Transactional
    public ReturnRequestResponse create(
        @NonNull UUID buyerId,
        @NonNull UUID orderId,
        @NonNull CreateReturnRequest request
    ) {
        var order = findLockedOrderOrNull(orderId);
        if (order == null || !order.getBuyerId().equals(buyerId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        }
        if (order.getStatus() != OrderStatus.DELIVERED) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Return request can only be created for delivered orders"
            );
        }
        var reason = request.reason().trim().toUpperCase(Locale.ROOT);
        if (!ALLOWED_REASONS.contains(reason)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid return reason: " + request.reason());
        }
        if (returns.existsBlockingByOrderId(order.getId())) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Order already has an active or completed return request"
            );
        }

        var evidenceUploadIds = validateEvidenceUploads(request.evidenceUploadIds());

        var returnReq = ReturnRequest.create(
            order.getId(),
            reason,
            request.description()
        );

        var saved = returns.save(returnReq);
        saveEvidence(saved.getId(), evidenceUploadIds);
        notifications.create(
            shops.findActiveUserIdsByShop(order.getShopId()),
            NotificationCategory.SELLING,
            "RETURN_REQUESTED",
            "Yêu cầu đổi/trả cho đơn #" + order.getCode(),
            "Khách hàng vừa gửi yêu cầu đổi/trả cho đơn #" + order.getCode() + ".",
            "/shop?shopId=" + order.getShopId() + "&tab=returns&orderId=" + saved.getOrderId(),
            saved.getId()
        );

        return toSingleResponse(saved, order);
    }

    @Transactional(readOnly = true)
    public List<ReturnRequestResponse> listSellerReturns(
        @NonNull UUID userId,
        @Nullable UUID shopId,
        @Nullable String statusFilter
    ) {
        List<UUID> shopIds;
        if (shopId != null) {
            access.requireShopPermission(userId, shopId, ShopPermission.RETURN_PROCESS);
            shopIds = List.of(shopId);
        } else {
            shopIds = returnProcessShopIds(userId);
        }

        var list = new ArrayList<ReturnRequest>();
        for (var sId : shopIds) {
            if (statusFilter != null && !statusFilter.isBlank()) {
                list.addAll(returns.findByShopIdAndStatusOrderByCreatedAtDesc(
                    sId,
                    ReturnStatus.valueOf(statusFilter.toUpperCase(Locale.ROOT))
                ));
            } else {
                list.addAll(returns.findByShopIdOrderByCreatedAtDesc(sId));
            }
        }
        list.sort((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()));
        return toResponses(list);
    }

    @Transactional(readOnly = true)
    public ReturnRequestResponse getDetail(@NonNull UUID userId, @NonNull UUID id) {
        var req = returns.findById(id).orElse(null);
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Return request not found");
        }
        // V58: shop_id derive từ order (FK order_id RESTRICT nên order luôn tồn tại).
        var order = findOrderOrNull(req.getOrderId());
        if (order == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        }
        access.requireShopPermission(userId, order.getShopId(), ShopPermission.RETURN_PROCESS);
        return toResponses(List.of(req)).getFirst();
    }

    @Transactional
    public ReturnRequestResponse approve(
        @NonNull UUID userId,
        @NonNull UUID id,
        @NonNull ApproveReturnRequest request
    ) {
        var req = findLockedReturnOrNull(id);
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Return request not found");
        }
        // V58: shop_id/buyer_id derive từ order — load 1 lần dùng cho permission, audit,
        // notification và response (trước đây load 2 lần).
        var order = findOrderOrNull(req.getOrderId());
        if (order == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        }
        access.requireShopPermission(userId, order.getShopId(), ShopPermission.RETURN_PROCESS);

        var requestedRefund = request.refundAmount();
        if (requestedRefund != null && requestedRefund > order.getTotal()) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Refund amount cannot exceed total paid amount"
            );
        }

        req.approve(request.resolution(), request.refundAmount(), request.sellerNote());
        var saved = returns.save(req);
        var approveDetail = "Chấp thuận yêu cầu trả hàng | Phương án: " + request.resolution()
            + " | Số tiền hoàn: " + request.refundAmount() + "₫";
        if (request.sellerNote() != null && !request.sellerNote().isBlank()) {
            approveDetail = approveDetail + " | Ghi chú người bán: " + request.sellerNote();
        }
        audit.record(order.getShopId(), userId, "RETURN_APPROVE", "RETURN", saved.getId(), approveDetail);

        var label = orderLabel(order);
        notifications.create(
            Set.of(order.getBuyerId()),
            NotificationCategory.ORDER,
            "RETURN_APPROVED",
            "Yêu cầu đổi/trả " + label + " đã được chấp thuận",
            "Shop đã chấp thuận yêu cầu đổi/trả cho đơn " + label + ".",
            "/account/orders/" + saved.getOrderId(),
            saved.getId()
        );

        return toSingleResponse(saved, order);
    }

    @Transactional
    public ReturnRequestResponse reject(
        @NonNull UUID userId,
        @NonNull UUID id,
        @NonNull RejectReturnRequest request
    ) {
        var req = findLockedReturnOrNull(id);
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Return request not found");
        }
        var order = findOrderOrNull(req.getOrderId());
        if (order == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        }
        access.requireShopPermission(userId, order.getShopId(), ShopPermission.RETURN_PROCESS);

        req.reject(request.sellerNote());
        var saved = returns.save(req);
        var detail = "Từ chối yêu cầu trả hàng";
        var sellerNote = request.sellerNote();
        if (sellerNote != null && !sellerNote.isBlank()) {
            detail = "Từ chối yêu cầu trả hàng | Lý do: " + sellerNote;
        }
        audit.record(order.getShopId(), userId, "RETURN_REJECT", "RETURN", saved.getId(), detail);

        var label = orderLabel(order);
        notifications.create(
            Set.of(order.getBuyerId()),
            NotificationCategory.ORDER,
            "RETURN_REJECTED",
            "Yêu cầu đổi/trả " + label + " bị từ chối",
            "Yêu cầu đổi/trả cho đơn " + label + " đã bị từ chối: " + request.sellerNote(),
            "/account/orders/" + saved.getOrderId(),
            saved.getId()
        );

        return toSingleResponse(saved, order);
    }

    @Transactional
    public ReturnRequestResponse complete(
        @NonNull UUID userId,
        @NonNull UUID id,
        @Nullable String note
    ) {
        var req = findLockedReturnOrNull(id);
        if (req == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Return request not found");
        }
        var order = findOrderOrNull(req.getOrderId());
        if (order == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Order not found");
        }
        access.requireShopPermission(userId, order.getShopId(), ShopPermission.RETURN_PROCESS);

        req.complete(note);
        var saved = returns.save(req);
        var completeDetail = "Hoàn tất xử lý đổi trả";
        if (note != null && !note.isBlank()) {
            completeDetail = completeDetail + " | Ghi chú: " + note;
        }
        audit.record(order.getShopId(), userId, "RETURN_COMPLETE", "RETURN", saved.getId(), completeDetail);

        var lockedOrder = findLockedOrderOrNull(saved.getOrderId());
        if (lockedOrder != null) {
            var resolution = saved.getResolution();
            if (resolution == null || !"PARTIAL_REFUND".equalsIgnoreCase(resolution)) {
                for (var item : orderItems.findByOrderId(lockedOrder.getId())) {
                    if (item.getVariantId() != null) {
                        productStock.incrementVariantStock(item.getVariantId(), item.getQuantity());
                        productStock.recordStockMovement(
                            item.getVariantId(),
                            item.getQuantity(),
                            "ORDER_RETURN",
                            lockedOrder.getId()
                        );
                    }
                }
            }

            long refundAmount = 0L;
            var settlementDeduction = 0L;
            if (saved.getRefundAmount() != null && saved.getRefundAmount() > 0) {
                refundAmount = saved.getRefundAmount();
                settlementDeduction = lockedOrder.settlementDeductionForRefund(refundAmount);
            } else if ("REFUND".equalsIgnoreCase(resolution)) {
                refundAmount = lockedOrder.getTotal();
                settlementDeduction = lockedOrder.netMerchandiseTotal();
            }

            revenue.adjustSettlementOnReturn(lockedOrder.getId(), settlementDeduction);

            if (refundAmount > 0) {
                var refundReason = "Hoàn tiền đổi trả đơn #" + lockedOrder.getCode();
                lockedOrder.markRefundPending();
                orders.save(lockedOrder);
                var sourceType = PaymentMethod.COD.name().equalsIgnoreCase(lockedOrder.getPaymentMethod())
                    ? RefundSourceType.RETURN_COD
                    : RefundSourceType.RETURN_VIETQR;
                UUID txId = null;
                if (sourceType == RefundSourceType.RETURN_VIETQR) {
                    paymentTransactions.flagOrderRefund(
                        lockedOrder.getId(),
                        refundAmount,
                        refundReason
                    );
                    txId = paymentTransactions.findSuccessTransactionIdForOrder(lockedOrder.getId());
                }
                refundRequests.enqueue(
                    lockedOrder.getBuyerId(),
                    sourceType,
                    lockedOrder.getId(),
                    saved.getId(),
                    txId,
                    refundAmount,
                    refundReason,
                    "rreq:return:" + saved.getId()
                );
            }
        }

        var label = orderLabel(order);
        notifications.create(
            Set.of(order.getBuyerId()),
            NotificationCategory.ORDER,
            "RETURN_COMPLETED",
            "Đổi/trả " + label + " đã hoàn tất",
            "Yêu cầu đổi/trả cho đơn " + label + " đã được hoàn tất.",
            "/account/orders/" + saved.getOrderId(),
            saved.getId()
        );

        return toSingleResponse(saved, order);
    }

    @Transactional(readOnly = true)
    public List<ReturnRequestResponse> listBuyerReturns(@NonNull UUID buyerId) {
        return toResponses(returns.findByBuyerIdOrderByCreatedAtDesc(buyerId));
    }

    /**
     * Mọi yêu cầu trả hàng của 1 đơn, mới nhất trước. Không kiểm quyền: chỉ màn giám sát admin gọi.
     */
    @Transactional(readOnly = true)
    public List<ReturnRequestResponse> listForOrder(@NonNull UUID orderId) {
        return toResponses(returns.findByOrderIdOrderByCreatedAtDesc(orderId));
    }

    /**
     * Danh sách shop mà user được xử lý trả hàng: chỉ shop đã cấp RETURN_PROCESS.
     */
    private List<UUID> returnProcessShopIds(UUID userId) {
        var result = new ArrayList<UUID>();
        for (var shopId : shops.findShopIdsByUser(userId)) {
            if (access.permissionsOf(userId, shopId).contains(ShopPermission.RETURN_PROCESS)) {
                result.add(shopId);
            }
        }

        return result;
    }

    private @Nullable ReturnRequest findLockedReturnOrNull(UUID id) {
        var locked = returns.findLockedById(id);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        var byId = returns.findById(id);
        if (byId != null && byId.isPresent()) {
            return byId.get();
        }
        return null;
    }

    private @Nullable Order findLockedOrderOrNull(UUID orderId) {
        var locked = orders.findLockedById(orderId);
        if (locked != null && locked.isPresent()) {
            return locked.get();
        }
        var byId = orders.findById(orderId);
        if (byId != null && byId.isPresent()) {
            return byId.get();
        }
        return findOrderOrNull(orderId);
    }

    private @Nullable Order findOrderOrNull(UUID orderId) {
        for (var order : orders.findAllById(List.of(orderId))) {
            return order;
        }
        return null;
    }

    private static String orderLabel(@Nullable Order order) {
        if (order == null) {
            return "";
        }
        return "#" + order.getCode();
    }

    private List<ReturnRequestResponse> toResponses(List<ReturnRequest> requests) {
        if (requests.isEmpty()) {
            return new ArrayList<>();
        }
        var orderIds = new LinkedHashSet<UUID>();
        for (var req : requests) {
            orderIds.add(req.getOrderId());
        }
        Map<UUID, Order> ordersById = new LinkedHashMap<>();
        orders.findAllById(orderIds).forEach(order -> ordersById.put(order.getId(), order));

        var grouped = evidenceByRequestId(requests);
        var urls = urlMapForGroups(grouped);

        var result = new ArrayList<ReturnRequestResponse>(requests.size());
        for (var req : requests) {
            result.add(toResponse(
                req,
                // FK order_id RESTRICT bảo đảm order tồn tại; thiếu là lỗi dữ liệu, fail loud.
                Objects.requireNonNull(ordersById.get(req.getOrderId()), "Missing order " + req.getOrderId()),
                grouped.getOrDefault(req.getId(), List.of()),
                urls));
        }
        return result;
    }

    /**
     * Chỉ nhận ảnh trình duyệt render được hoặc video. Bỏ {@code image/svg+xml}: bucket
     * public read, mở thẳng URL thì script trong file chạy được (cùng lý do với avatar,
     * ảnh sản phẩm).
     */
    private static boolean isSupportedEvidence(String contentType) {

        var image = contentType.startsWith("image/") && !contentType.equals("image/svg+xml");
        return image || contentType.startsWith("video/");
    }

    private List<UUID> validateEvidenceUploads(@Nullable List<UUID> rawIds) {

        if (rawIds == null || rawIds.isEmpty()) {
            return List.of();
        }
        var ids = new LinkedHashSet<UUID>(rawIds);
        for (var id : ids) {
            var upload = uploads.findById(id).orElse(null);
            if (upload == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Return evidence upload not found");
            }
            if (!isSupportedEvidence(upload.getContentType())) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Return evidence upload must be an image or a video");
            }
        }
        return List.copyOf(ids);
    }

    private void saveEvidence(UUID returnRequestId, List<UUID> uploadIds) {

        var rows = new ArrayList<ReturnEvidence>(uploadIds.size());
        for (var i = 0; i < uploadIds.size(); i++) {
            rows.add(ReturnEvidence.create(returnRequestId, uploadIds.get(i), i));
        }
        evidence.saveAll(rows);
    }

    private Map<UUID, List<ReturnEvidence>> evidenceByRequestId(List<ReturnRequest> requests) {

        var ids = new ArrayList<UUID>(requests.size());
        for (var req : requests) {
            ids.add(req.getId());
        }
        var grouped = new HashMap<UUID, List<ReturnEvidence>>();
        for (var e : evidence.findByReturnRequestIdIn(ids)) {
            grouped.computeIfAbsent(e.getReturnRequestId(), key -> new ArrayList<>()).add(e);
        }
        for (var group : grouped.values()) {
            group.sort(Comparator.comparingInt(ReturnEvidence::getSortOrder));
        }
        return grouped;
    }

    /** Batch uploadId -> URL public cho một nhóm evidence. */
    private Map<UUID, String> urlMapFor(Collection<ReturnEvidence> evidenceList) {

        var uploadIds = new ArrayList<UUID>(evidenceList.size());
        for (var e : evidenceList) {
            uploadIds.add(e.getUploadId());
        }
        var urls = new HashMap<UUID, String>();
        for (var upload : uploads.findAllById(uploadIds)) {
            urls.put(upload.getId(), s3Urls.publicUrl(upload.getS3Key()));
        }
        return urls;
    }

    private Map<UUID, String> urlMapForGroups(Map<UUID, List<ReturnEvidence>> grouped) {

        var all = new ArrayList<ReturnEvidence>();
        for (var group : grouped.values()) {
            all.addAll(group);
        }
        return urlMapFor(all);
    }

    private ReturnRequestResponse toSingleResponse(ReturnRequest req, Order order) {

        var evidenceList = evidence.findByReturnRequestIdOrderBySortOrderAsc(req.getId());
        return toResponse(req, order, evidenceList, urlMapFor(evidenceList));
    }

    /** V58: {@code shopId}/{@code buyerId} derive từ order (FK order_id RESTRICT — luôn tồn tại). */
    private ReturnRequestResponse toResponse(
        ReturnRequest req,
        Order order,
        List<ReturnEvidence> evidenceList,
        Map<UUID, String> urls
    ) {
        var evidenceResponses = new ArrayList<ReturnEvidenceResponse>(evidenceList.size());
        for (var e : evidenceList) {
            // FK + validate phía request bảo đảm upload tồn tại; thiếu là lỗi dữ liệu, fail loud.
            evidenceResponses.add(new ReturnEvidenceResponse(Objects.requireNonNull(urls.get(e.getUploadId()))));
        }

        return new ReturnRequestResponse(
            req.getId(),
            req.getOrderId(),
            order.getCode(),
            order.getStatus().name(),
            order.getShopId(),
            order.getBuyerId(),
            req.getReason(),
            req.getDescription(),
            evidenceResponses,
            req.getStatus().name(),
            req.getResolution(),
            req.getRefundAmount(),
            req.getSellerNote(),
            req.getCreatedAt(),
            req.getUpdatedAt()
        );
    }
}
