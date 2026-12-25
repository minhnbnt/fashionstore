package com.minhnbnt.fashionstore.features.upload;

import com.minhnbnt.fashionstore.dto.upload.PresignRequest;
import com.minhnbnt.fashionstore.dto.upload.PresignResponse;
import com.minhnbnt.fashionstore.dto.upload.UploadPurpose;
import com.minhnbnt.fashionstore.features.upload.repository.UploadRepository;
import com.minhnbnt.fashionstore.infrastructure.S3Storage;
import com.minhnbnt.fashionstore.model.Upload;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * Creates the upload record at presign time (design D2): the row exists before
 * the client PUTs the file, so business requests reference an uploadId instead
 * of an S3 key. Purpose decides the key prefix — {@code kyc/} files are denied
 * to anonymous reads by the bucket policy (design D3), and KYC keys embed the
 * owner's id ({@code kyc/{ownerId}/...}) so documents cannot be attached to
 * another user's shop.
 */
@Service
@RequiredArgsConstructor
public class UploadService {

    private final S3Storage storage;
    private final S3UrlService urlService;
    private final UploadRepository uploads;

    public PresignResponse presign(PresignRequest request, @Nullable UUID ownerId) {
        if ("application/pdf".equalsIgnoreCase(request.contentType())
            && request.purpose() != UploadPurpose.KYC) {
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "PDF uploads are only allowed for KYC documents"
            );
        }
        var signed = storage.presign(request.contentType(), prefixOf(request.purpose(), ownerId));
        var saved = uploads.save(Upload.create(signed.key(), request.contentType()));

        return new PresignResponse(
            saved.getId(),
            signed.url(),
            urlService.publicUrl(signed.key()),
            signed.expiresAt());
    }

    private static String prefixOf(@Nullable UploadPurpose purpose, @Nullable UUID ownerId) {
        if (purpose == UploadPurpose.KYC) {
            if (ownerId == null) {
                return "kyc/";
            }
            return "kyc/" + ownerId + "/";
        }
        return "";
    }
}
