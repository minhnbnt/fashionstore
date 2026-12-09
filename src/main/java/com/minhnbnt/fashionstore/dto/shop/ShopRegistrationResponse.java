package com.minhnbnt.fashionstore.dto.shop;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * Hồ sơ đăng ký & định danh eKYC đầy đủ chỉ trả cho OWNER của shop (phục vụ mở lại modal
 * chỉnh sửa khi hồ sơ bị từ chối và đối chiếu tên CCCD ở màn Hồ sơ shop).
 * Ảnh giấy tờ eKYC trả presigned GET URL ngắn hạn (~15 phút).
 */
@Schema(description = "Hồ sơ đăng ký gian hàng và định danh eKYC đầy đủ dành riêng cho chủ gian hàng")
public record ShopRegistrationResponse(
    @Schema(description = "Id gian hàng")
    UUID id,

    @Schema(description = "Tên gian hàng")
    String name,

    @Schema(description = "Slug gian hàng (cố định sau khi tạo)")
    String slug,

    @Schema(description = "Mô tả giới thiệu gian hàng")
    String description,

    @Schema(description = "URL logo public path-style", nullable = true)
    @Nullable
    String logoUrl,

    @Schema(description = "Id upload logo", nullable = true)
    @Nullable
    UUID logoUploadId,

    @Schema(description = "URL ảnh bìa public path-style", nullable = true)
    @Nullable
    String bannerUrl,

    @Schema(description = "Id upload ảnh bìa", nullable = true)
    @Nullable
    UUID bannerUploadId,

    @Schema(description = "Số điện thoại kho / hotline", nullable = true)
    @Nullable
    String phone,

    @Schema(description = "Địa chỉ kho lấy hàng", nullable = true)
    @Nullable
    String address,

    @Schema(description = "Loại hình người bán: INDIVIDUAL hoặc CORPORATE", example = "INDIVIDUAL")
    String sellerType,

    @Schema(description = "Họ và tên thật chủ shop theo CCCD", nullable = true)
    @Nullable
    String legalName,

    @Schema(description = "Số CCCD/CMND", nullable = true)
    @Nullable
    String idNumber,

    @Schema(description = "Ngày cấp CCCD (dd/MM/yyyy)", nullable = true)
    @Nullable
    String idIssuedDate,

    @Schema(description = "Nơi cấp CCCD", nullable = true)
    @Nullable
    String idIssuedPlace,

    @Schema(description = "Mã số thuế (nếu có)", nullable = true)
    @Nullable
    String taxCode,

    @Schema(description = "Presigned GET URL ảnh mặt trước CCCD", nullable = true)
    @Nullable
    String idFrontUrl,

    @Schema(description = "Id upload ảnh mặt trước CCCD", nullable = true)
    @Nullable
    UUID idFrontUploadId,

    @Schema(description = "Presigned GET URL ảnh mặt sau CCCD", nullable = true)
    @Nullable
    String idBackUrl,

    @Schema(description = "Id upload ảnh mặt sau CCCD", nullable = true)
    @Nullable
    UUID idBackUploadId,

    @Schema(description = "Presigned GET URL ảnh chân dung cầm CCCD", nullable = true)
    @Nullable
    String idSelfieUrl,

    @Schema(description = "Id upload ảnh chân dung cầm CCCD", nullable = true)
    @Nullable
    UUID idSelfieUploadId,

    @Schema(description = "Presigned GET URL giấy phép kinh doanh (nếu có)", nullable = true)
    @Nullable
    String businessCertUrl,

    @Schema(description = "Id upload giấy phép kinh doanh (nếu có)", nullable = true)
    @Nullable
    UUID businessCertUploadId,

    @Schema(description = "Tên ngân hàng thụ hưởng", nullable = true)
    @Nullable
    String bankName,

    @Schema(description = "Số tài khoản ngân hàng", nullable = true)
    @Nullable
    String bankAccount,

    @Schema(description = "Tên chủ tài khoản ngân hàng", nullable = true)
    @Nullable
    String bankHolder,

    @Schema(description = "Trạng thái gian hàng: PENDING, APPROVED, REJECTED, SUSPENDED", example = "REJECTED")
    String status,

    @Schema(description = "Lý do từ chối/tạm khóa gần nhất", nullable = true)
    @Nullable
    String statusReason,

    @Schema(description = "Trạng thái định danh eKYC: PENDING_REVIEW, VERIFIED, REJECTED", example = "REJECTED")
    String kycStatus,

    @Schema(description = "Lý do từ chối định danh eKYC nếu có", nullable = true)
    @Nullable
    String kycRejectionReason
) {
}
