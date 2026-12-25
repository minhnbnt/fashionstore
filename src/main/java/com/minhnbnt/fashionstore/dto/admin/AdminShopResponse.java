package com.minhnbnt.fashionstore.dto.admin;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.time.Instant;
import java.util.UUID;

// TODO(v10): backfill + SET NOT NULL on the eKYC columns required at registration, then drop their @Nullable here.
// Keep @Nullable on genuinely optional fields (taxCode, businessCertUrl, phone, address)
// and lifecycle fields (approvedAt, rejection reasons, owner join).
public record AdminShopResponse(
    UUID id,

    String name,

    String slug,

    String description,

    @Schema(description = "URL logo public path-style, null nếu chưa có. Không trả S3 key.", nullable = true)
    @Nullable
    String logoUrl,

    @Schema(description = "URL banner public path-style, null nếu chưa có. Không trả S3 key.", nullable = true)
    @Nullable
    String bannerUrl,

    @Schema(example = "PENDING")
    String status,

    @Schema(description = "Lý do từ chối/tạm khóa gần nhất", nullable = true)
    @Nullable
    String statusReason,

    @Schema(description = "id owner, null nếu shop mất owner", nullable = true)
    @Nullable
    UUID ownerId,

    @Schema(nullable = true, example = "an@t.local")
    @Nullable
    String ownerEmail,

    @Schema(nullable = true, example = "An")
    @Nullable
    String ownerName,

    @Schema(description = "Trạng thái tài khoản owner", nullable = true, example = "ACTIVE")
    @Nullable
    String ownerStatus,

    @Schema(description = "Lần nộp hồ sơ gần nhất, hàng đợi duyệt xếp theo cột này")
    Instant submittedAt,

    @Schema(nullable = true)
    @Nullable
    Instant approvedAt,

    Instant createdAt,

    Instant updatedAt,

    @Schema(description = "Số điện thoại kho", nullable = true)
    @Nullable
    String phone,

    @Schema(description = "Địa chỉ lấy hàng", nullable = true)
    @Nullable
    String address,

    @Schema(description = "Họ tên thật chủ shop theo CCCD", nullable = true)
    @Nullable
    String legalName,

    @Schema(description = "Số CCCD/CMND", nullable = true)
    @Nullable
    String idNumber,

    @Schema(description = "Ngày cấp CCCD", nullable = true)
    @Nullable
    String idIssuedDate,

    @Schema(description = "Nơi cấp CCCD", nullable = true)
    @Nullable
    String idIssuedPlace,

    @Schema(description = "Mã số thuế", nullable = true)
    @Nullable
    String taxCode,

    @Schema(description = "URL presigned GET ảnh mặt trước CCCD, TTL ~15 phút", nullable = true)
    @Nullable
    String idFrontUrl,

    @Schema(description = "URL presigned GET ảnh mặt sau CCCD, TTL ~15 phút", nullable = true)
    @Nullable
    String idBackUrl,

    @Schema(description = "URL presigned GET ảnh selfie cầm CCCD, TTL ~15 phút", nullable = true)
    @Nullable
    String idSelfieUrl,

    @Schema(description = "URL presigned GET giấy chứng nhận ĐKKD (nếu có), TTL ~15 phút", nullable = true)
    @Nullable
    String businessCertUrl,

    @Schema(description = "Tên ngân hàng thụ hưởng", nullable = true)
    @Nullable
    String bankName,

    @Schema(description = "Số tài khoản ngân hàng", nullable = true)
    @Nullable
    String bankAccount,

    @Schema(description = "Tên chủ tài khoản ngân hàng", nullable = true)
    @Nullable
    String bankHolder,

    @Schema(description = "Trạng thái định danh eKYC: PENDING_REVIEW, VERIFIED, REJECTED", example = "PENDING_REVIEW")
    String kycStatus,

    @Schema(description = "Lý do từ chối định danh nếu có", nullable = true)
    @Nullable
    String kycRejectionReason,

    @Schema(description = "Cờ Shop uy tín — tự động duyệt sản phẩm ngay khi đăng bán", example = "false")
    boolean isTrusted
) {
}
